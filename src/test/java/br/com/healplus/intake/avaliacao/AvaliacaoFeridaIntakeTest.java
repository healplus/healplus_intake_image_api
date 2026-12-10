package br.com.healplus.intake.avaliacao;

import static br.com.healplus.intake.support.Payloads.bundle;
import static br.com.healplus.intake.support.Payloads.entries;
import static br.com.healplus.intake.support.Payloads.media;
import static br.com.healplus.intake.support.Payloads.resourceWithId;
import static br.com.healplus.intake.support.Payloads.resources;
import static br.com.healplus.intake.support.Payloads.walk;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;

/** Porta de tests/test_fhir_avaliacao_ferida.py. */
class AvaliacaoFeridaIntakeTest extends IntegrationTest {

    private static final String[] ASYNC = {"Content-Type", FHIR_JSON, "Prefer", "respond-async"};

    @Test
    void submitWoundAssessmentPersistsFhirResources() throws Exception {
        MvcResult response = submit(Payloads.intake(), "Accept", FHIR_JSON, "Content-Type", FHIR_JSON,
                "Prefer", "respond-async");

        assertThat(status(response)).isEqualTo(202);
        assertThat(response.getResponse().getContentType()).startsWith(FHIR_JSON);
        assertThat(Integer.parseInt(header(response, "Retry-After"))).isGreaterThanOrEqualTo(1);
        JsonNode task = json(response);
        assertThat(task.get("resourceType").asText()).isEqualTo("Task");
        assertThat(task.get("status").asText()).isEqualTo("accepted");
        assertThat(header(response, "Content-Location")).endsWith(task.get("id").asText());

        JsonNode taskRead = json(read(header(response, "Content-Location"), "Accept", FHIR_JSON));
        JsonNode bundle = json(read(fhir(task.at("/focus/reference").asText()), "Accept", FHIR_JSON));
        assertThat(taskRead.get("status").asText()).isEqualTo("accepted");
        assertThat(bundle.get("resourceType").asText()).isEqualTo("Bundle");
        List<ObjectNode> resources = resources(bundle);
        ObjectNode media = byType(resources, "Media");
        ObjectNode patient = byType(resources, "Patient");
        UUID.fromString(bundle.get("id").asText());
        resources.forEach(resource -> UUID.fromString(resource.get("id").asText()));
        assertThat(task.at("/for/reference").asText()).isEqualTo("Patient/" + patient.get("id").asText());
        assertThat(media.at("/meta/profile").toString())
                .contains("https://healplus.com.br/fhir/StructureDefinition/HealPlusImagemClinica|1.1.0");

        String mediaUrl = fhir("Media/" + media.get("id").asText());
        MvcResult mediaResponse = read(mediaUrl, "Accept", FHIR_JSON);
        assertThat(json(mediaResponse).get("resourceType").asText()).isEqualTo("Media");
        assertThat(header(mediaResponse, "ETag")).isNotNull();
        assertThat(header(mediaResponse, "Last-Modified")).isNotNull();
        MvcResult unchanged = read(mediaUrl, "Accept", FHIR_JSON, "If-None-Match", header(mediaResponse, "ETag"));
        assertThat(status(unchanged)).isEqualTo(304);
    }

    @Test
    void invalidFhirRequestReturnsOperationOutcome() throws Exception {
        MvcResult invalid = submit("{\"resourceType\":\"Parameters\",\"parameter\":[]}", ASYNC);
        MvcResult unsupported = submit("{}", "Content-Type", "application/json");

        assertThat(status(invalid)).isEqualTo(422);
        assertThat(json(invalid).get("resourceType").asText()).isEqualTo("OperationOutcome");
        assertThat(json(invalid).at("/issue/0/expression").toString()).isEqualTo("[\"Parameters\"]");
        assertThat(status(unsupported)).isEqualTo(415);
        assertThat(json(unsupported).at("/issue/0/code").asText()).isEqualTo("not-supported");
    }

    @Test
    void profileRequiresALiteralPatientReference() throws Exception {
        ObjectNode payload = Payloads.intake();
        ObjectNode subject = media(payload).putObject("subject");
        subject.putObject("identifier").put("system", "https://healplus.com.br/patients").put("value", "12345");

        MvcResult response = submit(payload, ASYNC);

        assertThat(status(response)).isEqualTo(422);
        assertThat(json(response).get("resourceType").asText()).isEqualTo("OperationOutcome");
    }

    @Test
    void requiresAllMandatoryObservationProfiles() throws Exception {
        ObjectNode payload = Payloads.intake();
        ArrayNode entries = entries(payload);
        for (int i = entries.size() - 1; i >= 0; i--) {
            if ("obs-qualidade".equals(entries.get(i).at("/resource/id").asText())) {
                entries.remove(i);
            }
        }

        MvcResult response = submit(payload, ASYNC);

        assertThat(status(response)).isEqualTo(422);
        assertThat(json(response).get("resourceType").asText()).isEqualTo("OperationOutcome");
    }

    @Test
    void allowsAdditionalComorbidityConditions() throws Exception {
        ObjectNode payload = Payloads.intake();
        entries(payload).add(Payloads.MAPPER.readTree("""
                {"fullUrl": "urn:uuid:90000000-0000-4000-8000-000000000001",
                 "resource": {
                   "resourceType": "Condition", "id": "comorbidity-001",
                   "clinicalStatus": {"coding": [{"code": "active"}]},
                   "verificationStatus": {"coding": [{"code": "confirmed"}]},
                   "category": [{"coding": [{"code": "comorbidade"}]}],
                   "code": {"coding": [{"code": "diabetes"}]},
                   "subject": {"reference": "urn:uuid:10000000-0000-4000-8000-000000000001"},
                   "encounter": {"reference": "urn:uuid:30000000-0000-4000-8000-000000000001"},
                   "recordedDate": "2026-10-19T22:00:00Z",
                   "recorder": {"reference": "urn:uuid:20000000-0000-4000-8000-000000000001"},
                   "bodySite": [{"coding": [{"code": "na"}]}]}}
                """));

        assertThat(status(submit(payload, ASYNC))).isEqualTo(202);
    }

    @Test
    void rejectsObservationFocusOutsideWoundCondition() throws Exception {
        ObjectNode payload = Payloads.intake();
        resourceWithId(payload, "obs-dim").putArray("focus").addObject().put("reference", "urn:uuid:media-001");

        MvcResult response = submit(payload, ASYNC);

        assertThat(status(response)).isEqualTo(422);
        assertThat(json(response).get("resourceType").asText()).isEqualTo("OperationOutcome");
    }

    @Test
    void rejectsDuplicateResourceIdentityInBundle() throws Exception {
        ObjectNode payload = Payloads.intake();
        ObjectNode duplicate = Payloads.entryWithId(payload, "obs-dim").deepCopy();
        duplicate.put("fullUrl", "urn:uuid:90000000-0000-4000-8000-000000000042");
        entries(payload).add(duplicate);

        MvcResult response = submit(payload, ASYNC);

        assertThat(status(response)).isEqualTo(422);
        assertThat(json(response).at("/issue/0/code").asText()).isEqualTo("invalid");
    }

    @Test
    void rejectsAnyEncounterParticipantNotMatchingPractitioner() throws Exception {
        ObjectNode payload = Payloads.intake();
        ((ArrayNode) Payloads.ofType(payload, "Encounter").get("participant")).addObject()
                .putObject("individual").put("reference", "urn:uuid:10000000-0000-1000-8000-000000000001");

        MvcResult response = submit(payload, ASYNC);

        assertThat(status(response)).isEqualTo(422);
        assertThat(json(response).at("/issue/0/code").asText()).isEqualTo("invalid");
    }

    @Test
    void submitWoundAssessmentAllowsMissingAsyncPreference() throws Exception {
        assertThat(status(submitFhir(Payloads.intake()))).isEqualTo(202);
    }

    @Test
    void contentNegotiationReturnsRequestedJsonRepresentation() throws Exception {
        MvcResult response = submit(Payloads.intake(), "Accept", "application/json", "Content-Type", FHIR_JSON,
                "Prefer", "respond-async");

        assertThat(status(response)).isEqualTo(202);
        assertThat(response.getResponse().getContentType()).startsWith("application/json");
    }

    @Test
    void conformanceResourcesArePublished() throws Exception {
        JsonNode metadata = json(read(fhir("metadata"), "Accept", FHIR_JSON));
        assertThat(metadata.get("resourceType").asText()).isEqualTo("CapabilityStatement");
        Set<String> types = new HashSet<>();
        metadata.at("/rest/0/resource").forEach(item -> types.add(item.get("type").asText()));
        assertThat(types).contains("Task", "Bundle", "Encounter", "Condition", "Observation", "Media");
        assertThat(json(read(fhir("OperationDefinition/avaliar-feridas"))).get("resourceType").asText())
                .isEqualTo("OperationDefinition");
        JsonNode profile = json(read(fhir("StructureDefinition/HealPlusImagemClinica"), "Accept", FHIR_JSON));
        assertThat(profile.get("fhirVersion").asText()).isEqualTo("4.0.1");
        assertThat(profile.get("id").asText()).isEqualTo("HealPlusImagemClinica");
        assertThat(profile.get("name").asText()).isEqualTo("HealPlusImagemClinica");
        assertThat(profile.get("title").asText()).isEqualTo("Imagem Clínica HealPlus");
        assertThat(profile.get("language").asText()).isEqualTo("pt-BR");
        assertThat(profile.get("description").asText()).contains("fotografia clínica JPEG");
        assertThat(json(read(fhir("StructureDefinition/HealPlusAtendimentoAvaliacaoFerida"))).get("type").asText())
                .isEqualTo("Encounter");
        assertThat(json(read(fhir("StructureDefinition/HealPlusDimensoesFerida"))).get("type").asText())
                .isEqualTo("Observation");
    }

    @Test
    void readsEncounterConditionAndObservationResources() throws Exception {
        MvcResult submit = submit(Payloads.intake(), ASYNC);
        assertThat(status(submit)).isEqualTo(202);

        JsonNode bundle = json(read(fhir(json(submit).at("/focus/reference").asText())));
        List<ObjectNode> resources = resources(bundle);
        String observationId = resources.stream()
                .filter(resource -> resource.get("resourceType").asText().equals("Observation"))
                .filter(resource -> resource.at("/code/coding").findValuesAsText("code").contains("dimensoes-ferida"))
                .findFirst().orElseThrow().get("id").asText();
        for (String reference : List.of("Encounter/" + byType(resources, "Encounter").get("id").asText(),
                "Condition/" + byType(resources, "Condition").get("id").asText(),
                "Observation/" + observationId)) {
            MvcResult response = read(fhir(reference), "Accept", FHIR_JSON);
            assertThat(status(response)).isEqualTo(200);
            assertThat(json(response).get("resourceType").asText()).isEqualTo(reference.split("/")[0]);
        }
    }

    @Test
    void repeatedSubmissionReturnsOriginalTask() throws Exception {
        ObjectNode payload = Payloads.intake();
        MvcResult first = submitFhir(payload);
        MvcResult replay = submitFhir(payload);

        assertThat(status(first)).isEqualTo(202);
        assertThat(status(replay)).isEqualTo(200);
        assertThat(json(replay).get("id")).isEqualTo(json(first).get("id"));
        assertThat(header(replay, "Content-Location")).isEqualTo(header(first, "Content-Location"));
    }

    @Test
    void reusedIdentifierWithChangedContentConflicts() throws Exception {
        ObjectNode payload = Payloads.intake();
        assertThat(status(submitFhir(payload))).isEqualTo(202);
        ((ObjectNode) entries(payload).get(0).at("/resource/identifier/0")).put("value", "CHANGED");

        MvcResult changed = submitFhir(payload);

        assertThat(status(changed)).isEqualTo(409);
        assertThat(json(changed).get("resourceType").asText()).isEqualTo("OperationOutcome");
    }

    @Test
    void assignsServerIdsWhenAllClientIdsAreOmitted() throws Exception {
        ObjectNode payload = Payloads.intake();
        bundle(payload).remove("id");
        entries(payload).forEach(entry -> ((ObjectNode) entry.get("resource")).remove("id"));

        MvcResult first = submitFhir(payload);
        assertThat(status(first)).isEqualTo(202);
        UUID.fromString(json(first).get("id").asText());
        JsonNode stored = json(read(fhir(json(first).at("/focus/reference").asText())));
        UUID.fromString(stored.get("id").asText());
        Set<String> identities = new HashSet<>();
        for (ObjectNode resource : resources(stored)) {
            UUID.fromString(resource.get("id").asText());
            identities.add(resource.get("resourceType").asText() + "/" + resource.get("id").asText());
        }
        walk(stored, node -> {
            if (node.has("reference")) {
                assertThat(identities).contains(node.get("reference").asText());
            }
            node.properties().forEach(field -> {
                if (field.getValue().isArray()) {
                    assertThat(field.getValue().size()).as("FHIR não permite arrays vazios").isPositive();
                }
            });
        });

        MvcResult replay = submitFhir(payload);
        assertThat(status(replay)).isEqualTo(200);
        assertThat(json(replay).get("id")).isEqualTo(json(first).get("id"));
    }

    @Test
    void retainsSupportForClientRelativeReferences() throws Exception {
        ObjectNode payload = Payloads.intake();
        Map<String, String> references = new HashMap<>();
        entries(payload).forEach(entry -> references.put(entry.get("fullUrl").asText(),
                entry.at("/resource/resourceType").asText() + "/" + entry.at("/resource/id").asText()));
        walk(bundle(payload), node -> {
            if (node.has("reference") && references.containsKey(node.get("reference").asText())) {
                node.put("reference", references.get(node.get("reference").asText()));
            }
        });

        MvcResult response = submitFhir(payload);

        assertThat(status(response)).isEqualTo(202);
        String patient = json(response).at("/for/reference").asText();
        assertThat(patient).isNotEqualTo("Patient/patient-001");
        UUID.fromString(patient.split("/")[1]);
    }

    @Test
    void internalPersistenceNamesAreInBrazilianPortuguese() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("pacotes_fhir", "entradas_pacote", "imagens_clinicas",
                "codificacoes_tipo_imagem", "tarefas_analise", "eventos_auditoria");
        List<String> columns = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'pacotes_fhir'", String.class);
        assertThat(columns).contains("identificador", "sistema_identificador", "valor_identificador",
                "recurso_json", "cliente_id");
    }

    private static ObjectNode byType(List<ObjectNode> resources, String type) {
        return resources.stream().filter(resource -> type.equals(resource.get("resourceType").asText()))
                .findFirst().orElseThrow();
    }
}
