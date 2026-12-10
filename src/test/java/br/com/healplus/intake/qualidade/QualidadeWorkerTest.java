package br.com.healplus.intake.qualidade;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.hl7.fhir.r4.model.Media;
import org.hl7.fhir.r4.model.Observation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.JsonNode;

import br.com.healplus.intake.avaliacao.entity.ImagemClinica;
import br.com.healplus.intake.avaliacao.entity.PacoteFhir;
import br.com.healplus.intake.avaliacao.entity.TarefaAnalise;
import br.com.healplus.intake.avaliacao.repository.PacoteFhirRepository;
import br.com.healplus.intake.qualidade.service.QualidadeImagemAnalyzer;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;
import br.com.healplus.intake.support.TestImages;

/** Porta de tests/test_quality_worker.py: métricas reais e recuperação da fila. */
class QualidadeWorkerTest extends IntegrationTest {

    @Autowired
    PacoteFhirRepository pacotes;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    FhirJson fhirJson;

    static String mediaJson(byte[] raw, String id) {
        return """
                {"resourceType":"Media","id":"%s","status":"completed","createdDateTime":"2026-11-16T12:00:00Z",
                 "subject":{"reference":"Patient/patient"},"encounter":{"reference":"Encounter/encounter"},
                 "content":{"contentType":"image/jpeg","size":%d,"hash":"%s"}}
                """.formatted(id, raw.length, Base64.getEncoder().encodeToString(TestImages.sha1(raw)));
    }

    Media media(byte[] raw) {
        return fhirJson.parse(Media.class, mediaJson(raw, UUID.randomUUID().toString()));
    }

    String queuedTask(byte[] raw, String state, int attempts, Instant lease, Instant deadline) {
        return queuedTask(List.of(raw), state, attempts, lease, deadline);
    }

    String queuedTask(byte[] raw) {
        return queuedTask(raw, "accepted", 0, null, null);
    }

    String queuedTask(List<byte[]> images, String state, int attempts, Instant lease, Instant deadline) {
        Instant now = Instant.now();
        String taskId = UUID.randomUUID().toString();
        transaction.executeWithoutResult(status -> {
            PacoteFhir pacote = new PacoteFhir(UUID.randomUUID().toString(), "test-client");
            pacote.setRecursoJson("{\"resourceType\":\"Bundle\"}");
            for (byte[] raw : images) {
                String mediaId = UUID.randomUUID().toString();
                pacote.adicionarImagem(new ImagemClinica(mediaId, "completed", "Patient/patient", "image/jpeg",
                        Base64.getEncoder().encodeToString(raw), mediaJson(raw, mediaId)));
            }
            TarefaAnalise task = new TarefaAnalise(taskId, state,
                    "{\"resourceType\":\"Task\",\"status\":\"" + state + "\",\"meta\":{\"versionId\":\"1\"}}", now);
            task.setAttempts(attempts);
            task.setLeaseExpiresAt(lease);
            task.setDeadlineAt(deadline != null ? deadline : now.plus(Duration.ofMinutes(2)));
            pacote.definirTarefa(task);
            pacotes.save(pacote);
        });
        return taskId;
    }

    Map<String, Object> task(String taskId) {
        return jdbc.queryForMap("SELECT * FROM tarefas_analise WHERE identificador = ?", taskId);
    }

    JsonNode taskJson(String taskId) {
        return Payloads.parse(jdbc.queryForObject("SELECT recurso_json FROM tarefas_analise WHERE identificador = ?",
                String.class, taskId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Entradas geradas pelo worker; JSON lido como texto (o H2 devolve JSON como bytes). */
    List<Map<String, Object>> entries() {
        return jdbc.query("SELECT tipo_recurso, recurso_json FROM entradas_pacote", (rs, row) -> Map.<String, Object>of(
                "tipo_recurso", rs.getString(1), "recurso_json", rs.getString(2)));
    }

    static String verdict(JsonNode observation) {
        return observation.at("/valueCodeableConcept/coding/0/code").asText();
    }

    static String verdict(Observation observation) {
        return observation.getValueCodeableConcept().getCodingFirstRep().getCode();
    }

    @Test
    void metricsDiscriminateBlurAndReportUnsupportedCriteria() {
        byte[] sharp = TestImages.qualityJpeg("sharp");
        byte[] blurry = TestImages.qualityJpeg("blurred");
        assertThat(QualidadeImagemAnalyzer.measure(sharp).sharpness())
                .isGreaterThan(QualidadeImagemAnalyzer.measure(blurry).sharpness() * 10);
        Observation result = QualidadeImagemAnalyzer.analyze(sharp, media(sharp), "algorithm", Instant.now(), null);
        assertThat(verdict(result)).isEqualTo("aceita-com-ressalva");
        assertThat(result.getComponent().stream().filter(c -> c.hasDataAbsentReason()).count())
                .isEqualTo(QualidadeImagemAnalyzer.UNSUPPORTED_CRITERIA.size());
        assertThat(result.getComponent().stream().filter(c -> c.hasValueQuantity()))
                .allMatch(c -> c.hasReferenceRange());
        assertThat(verdict(QualidadeImagemAnalyzer.analyze(blurry, media(blurry), "algorithm", Instant.now(), null)))
                .isEqualTo("rejeitada");
    }

    @Test
    void completedTaskOutputsAndProvenanceAreAtomicAndStable() {
        String taskId = queuedTask(TestImages.qualityJpeg("sharp"));
        assertThat(processor.processNextTask()).isTrue();
        Map<String, Object> row = task(taskId);
        JsonNode payload = taskJson(taskId);
        assertThat(row.get("estado")).isEqualTo("completed");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("id_versao")).isEqualTo(3);
        assertThat(payload.at("/businessStatus/coding/0/code").asText()).isEqualTo("aceita-com-ressalva");
        assertThat(payload.at("/executionPeriod/end").asText()).isNotBlank();
        assertThat(payload.get("input").size()).isEqualTo(1);
        assertThat(payload.get("output").size()).isEqualTo(1);
        List<Map<String, Object>> outputs = entries();
        assertThat(outputs.stream().map(e -> e.get("tipo_recurso")).collect(Collectors.toSet()))
                .isEqualTo(Set.of("Device", "Provenance", "Observation"));
        JsonNode provenance = outputs.stream().filter(e -> e.get("tipo_recurso").equals("Provenance"))
                .map(e -> Payloads.parse(e.get("recurso_json").toString().getBytes())).findFirst().orElseThrow();
        assertThat(provenance.at("/entity/0/what/identifier/value").asText()).startsWith("ni:///sha-256;");

        assertThat(processor.processTask(taskId)).isFalse();
        assertThat(processor.processNextTask()).isFalse();
        assertThat(taskJson(taskId)).isEqualTo(payload);
        assertThat(entries()).hasSize(3);
    }

    @Test
    void rejectedPhotoCompletesTaskInsteadOfFailing() {
        String taskId = queuedTask(TestImages.qualityJpeg("dark"));
        assertThat(processor.processTask(taskId)).isTrue();
        assertThat(task(taskId).get("estado")).isEqualTo("completed");
        assertThat(taskJson(taskId).at("/businessStatus/coding/0/code").asText()).isEqualTo("rejeitada");
    }

    @Test
    void multiplePhotosEachGetResultAndTaskUsesWorstVerdict() {
        String taskId = queuedTask(List.of(TestImages.qualityJpeg("sharp"), TestImages.qualityJpeg("dark")),
                "accepted", 0, null, null);
        assertThat(processor.processTask(taskId)).isTrue();
        JsonNode payload = taskJson(taskId);
        assertThat(task(taskId).get("estado")).isEqualTo("completed");
        assertThat(payload.at("/businessStatus/coding/0/code").asText()).isEqualTo("rejeitada");
        assertThat(payload.get("input").size()).isEqualTo(2);
        assertThat(payload.get("output").size()).isEqualTo(2);
        List<JsonNode> results = entries().stream().filter(e -> e.get("tipo_recurso").equals("Observation"))
                .map(e -> Payloads.parse(e.get("recurso_json").toString().getBytes())).toList();
        assertThat(results.stream().map(QualidadeWorkerTest::verdict).collect(Collectors.toSet()))
                .isEqualTo(Set.of("aceita-com-ressalva", "rejeitada"));
        assertThat(results.stream().map(r -> r.at("/focus/0/reference").asText()).distinct()).hasSize(2);
    }

    @Test
    void transientFailureRetriesThenCompletes() {
        String taskId = queuedTask(TestImages.qualityJpeg("sharp"));
        processor.setObservationFactory((bytes, media, device, issued, reference) -> {
            throw new IllegalStateException("arbitrary sensitive exception never stored");
        });
        assertThat(processor.processTask(taskId)).isTrue();
        Map<String, Object> row = task(taskId);
        assertThat(row.get("estado")).isEqualTo("accepted");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("next_attempt_at")).isNotNull();
        assertThat(row.get("last_error")).isEqualTo("falha-tecnica");
        assertThat(processor.processTask(taskId)).isFalse();

        jdbc.update("UPDATE tarefas_analise SET next_attempt_at = ? WHERE identificador = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(1)), taskId);
        processor.setObservationFactory(null);
        assertThat(processor.processTask(taskId)).isTrue();
        assertThat(task(taskId).get("estado")).isEqualTo("completed");
        assertThat(task(taskId).get("attempts")).isEqualTo(2);
    }

    @Test
    void expiredLeaseIsRecoveredAndLiveLeaseNotStolen() {
        Instant now = Instant.now();
        String taskId = queuedTask(TestImages.qualityJpeg("sharp"), "in-progress", 1, now.plusSeconds(50), null);
        assertThat(processor.processTask(taskId)).isFalse();
        jdbc.update("UPDATE tarefas_analise SET lease_expires_at = ? WHERE identificador = ?",
                java.sql.Timestamp.from(now.minusSeconds(1)), taskId);
        assertThat(processor.processTask(taskId)).isTrue();
        assertThat(task(taskId).get("estado")).isEqualTo("completed");
        assertThat(task(taskId).get("attempts")).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"true,0,tempo-esgotado", "false,3,limite-tentativas"})
    void deadlineAndAttemptLimitTerminateQueue(boolean expired, int attempts, String reason) {
        Instant deadline = Instant.now().plusSeconds(expired ? -1 : 30);
        String taskId = queuedTask(TestImages.qualityJpeg("sharp"), "accepted", attempts, null, deadline);
        assertThat(processor.processTask(taskId)).isTrue();
        assertThat(task(taskId).get("estado")).isEqualTo("failed");
        assertThat(task(taskId).get("last_error")).isEqualTo(reason);
        assertThat(entries()).isEmpty();
    }

    @Test
    void invalidPersistedJpegFailsWithoutRetry() {
        String taskId = queuedTask("not a jpeg".getBytes());
        assertThat(processor.processTask(taskId)).isTrue();
        Map<String, Object> row = task(taskId);
        assertThat(row.get("estado")).isEqualTo("failed");
        assertThat(row.get("last_error")).isEqualTo("imagem-invalida");
        assertThat(row.get("next_attempt_at")).isNull();
    }

    @Test
    void transientAttemptExhaustionFinishesFailed() {
        String taskId = queuedTask(TestImages.qualityJpeg("sharp"), "accepted", 2, null, null);
        processor.setObservationFactory((bytes, media, device, issued, reference) -> {
            throw new IllegalStateException("failure");
        });
        assertThat(processor.processTask(taskId)).isTrue();
        assertThat(task(taskId).get("estado")).isEqualTo("failed");
        assertThat(task(taskId).get("last_error")).isEqualTo("limite-tentativas");
    }

    @Test
    void staleWorkerCannotWriteAfterNewClaim() {
        String taskId = queuedTask(TestImages.qualityJpeg("sharp"));
        processor.setObservationFactory((bytes, media, device, issued, reference) -> {
            // Simula outro worker recuperando a lease e avançando a geração.
            jdbc.update("UPDATE tarefas_analise SET attempts = 2 WHERE identificador = ?", taskId);
            return QualidadeImagemAnalyzer.analyze(bytes, media, device, issued, reference);
        });
        assertThat(processor.processTask(taskId)).isFalse();
        assertThat(task(taskId).get("estado")).isEqualTo("in-progress");
        assertThat(entries()).isEmpty();
    }

    @Test
    void twoWorkersDoNotAnalyzeSameLiveClaim() throws Exception {
        String taskId = queuedTask(TestImages.qualityJpeg("sharp"));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        processor.setObservationFactory((bytes, media, device, issued, reference) -> {
            started.countDown();
            try {
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(error);
            }
            return QualidadeImagemAnalyzer.analyze(bytes, media, device, issued, reference);
        });
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> processor.processTask(taskId));
        try {
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(CompletableFuture.supplyAsync(() -> processor.processTask(taskId)).get(10, TimeUnit.SECONDS))
                    .isFalse();
        } finally {
            release.countDown();
        }
        assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
        assertThat(task(taskId).get("estado")).isEqualTo("completed");
        assertThat(entries()).hasSize(3);
    }
}
