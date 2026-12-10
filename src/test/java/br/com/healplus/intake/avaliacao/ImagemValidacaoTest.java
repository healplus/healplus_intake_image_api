package br.com.healplus.intake.avaliacao;

import static br.com.healplus.intake.support.Payloads.entries;
import static br.com.healplus.intake.support.Payloads.media;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Parameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.DoubleNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import br.com.healplus.intake.avaliacao.validation.AvaliacaoFeridaValidator;
import br.com.healplus.intake.avaliacao.validation.JpegInspector;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.shared.fhir.FhirRequestException;
import br.com.healplus.intake.support.Payloads;
import br.com.healplus.intake.support.TestImages;
import ca.uhn.fhir.parser.DataFormatException;

/** Porta de tests/test_image_validation.py: integridade, privacidade e metadados da imagem. */
class ImagemValidacaoTest {

    private static final FhirJson FHIR = new FhirJson();
    private static final AvaliacaoFeridaValidator VALIDATOR = new AvaliacaoFeridaValidator(FHIR);

    private static Bundle validate(ObjectNode payload) {
        return VALIDATOR.validate(FHIR.parse(Parameters.class, Payloads.json(payload)));
    }

    /** Executa a validação e devolve a mensagem de erro (diagnostics ou erro de parse). */
    private static String failure(ObjectNode payload) {
        try {
            validate(payload);
        } catch (FhirRequestException error) {
            return error.getDiagnostics();
        } catch (DataFormatException error) {
            return String.valueOf(error.getMessage());
        }
        throw new AssertionError("A validação deveria falhar");
    }

    private static ObjectNode withAttachment(ObjectNode attachment) {
        ObjectNode payload = Payloads.intake();
        media(payload).set("content", attachment);
        return payload;
    }

    @Test
    void decodesRealSrgbJpeg() {
        byte[] jpeg = TestImages.jpeg();
        assertThat(JpegInspector.inspect(jpeg)).containsExactly(64, 48);
        assertThat(validate(withAttachment(TestImages.attachment(jpeg)))).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"size", "hash"})
    void requiresSizeAndSha1(String field) {
        ObjectNode attachment = TestImages.attachment(TestImages.jpeg());
        attachment.remove(field);
        assertThat(failure(withAttachment(attachment))).contains("obrigatório");
    }

    @Test
    void rejectsSizeMismatch() {
        ObjectNode attachment = TestImages.attachment(TestImages.jpeg());
        attachment.put("size", attachment.get("size").asInt() + 1);
        assertThat(failure(withAttachment(attachment))).contains("diverge");
    }

    @Test
    void rejectsSha1Mismatch() {
        ObjectNode attachment = TestImages.attachment(TestImages.jpeg());
        attachment.put("hash", Base64.getEncoder().encodeToString("0".repeat(20).getBytes()));
        assertThat(failure(withAttachment(attachment))).contains("diverge");
    }

    static byte[][] arbitraryBytes() {
        return new byte[][] {
            "not a JPEG".getBytes(),
            {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10},
            {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, (byte) 0xFF, (byte) 0xD9},
        };
    }

    @ParameterizedTest
    @MethodSource("arbitraryBytes")
    void rejectsArbitraryOrTruncatedBytes(byte[] data) {
        assertThat(failure(withAttachment(TestImages.attachment(data)))).contains("JPEG");
    }

    @Test
    void rejectsTruncatedRealJpeg() {
        byte[] data = TestImages.jpeg();
        assertThat(failure(withAttachment(TestImages.attachment(Arrays.copyOf(data, data.length - 20)))))
                .contains("JPEG");
    }

    @Test
    void rejectsPngMislabeledAsJpeg() {
        assertThat(failure(withAttachment(TestImages.attachment(TestImages.png(16, 16))))).contains("JPEG");
    }

    @Test
    void requiresEmbeddedIcc() {
        assertThat(failure(withAttachment(TestImages.attachment(TestImages.jpeg(64, 48, false, null)))))
                .contains("ICC");
    }

    @Test
    void rejectsFakeIccProfile() {
        byte[] fake = TestImages.withIccProfile(TestImages.jpeg(16, 16, false, null), "sRGB fake".getBytes());
        assertThat(failure(withAttachment(TestImages.attachment(fake)))).contains("ICC");
    }

    @Test
    void rejectsNonNormalizedOrientation() {
        byte[] jpeg = TestImages.jpeg(64, 48, true, TestImages.exif(Map.of(274, 6)));
        assertThat(failure(withAttachment(TestImages.attachment(jpeg)))).contains("orientação");
    }

    static Object[][] sensitiveExif() {
        return new Object[][] {
            {34853, Map.of(1, "N")},
            {42032, "Nome pessoal"},
            {42033, "SERIAL-1"},
            {315, "Nome do fotógrafo"},
        };
    }

    @ParameterizedTest
    @MethodSource("sensitiveExif")
    void rejectsSensitiveExif(int tag, Object value) {
        byte[] jpeg = TestImages.jpeg(64, 48, true, TestImages.exif(Map.of(tag, value)));
        assertThat(failure(withAttachment(TestImages.attachment(jpeg)))).contains("Remova GPS");
    }

    @Test
    void rejectsSensitiveNestedExif() {
        byte[] jpeg = TestImages.jpeg(64, 48, true, TestImages.exif(Map.of(34665, Map.of(42037, "LENS-SERIAL"))));
        assertThat(failure(withAttachment(TestImages.attachment(jpeg)))).contains("Remova GPS");
    }

    @Test
    void acceptsHarmlessExif() {
        byte[] jpeg = TestImages.jpeg(64, 48, true, TestImages.exif(Map.of(274, 1, 305, "app sintético")));
        assertThat(JpegInspector.inspect(jpeg)).containsExactly(64, 48);
    }

    @Test
    void checksPixelLimitBeforeDecode() {
        byte[] jpeg = TestImages.jpeg();
        // Reescreve o SOF0 para 6000x5000 (30 MP): rejeitado antes de decodificar.
        for (int i = 2; i < jpeg.length - 8; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == 0xC0) {
                jpeg[i + 5] = (byte) (5000 >> 8);
                jpeg[i + 6] = (byte) 5000;
                jpeg[i + 7] = (byte) (6000 >> 8);
                jpeg[i + 8] = (byte) 6000;
                break;
            }
        }
        assertThatThrownBy(() -> JpegInspector.inspect(jpeg)).hasMessageContaining("megapixels");
    }

    @Test
    void checksImageByteLimit() {
        byte[] huge = new byte[JpegInspector.MAX_IMAGE_BYTES + 1];
        huge[0] = (byte) 0xFF;
        huge[1] = (byte) 0xD8;
        assertThatThrownBy(() -> JpegInspector.inspect(huge)).hasMessageContaining("10 MiB");
    }

    @Test
    void rejectsDeclaredDimensionsMismatch() {
        ObjectNode payload = Payloads.intake();
        media(payload).put("width", 65);
        assertThat(failure(payload)).contains("width/height");
    }

    static Object[][] invalidDimensions() {
        return new Object[][] {
            {"width", IntNode.valueOf(0)},
            {"height", IntNode.valueOf(-1)},
            {"width", BooleanNode.TRUE},
            {"height", DoubleNode.valueOf(1.5)},
        };
    }

    @ParameterizedTest
    @MethodSource("invalidDimensions")
    void rejectsInvalidFhirDimensions(String field, com.fasterxml.jackson.databind.JsonNode value) {
        ObjectNode payload = Payloads.intake();
        media(payload).set(field, value);
        failure(payload);
    }

    @Test
    void requiresBundleIdentifier() {
        ObjectNode payload = Payloads.intake();
        Payloads.bundle(payload).remove("identifier");
        failure(payload);
    }

    @Test
    void requiresLocalCodingVersion() {
        ObjectNode payload = Payloads.intake();
        ((ObjectNode) media(payload).at("/bodySite/coding/0")).remove("version");
        assertThat(failure(payload)).contains("Coding.version");
    }

    @Test
    void requiresVersionForPreservedExtraCodings() {
        ObjectNode payload = Payloads.intake();
        media(payload).putArray("reasonCode").addObject().putArray("coding").addObject()
                .put("system", "https://healplus.com.br/fhir/CodeSystem/motivo").put("code", "exemplo");
        assertThat(failure(payload)).contains("Coding.version");
    }

    @Test
    void requiresVersionedDeclaredProfile() {
        ObjectNode payload = Payloads.intake();
        media(payload).putObject("meta").putArray("profile")
                .add("https://healplus.com.br/fhir/StructureDefinition/HealPlusImagemClinica");
        assertThat(failure(payload)).contains("canonical");
    }

    @Test
    void everyPhotoRequiresItsHumanQualityAssessment() {
        ObjectNode payload = Payloads.intake();
        ObjectNode extra = Payloads.entryWithId(payload, media(payload).get("id").asText()).deepCopy();
        extra.put("fullUrl", "urn:uuid:50000000-0000-4000-8000-000000000002");
        ((ObjectNode) extra.get("resource")).put("id", "media-002");
        entries(payload).add(extra);
        assertThat(failure(payload)).contains("Cada Media");
    }

    @Test
    void rejectsUnresolvedCaptureDevice() {
        ObjectNode payload = Payloads.intake();
        media(payload).putObject("device").put("reference", "Device/missing");
        assertThat(failure(payload)).contains("Media.device");
    }

    @Test
    void acceptsNativeR4CaptureDeviceVersions() throws Exception {
        ObjectNode payload = Payloads.intake();
        String deviceUrl = "urn:uuid:80000000-0000-4000-8000-000000000001";
        entries(payload).add(Payloads.MAPPER.readTree("""
                {"fullUrl": "urn:uuid:80000000-0000-4000-8000-000000000001",
                 "resource": {"resourceType": "Device", "id": "capture-device", "status": "active",
                   "manufacturer": "Fabricante sintético", "modelNumber": "DEMO",
                   "deviceName": [{"name": "Câmera sintética", "type": "model-name"}],
                   "version": [{"type": {"text": "app"}, "value": "1.0.0"}]}}
                """));
        media(payload).putObject("device").put("reference", deviceUrl);
        assertThat(validate(payload)).isNotNull();
    }

    @Test
    void mandatoryCodeRequiresItsDeclaredCodeSystem() {
        ObjectNode payload = Payloads.intake();
        Payloads.resources(Payloads.bundle(payload)).stream()
                .filter(resource -> resource.get("resourceType").asText().equals("Observation"))
                .filter(resource -> resource.at("/code/coding/0/code").asText().equals("dimensoes-ferida"))
                .forEach(resource -> ((ObjectNode) resource.at("/code/coding/0"))
                        .put("system", "https://example.org/unrelated"));
        assertThat(failure(payload)).contains("dimensoes-ferida");
    }

    @Test
    void patientReferenceUsesFullUrlWithoutLocalId() {
        ObjectNode payload = Payloads.intake();
        Payloads.ofType(payload, "Patient").remove("id");
        assertThat(validate(payload)).isNotNull();
    }
}
