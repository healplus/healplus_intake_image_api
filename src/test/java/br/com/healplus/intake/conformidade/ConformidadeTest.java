package br.com.healplus.intake.conformidade;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import org.hl7.fhir.r4.model.Media;
import org.hl7.fhir.r4.model.Observation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import br.com.healplus.intake.qualidade.service.QualidadeImagemAnalyzer;
import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;
import br.com.healplus.intake.support.TestImages;

/** Porta de tests/test_conformance.py. */
class ConformidadeTest extends IntegrationTest {

    @Autowired
    FhirJson fhirJson;

    @Test
    void syntheticExampleMatchesCurrentInputContract() {
        ObjectNode payload = Payloads.intake();
        ObjectNode media = Payloads.media(payload);
        assertThat(Base64.getDecoder().decode(media.at("/content/data").asText()))
                .hasSize(media.at("/content/size").asInt());
    }

    @Test
    void capabilitiesExposeRealSoftwareVersionAndAuthenticationDescription() throws Exception {
        MvcResult response = read(fhir("metadata"), "Authorization", null);
        assertThat(status(response)).isEqualTo(200);
        JsonNode metadata = json(response);
        assertThat(metadata.at("/software/version").asText()).isEqualTo("0.2.0");
        JsonNode rest = metadata.at("/rest/0");
        assertThat(rest.at("/security/description").asText()).contains("Bearer");
        assertThat(rest.at("/security/service").isMissingNode() || rest.at("/security/service").isEmpty()).isTrue();
        JsonNode observation = null;
        for (JsonNode resource : rest.get("resource")) {
            if (resource.get("type").asText().equals("Observation")) {
                observation = resource;
            }
        }
        assertThat(observation).isNotNull();
        boolean found = false;
        for (JsonNode profile : observation.get("supportedProfile")) {
            found |= profile.asText().endsWith("HealPlusResultadoQualidadeImagem|1.1.0");
        }
        assertThat(found).isTrue();
    }

    @Test
    void resultProfileFocusAndClosedBindingArePublished() throws Exception {
        JsonNode profile = json(read(fhir("StructureDefinition/HealPlusResultadoQualidadeImagem")));
        JsonNode verdicts = json(read(fhir("ValueSet/veredito-qualidade-imagem")));
        assertThat(profile.get("version").asText()).isEqualTo(FhirConstants.PROFILE_VERSION);
        assertThat(profile.get("url").asText()).doesNotContain("|");
        JsonNode focus = null;
        JsonNode componentCode = null;
        for (JsonNode element : profile.at("/differential/element")) {
            if (element.get("path").asText().equals("Observation.focus")) {
                focus = element;
            }
            if (element.get("path").asText().equals("Observation.component.code")) {
                componentCode = element;
            }
        }
        assertThat(focus.at("/type/0/targetProfile/0").asText()).endsWith("HealPlusImagemClinica|1.1.0");
        assertThat(componentCode.at("/binding/strength").asText()).isEqualTo("required");
        Set<String> codes = new HashSet<>(verdicts.at("/compose/include/0/concept").findValuesAsText("code"));
        assertThat(codes).isEqualTo(Set.of("aceita", "aceita-com-ressalva", "rejeitada"));
    }

    @Test
    void workerOutputCodesAreDefinedInPublishedTerminology() throws Exception {
        byte[] jpeg = TestImages.qualityJpeg("sharp");
        Media media = fhirJson.parse(Media.class, """
                {"resourceType":"Media","id":"m1","status":"completed",
                 "content":{"contentType":"image/jpeg","size":%d}}""".formatted(jpeg.length));
        Observation output = QualidadeImagemAnalyzer.analyze(jpeg, media, "test-algorithm", Instant.now(), null);
        JsonNode json = Payloads.parse(fhirJson.encode(output).getBytes());
        Payloads.walk(json, node -> {
            String system = node.path("system").asText("");
            if (system.startsWith(FhirConstants.CODE_SYSTEM_BASE)) {
                String name = system.substring(FhirConstants.CODE_SYSTEM_BASE.length());
                try {
                    MvcResult response = read(fhir("CodeSystem/" + name));
                    assertThat(status(response)).as(name).isEqualTo(200);
                    JsonNode codeSystem = json(response);
                    assertThat(codeSystem.get("concept").findValuesAsText("code")).contains(node.get("code").asText());
                    assertThat(node.get("version").asText()).isEqualTo(codeSystem.get("version").asText());
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            }
        });
        assertThat(json.get("status").asText()).isEqualTo("preliminary");
        assertThat(json.at("/valueCodeableConcept/coding/0/code").asText()).isEqualTo("aceita-com-ressalva");
    }

    @Test
    void unknownTerminologyReturnsFhirOutcome() throws Exception {
        MvcResult response = read(fhir("CodeSystem/nonexistent"));
        assertThat(status(response)).isEqualTo(404);
        assertThat(json(response).get("resourceType").asText()).isEqualTo("OperationOutcome");
    }
}
