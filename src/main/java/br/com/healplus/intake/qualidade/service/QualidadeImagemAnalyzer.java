package br.com.healplus.intake.qualidade.service;

import br.com.healplus.intake.avaliacao.validation.JpegInspector;
import br.com.healplus.intake.shared.fhir.FhirConstants;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.hl7.fhir.r4.model.Annotation;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.DecimalType;
import org.hl7.fhir.r4.model.Device;
import org.hl7.fhir.r4.model.DeviceDefinition;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.InstantType;
import org.hl7.fhir.r4.model.Media;
import org.hl7.fhir.r4.model.Meta;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Observation.ObservationComponentComponent;
import org.hl7.fhir.r4.model.Observation.ObservationReferenceRangeComponent;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.SimpleQuantity;
import org.hl7.fhir.r4.model.BooleanType;

/**
 * Análise técnica demonstrativa da fotografia. Equivalente às funções
 * {@code measure_image}, {@code analyze_image}, {@code algorithm_device} e
 * {@code _provenance} de {@code services/quality.py}.
 *
 * <p>Os limiares v0 são de engenharia, sem validação clínica. Não se detectam
 * cartão, ferida, tom de pele ou diagnóstico. Critérios não implementados são
 * explícitos ({@code dataAbsentReason=unsupported}).
 */
public final class QualidadeImagemAnalyzer {

    public static final String CONTRACT_VERSION = FhirConstants.CONTRACT_VERSION;
    public static final String ALGORITHM_VERSION = "0.1.0";
    public static final String PREPROCESSING_VERSION = "grayscale-thumbnail-512-v1";
    public static final String PROTOCOL =
            "https://healplus.com.br/fhir/protocolo/qualidade-tecnica-demonstrativa|0.1.0";
    public static final String ASSISTIVE_NOTE = "Resultado técnico assistivo sobre a fotografia. Não avalia a "
            + "ferida, não diagnostica, não infere dor e não define conduta. Limiares demonstrativos sem validação "
            + "clínica; referência física, cor, enquadramento e privacidade visual exigem revisão humana.";
    public static final List<String> UNSUPPORTED_CRITERIA = List.of(
            "referencia-escala-detectada", "referencia-cor-detectada", "desvio-cor-delta-e",
            "resolucao-espacial", "angulo-captura", "reflexo", "enquadramento", "ita-pele-perilesional");

    /** Limiar v0 de demonstração, fixo e igual para todas as imagens. */
    public record QualityThresholds(double minSharpness, int minDimension, double maxClippedFraction,
            int darkPixel, int brightPixel, double scoreAccept, double scoreCaution) {

        /** Mesma serialização de {@code json.dumps(asdict(THRESHOLDS), sort_keys=True)} do Python. */
        String canonicalJson() {
            return "{\"bright_pixel\": " + brightPixel + ", \"dark_pixel\": " + darkPixel
                    + ", \"max_clipped_fraction\": " + maxClippedFraction + ", \"min_dimension\": " + minDimension
                    + ", \"min_sharpness\": " + minSharpness + ", \"score_accept\": " + scoreAccept
                    + ", \"score_caution\": " + scoreCaution + "}";
        }
    }

    public static final QualityThresholds THRESHOLDS = new QualityThresholds(100.0, 512, 0.40, 10, 245, 0.75, 0.55);

    /** Arquivo persistido não pode ser decodificado para análise. */
    public static class InvalidImageException extends RuntimeException {
        public InvalidImageException(String message) {
            super(message);
        }

        public InvalidImageException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Métricas medidas na miniatura em cinza. */
    public record Measurement(double sharpness, double exposure, double darkFraction, double brightFraction,
            int minDimension) {
    }

    private QualidadeImagemAnalyzer() {
    }

    /**
     * Mede variância laplaciana e saturação em escala de cinza de até 512 px.
     * O thumbnail preserva proporção, nunca amplia e usa LANCZOS. O arquivo
     * original não é modificado. As métricas não medem foco da ferida nem calibração.
     */
    public static Measurement measure(byte[] imageBytes) {
        BufferedImage source;
        try {
            var header = JpegInspector.readHeader(imageBytes);
            if ((long) header.width() * header.height() > JpegInspector.MAX_IMAGE_PIXELS) {
                throw new InvalidImageException("Imagem excede limite de pixels");
            }
            source = JpegInspector.decode(imageBytes);
        } catch (IllegalArgumentException error) {
            throw new InvalidImageException("JPEG persistido inválido", error);
        }
        int width = source.getWidth();
        int height = source.getHeight();
        GrayscaleThumbnail.Gray gray = GrayscaleThumbnail.thumbnail(GrayscaleThumbnail.luminance(source), 512);
        int sampleWidth = gray.width();
        int sampleHeight = gray.height();
        int[] data = gray.pixels();
        if (sampleWidth < 3 || sampleHeight < 3) {
            throw new InvalidImageException("Imagem insuficiente para medir nitidez");
        }
        long lapSum = 0;
        long lapSquareSum = 0;
        long count = 0;
        for (int y = 1; y < sampleHeight - 1; y++) {
            for (int x = 1; x < sampleWidth - 1; x++) {
                int index = y * sampleWidth + x;
                long lap = data[index - 1] + data[index + 1] + data[index - sampleWidth] + data[index + sampleWidth]
                        - 4L * data[index];
                lapSum += lap;
                lapSquareSum += lap * lap;
                count++;
            }
        }
        long total = 0;
        int dark = 0;
        int bright = 0;
        for (int value : data) {
            total += value;
            if (value <= THRESHOLDS.darkPixel()) {
                dark++;
            }
            if (value >= THRESHOLDS.brightPixel()) {
                bright++;
            }
        }
        double mean = (double) lapSum / count;
        return new Measurement(
                Math.max(0.0, (double) lapSquareSum / count - mean * mean),
                (double) total / (data.length * 255.0),
                (double) dark / data.length,
                (double) bright / data.length,
                Math.min(width, height));
    }

    /** Produz a Observation técnica FHIR, sem inferência clínica nem cartão fictício. */
    public static Observation analyze(byte[] imageBytes, Media media, String deviceId, Instant issued,
            String metadataReference) {
        Measurement measured = measure(imageBytes);
        double sharpnessScore = Math.min(1.0, measured.sharpness() / THRESHOLDS.minSharpness());
        double resolutionScore = Math.min(1.0, (double) measured.minDimension() / THRESHOLDS.minDimension());
        double clipped = Math.max(measured.darkFraction(), measured.brightFraction());
        double exposureScore = Math.max(0.0, 1.0 - clipped);
        double score = 0.55 * sharpnessScore + 0.25 * exposureScore + 0.20 * resolutionScore;

        List<String[]> failures = new ArrayList<>();
        if (measured.sharpness() < THRESHOLDS.minSharpness()) {
            failures.add(new String[] {"desfocada", "estabilizar-e-focar",
                    "Apoie o aparelho, ajuste o foco e aguarde a imagem estabilizar."});
        }
        if (measured.minDimension() < THRESHOLDS.minDimension()) {
            failures.add(new String[] {"baixa-resolucao", "aumentar-resolucao",
                    "Capture novamente com resolução maior e sem reduzir a imagem."});
        }
        if (measured.darkFraction() > THRESHOLDS.maxClippedFraction()) {
            failures.add(new String[] {"subexposta", "ajustar-iluminacao",
                    "Aumente a iluminação difusa e evite sombras sobre a região fotografada."});
        }
        if (measured.brightFraction() > THRESHOLDS.maxClippedFraction()) {
            failures.add(new String[] {"superexposta", "ajustar-iluminacao",
                    "Reduza a luz direta e evite áreas brancas sem detalhe."});
        }
        // Critérios essenciais ainda não implementados impedem um aceite irrestrito.
        String verdict = !failures.isEmpty() || score < THRESHOLDS.scoreCaution() ? "rejeitada" : "aceita-com-ressalva";

        Observation observation = new Observation();
        List<ObservationComponentComponent> components = observation.getComponent();
        ObservationComponentComponent global = metric("escore-global", score, THRESHOLDS.scoreAccept(), null, "1", "");
        global.addReferenceRange().setLow(quantity(THRESHOLDS.scoreCaution(), "1"))
                .setText("Limiar técnico demonstrativo de ressalva");
        components.add(global);
        components.add(metric("nitidez", measured.sharpness(), THRESHOLDS.minSharpness(), null, "1",
                "Variância do laplaciano 4-vizinhos, cinza, thumbnail LANCZOS até 512 px; limiar demonstrativo"));
        components.add(metric("exposicao-media", measured.exposure(), 0.0, 1.0, "1",
                "Média de intensidade normalizada; faixa matemática, sem limiar clínico"));
        components.add(metric("pixels-subexpostos", measured.darkFraction(), null, THRESHOLDS.maxClippedFraction(),
                "1", "Fração de pixels cinza <= " + THRESHOLDS.darkPixel() + "; limiar demonstrativo"));
        components.add(metric("pixels-saturados", measured.brightFraction(), null, THRESHOLDS.maxClippedFraction(),
                "1", "Fração de pixels cinza >= " + THRESHOLDS.brightPixel() + "; limiar demonstrativo"));
        components.add(metric("resolucao-menor-dimensao", measured.minDimension(), (double) THRESHOLDS.minDimension(),
                null, "{pixel}", ""));
        ObservationComponentComponent integrity = new ObservationComponentComponent(
                concept("criterio-qualidade-imagem", "integridade-arquivo", null));
        integrity.setValue(new BooleanType(true));
        integrity.addReferenceRange().setText("JPEG decodificável obrigatório; SHA-1 validado no intake");
        components.add(integrity);
        for (String criterion : UNSUPPORTED_CRITERIA) {
            ObservationComponentComponent absent = new ObservationComponentComponent(
                    concept("criterio-qualidade-imagem", criterion, null));
            absent.setDataAbsentReason(new CodeableConcept(new Coding(
                    "http://terminology.hl7.org/CodeSystem/data-absent-reason", "unsupported", null)));
            components.add(absent);
        }
        failures.add(new String[] {"criterios-nao-avaliados", "revisar-criterios-nao-avaliados",
                "Solicite revisão humana da escala, cor, enquadramento e privacidade visual; estes critérios não "
                        + "foram calculados."});
        for (String[] failure : failures) {
            components.add(new ObservationComponentComponent(concept("criterio-qualidade-imagem", "motivo-rejeicao", null))
                    .setValue(concept("motivo-rejeicao-imagem", failure[0], null)));
            components.add(new ObservationComponentComponent(
                    concept("criterio-qualidade-imagem", "orientacao-recaptura", null))
                    .setValue(concept("orientacao-recaptura", failure[1], failure[2])));
        }

        Meta meta = new Meta().setVersionId("1").setLastUpdatedElement(new InstantType(Date.from(issued)));
        meta.addProfile(FhirConstants.PROFILE_BASE + "HealPlusResultadoQualidadeImagem|" + CONTRACT_VERSION);
        if (media.getMeta().hasSecurity()) {
            media.getMeta().getSecurity().forEach(coding -> meta.addSecurity(coding.copy()));
        }
        String mediaReference = "Media/" + media.getIdElement().getIdPart();
        observation.setId(UUID.randomUUID().toString());
        observation.setMeta(meta);
        observation.setStatus(Observation.ObservationStatus.PRELIMINARY);
        observation.addCategory(new CodeableConcept(new Coding(FhirConstants.FHIR_OBSERVATION_CATEGORY_SYSTEM,
                "imaging", null)));
        observation.setCode(concept("avaliacao-ferida", "resultado-qualidade-imagem", null));
        observation.addFocus(new Reference(mediaReference));
        observation.addDerivedFrom(new Reference(mediaReference));
        if (media.hasCreated()) {
            observation.setEffective(media.getCreated().copy());
        }
        observation.setIssuedElement(new InstantType(Date.from(issued)));
        observation.setMethod(concept("avaliacao-ferida", "analise-automatizada-qualidade-imagem", null));
        observation.setDevice(new Reference("Device/" + deviceId));
        observation.setValue(concept("veredito-qualidade-imagem", verdict, null));
        observation.addNote(new Annotation().setText(ASSISTIVE_NOTE));
        if (media.hasSubject()) {
            observation.setSubject(media.getSubject().copy());
        }
        if (media.hasEncounter()) {
            observation.setEncounter(media.getEncounter().copy());
        }
        if (metadataReference != null) {
            observation.addDerivedFrom(new Reference(metadataReference));
        }
        return observation;
    }

    /** Identifica código e configuração realmente executados, sem pesos fictícios. */
    public static Device algorithmDevice(String deviceId, Instant now) {
        String sourceHash = sha256Hex(classBytes());
        String configHash = sha256Hex(THRESHOLDS.canonicalJson().getBytes(StandardCharsets.UTF_8));
        Device device = new Device();
        device.setId(deviceId);
        device.setMeta(new Meta().setVersionId("1").setLastUpdatedElement(new InstantType(Date.from(now)))
                .addProfile(FhirConstants.PROFILE_BASE + "HealPlusModeloQualidadeImagem|" + CONTRACT_VERSION));
        DeviceDefinition definition = new DeviceDefinition();
        definition.setId("quality-algorithm");
        definition.setManufacturer(new org.hl7.fhir.r4.model.StringType("HealPlus"));
        definition.setModelNumber(ALGORITHM_VERSION);
        device.addContained(definition);
        device.setDefinition(new Reference("#quality-algorithm"));
        device.setStatus(Device.FHIRDeviceStatus.ACTIVE);
        device.setManufacturer("HealPlus");
        device.addDeviceName().setName("Qualidade técnica demonstrativa sem modelo treinado")
                .setType(Device.DeviceNameType.USERFRIENDLYNAME);
        device.addIdentifier(new Identifier()
                .setSystem("https://healplus.com.br/fhir/NamingSystem/algoritmo-sha256").setValue(sourceHash));
        version(device, "algoritmo", ALGORITHM_VERSION);
        version(device, "codigo-sha256", sourceHash);
        version(device, "pre-processamento", PREPROCESSING_VERSION);
        version(device, "limiares-sha256", configHash);
        version(device, "java-imageio", Runtime.version().toString());
        version(device, "api", FhirConstants.SOFTWARE_VERSION);
        return device;
    }

    /** Vincula resultado, fotografia original (SHA-256 RFC 6920), algoritmo e protocolo. */
    public static Provenance provenance(Observation observation, Media media, byte[] imageBytes, String deviceId,
            Instant now) {
        String sha256 = Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(imageBytes));
        Provenance provenance = new Provenance();
        provenance.setId(UUID.randomUUID().toString());
        provenance.setMeta(new Meta().setVersionId("1").setLastUpdatedElement(new InstantType(Date.from(now)))
                .addProfile(FhirConstants.PROFILE_BASE + "HealPlusProvenienciaAnaliseQualidade|" + CONTRACT_VERSION));
        provenance.addTarget(new Reference("Observation/" + observation.getIdElement().getIdPart()));
        provenance.setRecordedElement(new InstantType(Date.from(now)));
        provenance.getPolicy().add(new org.hl7.fhir.r4.model.UriType(PROTOCOL));
        provenance.setActivity(concept("atividade-proveniencia", "analise-qualidade-imagem", null));
        provenance.addAgent()
                .setType(new CodeableConcept(new Coding(
                        "http://terminology.hl7.org/CodeSystem/provenance-participant-type", "performer", null)))
                .setWho(new Reference("Device/" + deviceId));
        provenance.addEntity()
                .setRole(Provenance.ProvenanceEntityRole.SOURCE)
                .setWhat(new Reference("Media/" + media.getIdElement().getIdPart())
                        .setIdentifier(new Identifier().setSystem("urn:ietf:rfc:6920")
                                .setValue("ni:///sha-256;" + sha256)));
        return provenance;
    }

    /** Cria codificação HealPlus versionada. */
    public static CodeableConcept concept(String system, String code, String text) {
        CodeableConcept concept = new CodeableConcept(
                new Coding(FhirConstants.CODE_SYSTEM_BASE + system, code, null).setVersion(CONTRACT_VERSION));
        if (text != null) {
            concept.setText(text);
        }
        return concept;
    }

    private static ObservationComponentComponent metric(String code, double value, Double low, Double high,
            String unit, String text) {
        ObservationComponentComponent component = new ObservationComponentComponent(
                concept("criterio-qualidade-imagem", code, null));
        component.setValue(quantity(value, unit));
        ObservationReferenceRangeComponent range = component.addReferenceRange()
                .setText(text.isEmpty() ? "Limiar técnico demonstrativo v0, sem validação clínica" : text);
        if (low != null) {
            range.setLow(quantity(low, unit));
        }
        if (high != null) {
            range.setHigh(quantity(high, unit));
        }
        String interpretation = low != null && value < low ? "L" : high != null && value > high ? "H" : "N";
        component.addInterpretation(new CodeableConcept(new Coding(
                "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation", interpretation, null)));
        return component;
    }

    /** Quantidade UCUM com até seis casas decimais, como {@code round(value, 6)}. */
    private static SimpleQuantity quantity(double value, String unit) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_EVEN).stripTrailingZeros();
        if (rounded.scale() < 0) {
            rounded = rounded.setScale(0);
        }
        SimpleQuantity quantity = new SimpleQuantity();
        quantity.setValueElement(new DecimalType(rounded.toPlainString()));
        quantity.setSystem("http://unitsofmeasure.org");
        quantity.setCode(unit);
        return quantity;
    }

    private static void version(Device device, String type, String value) {
        device.addVersion().setType(new CodeableConcept().setText(type)).setValue(value);
    }

    private static byte[] classBytes() {
        try (InputStream input = QualidadeImagemAnalyzer.class.getResourceAsStream(
                QualidadeImagemAnalyzer.class.getSimpleName() + ".class")) {
            return input == null ? new byte[0] : input.readAllBytes();
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static String sha256Hex(byte[] data) {
        return HexFormat.of().formatHex(sha256(data));
    }

}
