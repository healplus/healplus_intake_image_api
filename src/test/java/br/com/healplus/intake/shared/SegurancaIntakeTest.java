package br.com.healplus.intake.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import br.com.healplus.intake.shared.web.RequestLimitsFilterAccess;
import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;

/** Porta de test_security_intake.py e test_request_limits_and_audit_failures.py. */
class SegurancaIntakeTest extends IntegrationTest {

    private static final String OTHER_AUTH = "Bearer " + OTHER_TOKEN;

    private List<JsonNode> auditRecords() {
        List<JsonNode> records = new ArrayList<>();
        jdbc.queryForList("SELECT recurso_json FROM eventos_auditoria ORDER BY registrado_em, identificador",
                String.class).forEach(json -> records.add(Payloads.parse(json.getBytes())));
        return records;
    }

    @Test
    void requiresBearerToken() throws Exception {
        MvcResult response = read(fhir("Task/00000000-0000-4000-8000-000000000001"), "Authorization", null);
        assertThat(status(response)).isEqualTo(401);
        assertThat(json(response).get("resourceType").asText()).isEqualTo("OperationOutcome");
        assertThat(json(response).at("/issue/0/code").asText()).isEqualTo("login");
        assertThat(header(response, "WWW-Authenticate")).startsWith("Bearer");
        assertThat(auditRecords().getFirst().get("outcomeDesc").asText()).isEqualTo("HTTP 401");
    }

    @Test
    void rejectsUnknownBearerToken() throws Exception {
        MvcResult response = read(fhir("Task/missing"), "Authorization", "Bearer invalid-secret");
        assertThat(status(response)).isEqualTo(401);
        String serialized = auditRecords().toString();
        assertThat(serialized).doesNotContain("invalid-secret").contains("anonymous");
    }

    @Test
    void failsClosedWhenNoClientsAreConfigured() throws Exception {
        properties.setClientTokens(Map.of());
        MvcResult response = read(fhir("Task/missing"));
        assertThat(status(response)).isEqualTo(503);
        assertThat(json(response).get("resourceType").asText()).isEqualTo("OperationOutcome");
    }

    @Test
    void requiresHttpsWhenEnabled() throws Exception {
        properties.setRequireHttps(true);
        MvcResult response = read(fhir("Task/missing"), "X-Forwarded-Proto", "https");
        assertThat(status(response)).isEqualTo(403);
        assertThat(json(response).at("/issue/0/code").asText()).isEqualTo("security");
    }

    @Test
    void everyClinicalResourceIsIsolatedByAuthenticatedClient() throws Exception {
        ObjectNode payload = Payloads.intake();
        Payloads.entries(payload).add(Payloads.MAPPER.readTree("""
                {"fullUrl": "urn:uuid:80000000-0000-4000-8000-000000000001",
                 "resource": {"resourceType": "Device", "id": "camera-001", "status": "active",
                   "manufacturer": "Sintético", "deviceName": [{"name": "Demo", "type": "model-name"}],
                   "version": [{"value": "1.0.0"}]}}
                """));
        MvcResult submit = submitFhir(payload);
        assertThat(status(submit)).isEqualTo(202);
        String bundleUrl = fhir(json(submit).at("/focus/reference").asText());
        JsonNode stored = json(read(bundleUrl));
        List<String> urls = new ArrayList<>(List.of(header(submit, "Content-Location"), bundleUrl));
        stored.get("entry").forEach(entry -> urls.add(fhir(entry.at("/resource/resourceType").asText() + "/"
                + entry.at("/resource/id").asText())));
        assertThat(urls).anyMatch(url -> url.contains("/Device/"));
        for (String url : urls) {
            assertThat(status(read(url))).as(url).isEqualTo(200);
            MvcResult denied = read(url, "Authorization", OTHER_AUTH);
            assertThat(status(denied)).as(url).isEqualTo(404);
            assertThat(json(denied).get("resourceType").asText()).isEqualTo("OperationOutcome");
        }
    }

    @Test
    void idempotencyIdentifierIsScopedToEachClient() throws Exception {
        ObjectNode payload = Payloads.intake();
        MvcResult first = submitFhir(payload);
        MvcResult second = submit(payload, "Content-Type", FHIR_JSON, "Authorization", OTHER_AUTH);
        assertThat(status(first)).isEqualTo(202);
        assertThat(status(second)).isEqualTo(202);
        assertThat(json(first).get("id")).isNotEqualTo(json(second).get("id"));
        assertThat(json(first).get("focus")).isNotEqualTo(json(second).get("focus"));
        assertThat(status(read(header(second, "Content-Location")))).isEqualTo(404);
        assertThat(status(read(header(first, "Content-Location"), "Authorization", OTHER_AUTH))).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pacotes_fhir", Integer.class)).isEqualTo(2);
    }

    @Test
    void auditsSubmissionReadsAndConditionalReadsWithoutPayload() throws Exception {
        MvcResult submit = submitFhir(Payloads.intake());
        assertThat(status(submit)).isEqualTo(202);
        String url = header(submit, "Content-Location");
        MvcResult read = read(url);
        MvcResult unchanged = read(url, "If-None-Match", header(read, "ETag"));
        assertThat(status(read)).isEqualTo(200);
        assertThat(status(unchanged)).isEqualTo(304);

        List<JsonNode> events = auditRecords();
        List<JsonNode> http = events.stream().filter(e -> e.get("outcomeDesc").asText().startsWith("HTTP ")).toList();
        assertThat(http).extracting(e -> e.get("outcomeDesc").asText())
                .containsExactly("HTTP 202", "HTTP 200", "HTTP 304");
        assertThat(http).extracting(e -> e.get("action").asText()).containsExactly("C", "R", "R");
        assertThat(events).anyMatch(e -> e.get("outcomeDesc").asText().equals("Intake persistido"));
        assertThat(events).allMatch(e -> e.get("resourceType").asText().equals("AuditEvent"));
        assertThat(events).allMatch(e -> e.at("/agent/0/who/identifier/value").asText().equals("test-client"));
        String serialized = events.toString();
        assertThat(serialized).doesNotContain(TOKEN).doesNotContain(OTHER_TOKEN)
                .doesNotContain("PSEUD-00001").doesNotContain("Authorization");
    }

    @Test
    void rejectsPayloadLargerThanConfiguredLimit() throws Exception {
        properties.setMaxRequestBytes(1024);
        MvcResult response = submitFhir(Payloads.intake());
        assertThat(status(response)).isEqualTo(413);
        assertThat(json(response).get("resourceType").asText()).isEqualTo("OperationOutcome");
    }

    @Test
    void chunkedBodyLimitIsCheckedWithoutContentLength() throws Exception {
        assertThat(RequestLimitsFilterAccess.readBounded(new ByteArrayInputStream(new byte[1200]), 1024)).isNull();
        assertThat(RequestLimitsFilterAccess.readBounded(new ByteArrayInputStream(new byte[1024]), 1024))
                .hasSize(1024);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{invalid|application/fhir+json||422",
        "{}|text/plain||415",
        "{}|application/fhir+json|return=minimal|400",
    })
    void invalidSubmissionsAreAuditedBeforePayloadValidation(String content, String contentType, String prefer,
            int expected) throws Exception {
        MvcResult response = submit(content, "Content-Type", contentType, "Prefer", prefer);
        assertThat(status(response)).isEqualTo(expected);
        List<String[]> rows = jdbc.query("SELECT cliente_id, recurso_json FROM eventos_auditoria",
                (rs, row) -> new String[] {rs.getString(1), rs.getString(2)});
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst()[0]).isEqualTo("test-client");
        assertThat(Payloads.parse(rows.getFirst()[1].getBytes()).get("outcomeDesc").asText())
                .isEqualTo("HTTP " + expected);
    }

    @Test
    void nonmatchingEtagTakesPrecedenceOverFutureModifiedSince() throws Exception {
        MvcResult response = submitFhir(Payloads.intake());
        MvcResult read = read(header(response, "Content-Location"), "If-None-Match", "W/\"different\"",
                "If-Modified-Since", "Wed, 01 Jan 2031 00:00:00 GMT");
        assertThat(status(read)).isEqualTo(200);
    }

    @Test
    void persistedBundleHasResolvableFhirReferences() throws Exception {
        String base = "https://api.example.test/api/fhir/r4";
        properties.setFhirBaseUrl(base);
        MvcResult response = submit(Payloads.intake(), "Content-Type", FHIR_JSON, "Host", "untrusted.invalid");
        assertThat(status(response)).isEqualTo(202);
        JsonNode bundle = json(read(fhir(json(response).at("/focus/reference").asText())));
        List<String> identities = new ArrayList<>();
        bundle.get("entry").forEach(entry -> identities.add(entry.get("fullUrl").asText()));
        assertThat(identities).allMatch(url -> url.startsWith(base + "/"));
        Payloads.walk(bundle, node -> {
            if (node.has("reference")) {
                assertThat(identities).contains(base + "/" + node.get("reference").asText());
            }
        });
    }
}
