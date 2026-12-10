package br.com.healplus.intake.avaliacao.service;

import br.com.healplus.intake.avaliacao.entity.CodificacaoTipoImagem;
import br.com.healplus.intake.avaliacao.entity.EntradaPacote;
import br.com.healplus.intake.avaliacao.entity.ImagemClinica;
import br.com.healplus.intake.avaliacao.entity.PacoteFhir;
import br.com.healplus.intake.avaliacao.entity.TarefaAnalise;
import br.com.healplus.intake.avaliacao.repository.EntradaPacoteRepository;
import br.com.healplus.intake.avaliacao.repository.ImagemClinicaRepository;
import br.com.healplus.intake.avaliacao.repository.PacoteFhirRepository;
import br.com.healplus.intake.avaliacao.repository.TarefaAnaliseRepository;
import br.com.healplus.intake.shared.audit.AuditEvents;
import br.com.healplus.intake.shared.audit.EventoAuditoriaRepository;
import br.com.healplus.intake.shared.config.HealplusProperties;
import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirJson;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.hl7.fhir.r4.model.Base64BinaryType;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Bundle.BundleEntryComponent;
import org.hl7.fhir.r4.model.CanonicalType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.InstantType;
import org.hl7.fhir.r4.model.Media;
import org.hl7.fhir.r4.model.Meta;
import org.hl7.fhir.r4.model.Period;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.Task;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistência de intake com identidade do servidor e uma única cópia da imagem.
 * Equivalente a {@code repositories/avaliacao_ferida.py}.
 */
@Component
public class AvaliacaoFeridaRegistro {

    public static final String TASK_CODE_SYSTEM = FhirConstants.CODE_SYSTEM_BASE + "tarefa-analise";

    private final PacoteFhirRepository pacotes;
    private final ImagemClinicaRepository imagens;
    private final EntradaPacoteRepository entradas;
    private final TarefaAnaliseRepository tarefas;
    private final EventoAuditoriaRepository auditoria;
    private final AuditEvents auditEvents;
    private final HealplusProperties properties;
    private final FhirJson fhirJson;

    public AvaliacaoFeridaRegistro(PacoteFhirRepository pacotes, ImagemClinicaRepository imagens,
            EntradaPacoteRepository entradas, TarefaAnaliseRepository tarefas, EventoAuditoriaRepository auditoria,
            AuditEvents auditEvents, HealplusProperties properties, FhirJson fhirJson) {
        this.pacotes = pacotes;
        this.imagens = imagens;
        this.entradas = entradas;
        this.tarefas = tarefas;
        this.auditoria = auditoria;
        this.auditEvents = auditEvents;
        this.properties = properties;
        this.fhirJson = fhirJson;
    }

    /** Submissão anterior do mesmo cliente com o mesmo Bundle.identifier. */
    public record Existing(String fingerprint, String taskJson) {
    }

    @Transactional(readOnly = true)
    public Optional<Existing> findSubmission(String clientId, String system, String value) {
        return pacotes.findByClienteIdAndSistemaIdentificadorAndValorIdentificador(clientId, system, value)
                .map(pacote -> new Existing(pacote.getConteudoSha256(), pacote.getTarefa().getRecursoJson()));
    }

    /** Persiste IDs UUID e referências resolvidas sem duplicar Attachment.data. */
    @Transactional
    public String criarAvaliacao(Bundle source, String clientId, String fingerprint) {
        Instant now = Instant.now();
        String bundleId = UUID.randomUUID().toString();
        Bundle payload = source.copy();
        withServerMeta(payload, bundleId, FhirConstants.HEALPLUS_WOUND_ASSESSMENT_BUNDLE_PROFILE, now);

        PacoteFhir pacote = new PacoteFhir(bundleId, clientId);
        pacote.setConteudoSha256(fingerprint);
        pacote.setSistemaIdentificador(source.getIdentifier().getSystem());
        pacote.setValorIdentificador(source.getIdentifier().getValue());
        pacote.setInstante(source.hasTimestamp() ? source.getTimestamp().toInstant() : null);
        pacote.setAtualizadoEm(now);

        Map<String, String> identities = new HashMap<>();
        for (BundleEntryComponent entry : payload.getEntry()) {
            Resource resource = entry.getResource();
            String serverId = UUID.randomUUID().toString();
            String relative = resource.fhirType() + "/" + serverId;
            identities.put(entry.getFullUrl(), relative);
            String localId = resource.getIdElement().getIdPart();
            if (localId != null) {
                identities.put(resource.fhirType() + "/" + localId, relative);
            }
            resource.setId(serverId);
        }
        for (Reference reference : fhirJson.allOfType(payload, Reference.class)) {
            if (reference.hasReference() && identities.containsKey(reference.getReference())) {
                reference.setReference(identities.get(reference.getReference()));
            }
        }
        // Referências relativas só resolvem em Bundles com fullUrl RESTful.
        // A base vem da configuração, jamais de um Host arbitrário da requisição.
        for (BundleEntryComponent entry : payload.getEntry()) {
            Resource resource = entry.getResource();
            entry.setFullUrl(properties.getFhirBaseUrl() + "/" + resource.fhirType() + "/" + id(resource));
        }

        List<String> mediaRefs = new ArrayList<>();
        String subjectReference = null;
        for (int index = 0; index < payload.getEntry().size(); index++) {
            BundleEntryComponent entry = payload.getEntry().get(index);
            Resource resource = entry.getResource();
            String kind = resource.fhirType();
            withServerMeta(resource, id(resource), resource instanceof Media ? FhirConstants.HEALPLUS_MEDIA_PROFILE : "",
                    now);
            if (kind.equals("Patient")) {
                subjectReference = "Patient/" + id(resource);
            }
            if (resource instanceof Media media) {
                mediaRefs.add("Media/" + id(media));
                String data = media.getContent().getDataElement().getValueAsString();
                media.getContent().setDataElement(null);
                ImagemClinica imagem = new ImagemClinica(id(media), media.getStatus().toCode(),
                        media.getSubject().getReference(), media.getContent().getContentType(), data,
                        fhirJson.encode(media));
                imagem.setUrlCompleta(entry.getFullUrl());
                imagem.setReferenciaAtendimento(media.getEncounter().getReference());
                imagem.setCriadoEm(media.getCreatedDateTimeType().getValue().toInstant());
                imagem.setAtualizadoEm(now);
                for (Coding coding : media.getType().getCoding()) {
                    imagem.adicionarCodificacao(
                            new CodificacaoTipoImagem(coding.getSystem(), coding.getCode(), coding.getDisplay()));
                }
                pacote.adicionarImagem(imagem);
            }
            pacote.adicionarEntrada(new EntradaPacote(index, entry.getFullUrl(), kind, id(resource),
                    fhirJson.encode(resource)));
        }
        pacote.setRecursoJson(fhirJson.encode(payload));

        String taskId = UUID.randomUUID().toString();
        Instant deadline = now.plusSeconds(properties.getAnalysisTimeoutSeconds());
        Task task = new Task();
        task.setStatus(Task.TaskStatus.ACCEPTED);
        task.setIntent(Task.TaskIntent.ORDER);
        task.setFocus(new Reference("Bundle/" + bundleId));
        task.setCode(new CodeableConcept(new Coding(TASK_CODE_SYSTEM, "analise-qualidade-imagem", null)
                .setVersion(FhirConstants.PROFILE_VERSION)));
        task.setAuthoredOnElement(new org.hl7.fhir.r4.model.DateTimeType(Date.from(now)));
        task.setLastModifiedElement(new org.hl7.fhir.r4.model.DateTimeType(Date.from(now)));
        task.getRestriction().setPeriod(new Period().setEndElement(
                new org.hl7.fhir.r4.model.DateTimeType(Date.from(deadline))));
        for (String reference : mediaRefs) {
            task.addInput()
                    .setType(new CodeableConcept(new Coding(TASK_CODE_SYSTEM, "imagem-avaliada", null)
                            .setVersion(FhirConstants.PROFILE_VERSION)))
                    .setValue(new Reference(reference));
        }
        task.setFor(new Reference(subjectReference));
        withServerMeta(task, taskId, FhirConstants.HEALPLUS_ANALYSIS_TASK_PROFILE, now);

        TarefaAnalise tarefa = new TarefaAnalise(taskId, "accepted", fhirJson.encode(task), now);
        tarefa.setReferenciaSujeito(subjectReference);
        tarefa.setDeadlineAt(deadline);
        tarefa.setAttempts(0);
        pacote.definirTarefa(tarefa);
        pacotes.saveAndFlush(pacote);
        auditoria.saveAndFlush(auditEvents.submission(clientId, taskId));
        return tarefa.getRecursoJson();
    }

    @Transactional(readOnly = true)
    public Optional<Resource> lerRecurso(String resourceType, String resourceId, String clientId) {
        return switch (resourceType) {
            case "Task" -> tarefas.findByIdentificadorAndPacoteClienteId(resourceId, clientId)
                    .map(tarefa -> (Resource) fhirJson.parse(Task.class, tarefa.getRecursoJson()));
            case "Bundle" -> pacotes.findByIdentificadorAndClienteId(resourceId, clientId).map(this::hydrateBundle);
            case "Media" -> imagens.findByIdentificadorAndPacoteClienteId(resourceId, clientId).map(this::hydrateMedia);
            default -> entradas.findByTipoRecursoAndRecursoIdAndPacoteClienteId(resourceType, resourceId, clientId)
                    .stream().findFirst()
                    .map(entrada -> (Resource) fhirJson.parse(entrada.getRecursoJson()));
        };
    }

    public Media hydrateMedia(ImagemClinica imagem) {
        Media media = fhirJson.parse(Media.class, imagem.getRecursoJson());
        media.getContent().setDataElement(new Base64BinaryType(imagem.getConteudo()));
        return media;
    }

    /** Reconstitui o snapshot original, sem incorporar resultados posteriores. */
    public Bundle hydrateBundle(PacoteFhir pacote) {
        Bundle bundle = fhirJson.parse(Bundle.class, pacote.getRecursoJson());
        Map<String, ImagemClinica> byId = new HashMap<>();
        pacote.getImagens().forEach(imagem -> byId.put(imagem.getIdentificador(), imagem));
        for (BundleEntryComponent entry : bundle.getEntry()) {
            if (entry.getResource() instanceof Media media && byId.containsKey(id(media))) {
                entry.setResource(hydrateMedia(byId.get(id(media))));
            }
        }
        return bundle;
    }

    /** Adiciona identidade e versão de perfil gerenciadas pelo servidor. */
    static void withServerMeta(Resource resource, String resourceId, String profile, Instant lastUpdated) {
        resource.setId(resourceId);
        Meta meta = resource.getMeta();
        if (profile != null && !profile.isEmpty()) {
            List<CanonicalType> kept = new ArrayList<>();
            for (CanonicalType existing : meta.getProfile()) {
                String value = existing.getValue();
                if (value == null || !value.split("\\|", 2)[0].equals(profile)) {
                    kept.add(existing);
                }
            }
            kept.add(new CanonicalType(profile + "|" + FhirConstants.PROFILE_VERSION));
            meta.setProfile(kept);
        }
        meta.setVersionId("1");
        meta.setLastUpdatedElement(new InstantType(Date.from(lastUpdated)));
    }

    private static String id(Resource resource) {
        return resource.getIdElement().getIdPart();
    }
}
