package br.com.healplus.intake.qualidade.service;

import br.com.healplus.intake.avaliacao.entity.EntradaPacote;
import br.com.healplus.intake.avaliacao.entity.ImagemClinica;
import br.com.healplus.intake.avaliacao.entity.PacoteFhir;
import br.com.healplus.intake.avaliacao.entity.TarefaAnalise;
import br.com.healplus.intake.avaliacao.repository.EntradaPacoteRepository;
import br.com.healplus.intake.avaliacao.repository.TarefaAnaliseRepository;
import br.com.healplus.intake.shared.config.HealplusProperties;
import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.qualidade.service.QualidadeImagemAnalyzer.InvalidImageException;
import jakarta.persistence.EntityManager;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.hl7.fhir.r4.model.CanonicalType;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.InstantType;
import org.hl7.fhir.r4.model.Media;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Period;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fila durável de qualidade de fotografias: reivindica uma Task com lease,
 * fencing por tentativa, retry com recuo exponencial e prazo. Equivalente a
 * {@code process_task}, {@code process_next_task} e {@code _finish_error} de
 * {@code services/quality.py}.
 *
 * <p>Transações explícitas: (1) reivindicação, (2) leitura e análise, (3) saídas
 * e estado {@code completed} gravados juntos.
 */
@Service
public class AnaliseQualidadeProcessor {

    private static final Logger LOGGER = LoggerFactory.getLogger(AnaliseQualidadeProcessor.class);
    private static final Map<String, Integer> VERDICT_SEVERITY =
            Map.of("aceita", 0, "aceita-com-ressalva", 1, "rejeitada", 2);

    /** Gera a Observation de uma fotografia; substituível nos testes de falha. */
    @FunctionalInterface
    public interface ObservationFactory {
        Observation analyze(byte[] imageBytes, Media media, String deviceId, Instant issued, String metadataReference);
    }

    private final TarefaAnaliseRepository tarefas;
    private final EntradaPacoteRepository entradas;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final HealplusProperties properties;
    private final FhirJson fhirJson;
    private ObservationFactory observationFactory = QualidadeImagemAnalyzer::analyze;
    private Supplier<Instant> clock = Instant::now;

    public AnaliseQualidadeProcessor(TarefaAnaliseRepository tarefas, EntradaPacoteRepository entradas,
            EntityManager entityManager, PlatformTransactionManager transactionManager, HealplusProperties properties,
            FhirJson fhirJson) {
        this.tarefas = tarefas;
        this.entradas = entradas;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.fhirJson = fhirJson;
    }

    public void setObservationFactory(ObservationFactory observationFactory) {
        this.observationFactory = observationFactory == null ? QualidadeImagemAnalyzer::analyze : observationFactory;
    }

    public void setClock(Supplier<Instant> clock) {
        this.clock = clock == null ? Instant::now : clock;
    }

    /** Processa o próximo trabalho elegível na fila persistida no banco. */
    public boolean processNextTask() {
        Instant now = clock.get();
        List<String> ids = transaction.execute(status -> tarefas.findEligible(now, Limit.of(1)));
        return ids != null && !ids.isEmpty() && processTask(ids.getFirst());
    }

    private record Claim(boolean claimed, boolean result, int generation, Instant deadline) {
        static Claim done(boolean result) {
            return new Claim(false, result, 0, null);
        }
    }

    private record Analysis(String pacoteId, List<String> mediaIds, List<Observation> observations,
            List<Resource> resources) {
    }

    /**
     * Reivindica e processa uma Task. Retorna {@code false} se outra instância já
     * detém o trabalho ou se a Task é terminal.
     */
    public boolean processTask(String taskId) {
        Instant now = clock.get();
        Claim claim = Objects.requireNonNull(transaction.execute(status -> claim(taskId, now)));
        if (!claim.claimed()) {
            return claim.result();
        }
        int generation = claim.generation();
        Instant deadline = claim.deadline();
        try {
            Analysis analysis = Objects.requireNonNull(transaction.execute(status -> analyze(taskId, now)));
            Instant finished = clock.get();
            if (!finished.isBefore(deadline)) {
                return finishError(taskId, generation, "tempo-esgotado", false);
            }
            boolean completed = Boolean.TRUE.equals(transaction.execute(status -> {
                if (!complete(taskId, generation, finished, analysis)) {
                    status.setRollbackOnly();
                    return false;
                }
                return true;
            }));
            if (completed) {
                LOGGER.info("Análise técnica concluída (task={}, tentativa={})", taskId, generation);
            }
            return completed;
        } catch (InvalidImageException error) {
            return finishError(taskId, generation, "imagem-invalida", false);
        } catch (RuntimeException error) {
            // Não persistir mensagens arbitrárias: bibliotecas podem incluir dados clínicos.
            LOGGER.warn("Falha técnica na análise (task={}, tentativa={})", taskId, generation);
            return finishError(taskId, generation, "falha-tecnica", true);
        }
    }

    private Claim claim(String taskId, Instant now) {
        TarefaAnalise task = tarefas.findById(taskId).orElse(null);
        if (task == null || !Set.of("accepted", "in-progress").contains(task.getEstado())) {
            return Claim.done(false);
        }
        if (task.getEstado().equals("accepted") && task.getNextAttemptAt() != null
                && task.getNextAttemptAt().isAfter(now)) {
            return Claim.done(false);
        }
        if (task.getEstado().equals("in-progress") && task.getLeaseExpiresAt() != null
                && task.getLeaseExpiresAt().isAfter(now)) {
            return Claim.done(false);
        }
        Instant deadline = task.getDeadlineAt() != null ? task.getDeadlineAt()
                : task.getCriadoEm().plusSeconds(properties.getAnalysisTimeoutSeconds());
        if (!deadline.isAfter(now)) {
            return Claim.done(failUnclaimed(task, now, "tempo-esgotado"));
        }
        if (task.getAttempts() >= properties.getAnalysisMaxAttempts()) {
            return Claim.done(failUnclaimed(task, now, "limite-tentativas"));
        }
        int generation = task.getAttempts() + 1;
        Instant leaseEnd = now.plusMillis((long) properties.getAnalysisLeaseSeconds() * 1000);
        Instant lease = leaseEnd.isBefore(deadline) ? leaseEnd : deadline;
        Task payload = taskPayload(task, Task.TaskStatus.INPROGRESS, now);
        payload.setStatusReason(null);
        if (!payload.getExecutionPeriod().hasStart()) {
            payload.getExecutionPeriod().setStartElement(new DateTimeType(Date.from(now)));
        }
        int changed = tarefas.claim(taskId, task.getAttempts(), generation, deadline, lease, fhirJson.encode(payload),
                task.getIdVersao() + 1, now);
        return changed == 1 ? new Claim(true, true, generation, deadline) : Claim.done(false);
    }

    private boolean failUnclaimed(TarefaAnalise task, Instant now, String reason) {
        Task payload = taskPayload(task, Task.TaskStatus.FAILED, now);
        payload.setStatusReason(QualidadeImagemAnalyzer.concept("motivo-falha-analise", reason, null));
        payload.getExecutionPeriod().setEndElement(new DateTimeType(Date.from(now)));
        return tarefas.failUnclaimed(task.getIdentificador(), task.getAttempts(), fhirJson.encode(payload),
                task.getIdVersao() + 1, now, reason) == 1;
    }

    private Analysis analyze(String taskId, Instant now) {
        TarefaAnalise task = tarefas.findById(taskId).orElseThrow();
        PacoteFhir pacote = task.getPacote();
        List<ImagemClinica> images = new ArrayList<>(pacote.getImagens());
        images.sort(Comparator.comparing(ImagemClinica::getIdentificador));
        if (images.isEmpty()) {
            throw new InvalidImageException("Task sem imagem");
        }
        String deviceId = UUID.randomUUID().toString();
        List<Resource> resources = new ArrayList<>();
        resources.add(QualidadeImagemAnalyzer.algorithmDevice(deviceId, now));
        List<Observation> observations = new ArrayList<>();
        List<String> mediaIds = new ArrayList<>();
        for (ImagemClinica image : images) {
            byte[] raw;
            try {
                raw = Base64.getDecoder().decode(image.getConteudo());
            } catch (IllegalArgumentException error) {
                throw new InvalidImageException("Base64 persistido inválido", error);
            }
            Media media = fhirJson.parse(Media.class, image.getRecursoJson());
            var attachment = media.getContent();
            if (attachment.hasSize() && attachment.getSize() != raw.length) {
                throw new InvalidImageException("Tamanho persistido divergente");
            }
            if (attachment.hasHash()
                    && !attachment.getHashElement().getValueAsString().equals(Base64.getEncoder().encodeToString(sha1(raw)))) {
                throw new InvalidImageException("Hash persistido divergente");
            }
            String metadataReference = metadataReference(pacote, image);
            Observation observation = observationFactory.analyze(raw, media, deviceId, clock.get(), metadataReference);
            observations.add(observation);
            mediaIds.add(image.getIdentificador());
            resources.add(observation);
            resources.add(QualidadeImagemAnalyzer.provenance(observation, media, raw, deviceId, clock.get()));
        }
        return new Analysis(pacote.getIdentificador(), mediaIds, observations, resources);
    }

    /** Observation de metadados de captura derivada desta fotografia, quando enviada. */
    private String metadataReference(PacoteFhir pacote, ImagemClinica image) {
        Set<String> sources = new java.util.HashSet<>();
        sources.add("Media/" + image.getIdentificador());
        if (image.getUrlCompleta() != null) {
            sources.add(image.getUrlCompleta());
        }
        for (EntradaPacote entry : pacote.getEntradas()) {
            if (!"Observation".equals(entry.getTipoRecurso())) {
                continue;
            }
            Observation observation = fhirJson.parse(Observation.class, entry.getRecursoJson());
            boolean metadata = observation.getCode().getCoding().stream()
                    .anyMatch(coding -> "metadados-captura-imagem".equals(coding.getCode()));
            boolean derived = observation.getDerivedFrom().stream()
                    .anyMatch(reference -> sources.contains(reference.getReference()));
            if (metadata && derived) {
                return "Observation/" + entry.getRecursoId();
            }
        }
        return null;
    }

    private boolean complete(String taskId, int generation, Instant finished, Analysis analysis) {
        TarefaAnalise task = tarefas.findById(taskId).orElseThrow();
        Task payload = taskPayload(task, Task.TaskStatus.COMPLETED, finished);
        String verdict = analysis.observations().stream()
                .map(observation -> observation.getValueCodeableConcept().getCodingFirstRep().getCode())
                .max(Comparator.comparing(VERDICT_SEVERITY::get))
                .orElseThrow();
        payload.setBusinessStatus(QualidadeImagemAnalyzer.concept("veredito-qualidade-imagem", verdict, null));
        payload.getExecutionPeriod().setEndElement(new DateTimeType(Date.from(finished)));
        payload.getInput().clear();
        for (String mediaId : analysis.mediaIds()) {
            payload.addInput().setType(QualidadeImagemAnalyzer.concept("tarefa-analise", "imagem-avaliada", null))
                    .setValue(new Reference("Media/" + mediaId));
        }
        payload.getOutput().clear();
        for (Observation observation : analysis.observations()) {
            payload.addOutput()
                    .setType(QualidadeImagemAnalyzer.concept("tarefa-analise", "resultado-qualidade-imagem", null))
                    .setValue(new Reference("Observation/" + observation.getIdElement().getIdPart()));
        }
        payload.setStatusReason(null);
        int changed = tarefas.complete(taskId, generation, fhirJson.encode(payload), task.getIdVersao() + 1, finished);
        if (changed != 1) {
            return false;
        }
        Integer maxIndex = entradas.findMaxIndice(analysis.pacoteId());
        int index = maxIndex == null ? 0 : maxIndex + 1;
        PacoteFhir pacote = entityManager.getReference(PacoteFhir.class, analysis.pacoteId());
        for (Resource resource : analysis.resources()) {
            String id = resource.getIdElement().getIdPart();
            EntradaPacote entry = new EntradaPacote(index++, "urn:uuid:" + id, resource.fhirType(), id,
                    fhirJson.encode(resource));
            entry.setPacote(pacote);
            entradas.save(entry);
        }
        entradas.flush();
        return true;
    }

    /** Registra a falha; falhas transitórias voltam para a fila com recuo exponencial. */
    boolean finishError(String taskId, int generation, String reason, boolean transientFailure) {
        Instant now = clock.get();
        return Boolean.TRUE.equals(transaction.execute(status -> {
            TarefaAnalise task = tarefas.findById(taskId).orElse(null);
            if (task == null || !"in-progress".equals(task.getEstado()) || task.getAttempts() != generation) {
                return false;
            }
            Instant deadline = task.getDeadlineAt();
            double delay = properties.getAnalysisRetryBaseSeconds() * Math.pow(2, generation - 1);
            Instant retryAt = now.plusMillis((long) (delay * 1000));
            boolean retry = transientFailure && generation < properties.getAnalysisMaxAttempts()
                    && retryAt.isBefore(deadline);
            String finalReason = reason;
            if (!now.isBefore(deadline)) {
                finalReason = "tempo-esgotado";
                retry = false;
            } else if (transientFailure && generation >= properties.getAnalysisMaxAttempts()) {
                finalReason = "limite-tentativas";
            }
            String state = retry ? "accepted" : "failed";
            Task payload = taskPayload(task, retry ? Task.TaskStatus.ACCEPTED : Task.TaskStatus.FAILED, now);
            payload.setStatusReason(QualidadeImagemAnalyzer.concept("motivo-falha-analise", finalReason, null));
            if (!retry) {
                payload.getExecutionPeriod().setEndElement(new DateTimeType(Date.from(now)));
            }
            return tarefas.finishError(taskId, generation, state, fhirJson.encode(payload), task.getIdVersao() + 1,
                    now, retry ? retryAt : null, finalReason) == 1;
        }));
    }

    private Task taskPayload(TarefaAnalise task, Task.TaskStatus status, Instant now) {
        Task payload = fhirJson.parse(Task.class, task.getRecursoJson());
        payload.setStatus(status);
        payload.setLastModifiedElement(new DateTimeType(Date.from(now)));
        payload.getMeta().setVersionId(String.valueOf(task.getIdVersao() + 1));
        payload.getMeta().setLastUpdatedElement(new InstantType(Date.from(now)));
        payload.getMeta().setProfile(List.of(
                new CanonicalType(FhirConstants.HEALPLUS_ANALYSIS_TASK_PROFILE + "|" + FhirConstants.CONTRACT_VERSION)));
        payload.setCode(QualidadeImagemAnalyzer.concept("tarefa-analise", "analise-qualidade-imagem", null));
        if (task.getDeadlineAt() != null) {
            payload.getRestriction().setPeriod(new Period().setEndElement(
                    new DateTimeType(Date.from(task.getDeadlineAt()))));
        }
        if (!payload.hasIntent()) {
            payload.setIntent(Task.TaskIntent.ORDER);
        }
        return payload;
    }

    private static byte[] sha1(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-1").digest(data);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
