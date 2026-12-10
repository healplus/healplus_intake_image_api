package br.com.healplus.intake.qualidade;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;

/** Porta de tests/test_worker_integration.py: intake, worker, resultado e isolamento. */
class WorkerIntegracaoTest extends IntegrationTest {

    private static final String[] HEADERS = {"Content-Type", FHIR_JSON, "Accept", FHIR_JSON};

    @Test
    void intakeWorkerResultsReplayAndClientIsolation() throws Exception {
        ObjectNode payload = Payloads.intake();
        MvcResult response = submit(payload, HEADERS);
        assertThat(status(response)).isEqualTo(202);
        JsonNode accepted = json(response);
        String taskPath = header(response, "Content-Location");
        String oldEtag = header(response, "ETag");
        assertThat(accepted.has("output")).isFalse();
        assertThat(accepted.has("partOf")).isFalse();
        MvcResult initial = read(taskPath);
        assertThat(header(initial, "ETag")).isEqualTo(oldEtag);
        assertThat(json(initial)).isEqualTo(accepted);

        String bundleReference = accepted.at("/focus/reference").asText();
        MvcResult bundleBefore = read(fhir(bundleReference));
        JsonNode snapshot = json(bundleBefore);
        JsonNode originalImage = Payloads.resources(snapshot).stream()
                .filter(r -> r.get("resourceType").asText().equals("Media")).findFirst().orElseThrow();

        assertThat(processor.processTask(accepted.get("id").asText())).isTrue();

        MvcResult completedResponse = read(taskPath, "If-None-Match", oldEtag);
        assertThat(status(completedResponse)).isEqualTo(200);
        JsonNode completed = json(completedResponse);
        assertThat(completed.get("status").asText()).isEqualTo("completed");
        assertThat(header(completedResponse, "ETag")).isNotEqualTo(oldEtag);
        assertThat(status(read(taskPath, "If-None-Match", header(completedResponse, "ETag")))).isEqualTo(304);
        // Foto sintética 64x48 lisa: abaixo da dimensão mínima e sem nitidez.
        assertThat(completed.at("/businessStatus/coding/0/code").asText()).isEqualTo("rejeitada");

        String resultRef = completed.at("/output/0/valueReference/reference").asText();
        MvcResult resultResponse = read(fhir(resultRef));
        assertThat(status(resultResponse)).isEqualTo(200);
        JsonNode result = json(resultResponse);
        assertThat(result.get("focus").toString())
                .isEqualTo("[{\"reference\":\"Media/" + originalImage.get("id").asText() + "\"}]");
        assertThat(result.at("/device/reference").asText()).startsWith("Device/");
        assertThat(status(read(fhir(result.at("/device/reference").asText())))).isEqualTo(200);
        assertThat(status(read(fhir(resultRef), "Authorization", "Bearer " + OTHER_TOKEN))).isEqualTo(404);

        MvcResult replay = submit(payload, HEADERS);
        assertThat(status(replay)).isEqualTo(200);
        assertThat(json(replay).get("id")).isEqualTo(accepted.get("id"));
        assertThat(json(replay).get("status").asText()).isEqualTo("completed");
        assertThat(json(replay).get("output")).isEqualTo(completed.get("output"));

        MvcResult bundleAfter = read(fhir(bundleReference));
        assertThat(json(bundleAfter)).isEqualTo(snapshot);
        assertThat(header(bundleAfter, "ETag")).isEqualTo(header(bundleBefore, "ETag"));
        JsonNode imageAfter = json(read(fhir("Media/" + originalImage.get("id").asText())));
        assertThat(imageAfter.at("/content/data")).isEqualTo(originalImage.at("/content/data"));
        assertThat(Base64.getDecoder().decode(imageAfter.at("/content/data").asText())).isNotEmpty();
        assertThat(header(resultResponse, "Cache-Control")).contains("private");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pacotes_fhir", Integer.class)).isEqualTo(1);
        long analysisProvenance = jdbc.queryForList(
                "SELECT recurso_json FROM entradas_pacote WHERE tipo_recurso = 'Provenance'", String.class).stream()
                .map(json -> Payloads.parse(json.getBytes()))
                .filter(p -> p.at("/activity/coding/0/code").asText().equals("analise-qualidade-imagem"))
                .count();
        assertThat(analysisProvenance).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eventos_auditoria", Integer.class)).isPositive();
    }

    @Test
    void pollByModifiedSinceObservesCompletionInSameSecond() throws Exception {
        MvcResult response = submit(Payloads.intake(), HEADERS);
        assertThat(status(response)).isEqualTo(202);
        JsonNode accepted = json(response);
        Instant created = Instant.parse(accepted.at("/meta/lastUpdated").asText());
        Instant sameSecond = created.truncatedTo(ChronoUnit.SECONDS).plusNanos(999_000_000);
        processor.setClock(() -> sameSecond);

        assertThat(processor.processTask(accepted.get("id").asText())).isTrue();

        MvcResult updated = read(header(response, "Content-Location"),
                "If-Modified-Since", header(response, "Last-Modified"));
        assertThat(status(updated)).isEqualTo(200);
        assertThat(json(updated).get("status").asText()).isEqualTo("completed");
    }
}
