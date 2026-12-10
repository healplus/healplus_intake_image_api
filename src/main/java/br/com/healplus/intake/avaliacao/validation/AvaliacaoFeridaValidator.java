package br.com.healplus.intake.avaliacao.validation;

import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.shared.fhir.FhirRequestException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.hl7.fhir.r4.model.Attachment;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Bundle.BundleEntryComponent;
import org.hl7.fhir.r4.model.Bundle.BundleType;
import org.hl7.fhir.r4.model.CanonicalType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Device;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Media;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Parameters;
import org.hl7.fhir.r4.model.Parameters.ParametersParameterComponent;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.springframework.stereotype.Component;

/**
 * Regras do perfil HealPlus de avaliação de feridas sobre o {@code Parameters}
 * já convertido pelo HAPI FHIR. Equivalente aos schemas Pydantic de
 * {@code schemas/avaliacao_ferida.py} e {@code schemas/fhir.py}.
 *
 * <p>Falhas geram HTTP 422 com {@code OperationOutcome}; a expressão aponta o
 * elemento, como a {@code loc} do Pydantic.
 */
@Component
public class AvaliacaoFeridaValidator {

    public static final Set<String> REQUIRED_OBSERVATION_CODES = Set.of(
            "dimensoes-ferida", "tecido-ferida", "sinais-infeccao-ferida", "exsudato-ferida",
            "bordas-ferida", "pele-perilesional", "qualidade-captura-imagem");
    public static final String QUALITY_CAPTURE_CODE = "qualidade-captura-imagem";
    public static final String WOUND_ASSESSMENT_SYSTEM = FhirConstants.CODE_SYSTEM_BASE + "avaliacao-ferida";

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^urn:uuid:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern ID_PATTERN = Pattern.compile("^[A-Za-z0-9\\-.]{1,64}$");
    private static final Set<String> ENTRY_TYPES = Set.of(
            "Patient", "Practitioner", "Device", "Encounter", "Condition", "Media", "Observation", "Provenance");

    private final FhirJson fhirJson;

    public AvaliacaoFeridaValidator(FhirJson fhirJson) {
        this.fhirJson = fhirJson;
    }

    /** Valida a requisição {@code $avaliar-feridas} e retorna o Bundle de entrada. */
    public Bundle validate(Parameters parameters) {
        if (parameters.getParameter().size() != 1) {
            throw FhirRequestException.invalid("$avaliar-feridas requer exatamente um parâmetro 'bundle'", "Parameters");
        }
        ParametersParameterComponent parameter = parameters.getParameterFirstRep();
        if (!"bundle".equals(parameter.getName())) {
            throw FhirRequestException.invalid("O parâmetro de $avaliar-feridas deve se chamar 'bundle'",
                    "Parameters.parameter[0].name");
        }
        if (!(parameter.getResource() instanceof Bundle bundle)) {
            throw FhirRequestException.invalid("O parâmetro 'bundle' deve conter um recurso Bundle",
                    "Parameters.parameter[0].resource");
        }
        validateBundle(bundle, "Parameters.parameter[0].resource");
        return bundle;
    }

    private void validateBundle(Bundle bundle, String path) {
        validateTerminologyVersions(bundle, path);
        validateId(bundle, path);
        strictIdentifier(bundle.hasIdentifier() ? bundle.getIdentifier() : null, path + ".identifier");
        if (bundle.getType() != BundleType.COLLECTION) {
            throw FhirRequestException.invalid("Bundle.type deve ser collection", path + ".type");
        }
        if (bundle.getEntry().isEmpty()) {
            throw FhirRequestException.invalid("Bundle.entry requer ao menos uma entrada", path + ".entry");
        }

        Map<String, Resource> byFullUrl = new HashMap<>();
        Map<String, Resource> byTypeId = new HashMap<>();
        List<Patient> patients = new ArrayList<>();
        List<Practitioner> practitioners = new ArrayList<>();
        List<Encounter> encounters = new ArrayList<>();
        List<Condition> conditions = new ArrayList<>();
        List<Media> media = new ArrayList<>();
        List<Observation> observations = new ArrayList<>();
        List<Provenance> provenances = new ArrayList<>();

        for (int index = 0; index < bundle.getEntry().size(); index++) {
            BundleEntryComponent entry = bundle.getEntry().get(index);
            String entryPath = path + ".entry[" + index + "]";
            String fullUrl = entry.getFullUrl();
            if (fullUrl == null || !UUID_PATTERN.matcher(fullUrl).matches()) {
                throw FhirRequestException.invalid("Bundle.entry.fullUrl deve ser urn:uuid com UUID válido",
                        entryPath + ".fullUrl");
            }
            if (entry.hasRequest() || entry.hasResponse()) {
                throw FhirRequestException.invalid(
                        "Bundle.entry.request/response não são permitidos para Bundle.collection", entryPath);
            }
            Resource resource = entry.getResource();
            if (resource == null || !ENTRY_TYPES.contains(resource.fhirType())) {
                throw FhirRequestException.invalid("Bundle.entry.resource tem tipo não suportado pelo perfil",
                        entryPath + ".resource");
            }
            String resourcePath = entryPath + ".resource";
            validateId(resource, resourcePath);
            switch (resource) {
                case Patient patient -> {
                    validatePatient(patient, resourcePath);
                    patients.add(patient);
                }
                case Practitioner practitioner -> {
                    for (int item = 0; item < practitioner.getIdentifier().size(); item++) {
                        strictIdentifier(practitioner.getIdentifier().get(item),
                                resourcePath + ".identifier[" + item + "]");
                    }
                    practitioners.add(practitioner);
                }
                case Device device -> validateDevice(device, resourcePath);
                case Encounter encounter -> {
                    validateEncounter(encounter, resourcePath);
                    encounters.add(encounter);
                }
                case Condition condition -> {
                    validateCondition(condition, resourcePath);
                    conditions.add(condition);
                }
                case Media item -> {
                    validateMedia(item, resourcePath);
                    media.add(item);
                }
                case Observation observation -> {
                    validateObservation(observation, resourcePath);
                    observations.add(observation);
                }
                case Provenance provenance -> {
                    validateProvenance(provenance, resourcePath);
                    provenances.add(provenance);
                }
                default -> throw FhirRequestException.invalid("Tipo de recurso não suportado", resourcePath);
            }

            if (byFullUrl.containsKey(fullUrl)) {
                throw FhirRequestException.invalid("Os valores de Bundle.entry.fullUrl devem ser únicos", path);
            }
            byFullUrl.put(fullUrl, resource);
            String resourceId = resource.getIdElement().getIdPart();
            if (resourceId != null) {
                String key = resource.fhirType() + "/" + resourceId;
                if (byTypeId.containsKey(key)) {
                    throw FhirRequestException.invalid("Identidade de recurso duplicada no Bundle: " + key, path);
                }
                byTypeId.put(key, resource);
            }
        }

        new CrossReferences(byFullUrl, byTypeId, path).validate(
                patients, practitioners, encounters, conditions, media, observations, provenances);
    }

    /** Codificações HealPlus precisam de versão; perfis HealPlus, de canonical|versão. */
    private void validateTerminologyVersions(Bundle bundle, String path) {
        for (Coding coding : fhirJson.allOfType(bundle, Coding.class)) {
            if (coding.hasSystem() && coding.getSystem().startsWith(FhirConstants.CODE_SYSTEM_BASE)
                    && (!coding.hasVersion() || coding.getVersion().isBlank())) {
                throw FhirRequestException.invalid("Coding.version é obrigatório para CodeSystem HealPlus", path);
            }
        }
        List<Resource> resources = new ArrayList<>();
        resources.add(bundle);
        bundle.getEntry().stream().map(BundleEntryComponent::getResource).filter(r -> r != null)
                .forEach(resources::add);
        for (Resource resource : resources) {
            for (CanonicalType profile : resource.getMeta().getProfile()) {
                String value = profile.getValue();
                if (value != null && value.startsWith(FhirConstants.PROFILE_BASE)) {
                    int separator = value.indexOf('|');
                    String version = separator < 0 ? "" : value.substring(separator + 1);
                    if (separator < 0 || version.isBlank() || version.contains("|")) {
                        throw FhirRequestException.invalid("meta.profile HealPlus requer canonical|versão", path);
                    }
                }
            }
        }
    }

    private static void validateId(Resource resource, String path) {
        String id = resource.getIdElement().getIdPart();
        if (id != null && !ID_PATTERN.matcher(id).matches()) {
            throw FhirRequestException.invalid("Resource.id inválido", path + ".id");
        }
    }

    private static void strictIdentifier(Identifier identifier, String path) {
        if (identifier == null) {
            throw FhirRequestException.invalid("Identifier é obrigatório", path);
        }
        String system = identifier.getSystem();
        String value = identifier.getValue();
        if (system == null || value == null || system.length() > 255 || value.length() > 255
                || system.isBlank() || value.isBlank()) {
            throw FhirRequestException.invalid("Identifier.system e value não podem ser vazios", path);
        }
    }

    private static void validatePatient(Patient patient, String path) {
        if (patient.getIdentifier().isEmpty()) {
            throw FhirRequestException.invalid("Patient.identifier é obrigatório", path + ".identifier");
        }
        for (int index = 0; index < patient.getIdentifier().size(); index++) {
            strictIdentifier(patient.getIdentifier().get(index), path + ".identifier[" + index + "]");
        }
    }

    private static void validateDevice(Device device, String path) {
        require(device.hasStatus(), "Device.status é obrigatório", path + ".status");
        require(device.hasManufacturer(), "Device.manufacturer é obrigatório", path + ".manufacturer");
        require(device.hasDeviceName(), "Device.deviceName é obrigatório", path + ".deviceName");
        for (int index = 0; index < device.getDeviceName().size(); index++) {
            var name = device.getDeviceName().get(index);
            require(name.hasName() && name.hasType(), "Device.deviceName requer name e type",
                    path + ".deviceName[" + index + "]");
        }
        require(device.hasVersion(), "Device.version é obrigatório", path + ".version");
        for (int index = 0; index < device.getVersion().size(); index++) {
            var version = device.getVersion().get(index);
            require(version.hasValue() && !version.getValue().isEmpty(), "Device.version.value é obrigatório",
                    path + ".version[" + index + "].value");
        }
    }

    private static void validateEncounter(Encounter encounter, String path) {
        require(encounter.hasStatus(), "Encounter.status é obrigatório", path + ".status");
        require(encounter.hasClass_() && encounter.getClass_().hasSystem() && encounter.getClass_().hasCode(),
                "Encounter.class requer system e code", path + ".class");
        requireLiteral(encounter.hasSubject() ? encounter.getSubject() : null, "Encounter.subject", path + ".subject");
        require(encounter.hasPeriod() && encounter.getPeriod().hasStart(), "Encounter.period.start é obrigatório",
                path + ".period.start");
        require(encounter.hasParticipant(), "Encounter.participant é obrigatório", path + ".participant");
        for (int index = 0; index < encounter.getParticipant().size(); index++) {
            var participant = encounter.getParticipant().get(index);
            reference(participant.hasIndividual() ? participant.getIndividual() : null,
                    path + ".participant[" + index + "].individual");
        }
    }

    private static void validateCondition(Condition condition, String path) {
        require(condition.hasClinicalStatus(), "Condition.clinicalStatus é obrigatório", path + ".clinicalStatus");
        require(condition.hasVerificationStatus(), "Condition.verificationStatus é obrigatório",
                path + ".verificationStatus");
        require(condition.hasCategory(), "Condition.category é obrigatório", path + ".category");
        require(condition.hasCode(), "Condition.code é obrigatório", path + ".code");
        requireLiteral(condition.hasSubject() ? condition.getSubject() : null, "Condition.subject", path + ".subject");
        requireLiteral(condition.hasEncounter() ? condition.getEncounter() : null, "Condition.encounter",
                path + ".encounter");
        require(condition.hasRecordedDate(), "Condition.recordedDate é obrigatório", path + ".recordedDate");
        requireLiteral(condition.hasRecorder() ? condition.getRecorder() : null, "Condition.recorder",
                path + ".recorder");
        require(condition.hasBodySite(), "Condition.bodySite é obrigatório", path + ".bodySite");
    }

    private static void validateMedia(Media media, String path) {
        require(media.getStatus() == Media.MediaStatus.COMPLETED, "Media.status deve ser completed", path + ".status");
        require(media.hasType(), "Media.type é obrigatório", path + ".type");
        requireLiteral(media.hasSubject() ? media.getSubject() : null, "Media.subject", path + ".subject");
        requireLiteral(media.hasEncounter() ? media.getEncounter() : null, "Media.encounter", path + ".encounter");
        require(media.hasCreatedDateTimeType(), "Media.createdDateTime é obrigatório", path + ".createdDateTime");
        requireLiteral(media.hasOperator() ? media.getOperator() : null, "Media.operator", path + ".operator");
        require(media.hasBodySite(), "Media.bodySite é obrigatório", path + ".bodySite");
        require(media.hasWidth() && media.getWidth() >= 1 && media.getWidth() <= JpegInspector.MAX_IMAGE_DIMENSION,
                "Media.width deve estar entre 1 e 8192", path + ".width");
        require(media.hasHeight() && media.getHeight() >= 1 && media.getHeight() <= JpegInspector.MAX_IMAGE_DIMENSION,
                "Media.height deve estar entre 1 e 8192", path + ".height");
        if (media.hasDevice()) {
            reference(media.getDevice(), path + ".device");
        }
        require(media.hasContent(), "Media.content é obrigatório", path + ".content");
        int[] dimensions = validateAttachment(media.getContent(), path + ".content");
        if (media.getWidth() != dimensions[0] || media.getHeight() != dimensions[1]) {
            throw FhirRequestException.invalid("Media.width/height divergem das dimensões do JPEG recebido", path);
        }
        boolean image = media.getType().getCoding().stream().anyMatch(coding ->
                FhirConstants.FHIR_MEDIA_TYPE_SYSTEM.equals(coding.getSystem()) && "image".equals(coding.getCode()));
        require(image, "Media.type.coding deve incluir a codificação media-type#image", path);
    }

    /** Confere Attachment.data, size e hash (SHA-1 em Base64) contra os bytes recebidos. */
    private static int[] validateAttachment(Attachment content, String path) {
        require("image/jpeg".equals(content.getContentType()), "Media.content.contentType deve ser image/jpeg",
                path + ".contentType");
        String encoded = content.getDataElement().getValueAsString();
        require(encoded != null && !encoded.isEmpty() && encoded.length() <= JpegInspector.MAX_BASE64_LENGTH,
                "Media.content.data é obrigatório e limitado a 10 MiB", path + ".data");
        require(!content.hasUrl(), "Media.content.url não é permitido neste perfil de entrada", path + ".url");
        require(content.hasSize(), "Media.content.size é obrigatório", path + ".size");
        require(content.hasHash(), "Media.content.hash é obrigatório", path + ".hash");
        byte[] data = strictBase64(encoded, "content.data deve conter dados Base64 válidos", path + ".data");
        int[] dimensions;
        try {
            dimensions = JpegInspector.inspect(data);
        } catch (IllegalArgumentException error) {
            throw FhirRequestException.invalid(error.getMessage(), path + ".data");
        }
        int size = content.getSize();
        require(size >= 1 && size <= JpegInspector.MAX_IMAGE_BYTES, "Media.content.size deve estar entre 1 e 10 MiB",
                path + ".size");
        require(data.length == size, "Media.content.size diverge do tamanho do JPEG recebido", path + ".size");
        byte[] digest = strictBase64(content.getHashElement().getValueAsString(),
                "content.hash deve conter dados Base64 válidos", path + ".hash");
        require(digest.length == 20, "Media.content.hash deve conter o SHA-1 de 20 bytes em Base64", path + ".hash");
        require(Arrays.equals(digest, sha1(data)), "Media.content.hash diverge do SHA-1 do JPEG recebido",
                path + ".hash");
        return dimensions;
    }

    private static void validateObservation(Observation observation, String path) {
        Observation.ObservationStatus status = observation.getStatus();
        require(status == Observation.ObservationStatus.FINAL || status == Observation.ObservationStatus.PRELIMINARY,
                "Observation.status deve ser final ou preliminary", path + ".status");
        require(observation.hasCategory(), "Observation.category é obrigatório", path + ".category");
        require(observation.hasCode(), "Observation.code é obrigatório", path + ".code");
        requireLiteral(observation.hasSubject() ? observation.getSubject() : null, "Observation.subject",
                path + ".subject");
        requireLiteral(observation.hasEncounter() ? observation.getEncounter() : null, "Observation.encounter",
                path + ".encounter");
        require(observation.hasFocus(), "Observation.focus é obrigatório", path + ".focus");
        for (int index = 0; index < observation.getFocus().size(); index++) {
            requireLiteral(observation.getFocus().get(index), "Observation.focus", path + ".focus[" + index + "]");
        }
        require(observation.hasEffectiveDateTimeType(), "Observation.effectiveDateTime é obrigatório",
                path + ".effectiveDateTime");
        require(observation.hasIssued(), "Observation.issued é obrigatório", path + ".issued");
        require(observation.hasPerformer(), "Observation.performer é obrigatório", path + ".performer");
        for (int index = 0; index < observation.getPerformer().size(); index++) {
            requireLiteral(observation.getPerformer().get(index), "Observation.performer",
                    path + ".performer[" + index + "]");
        }
        require(observation.hasBodySite(), "Observation.bodySite é obrigatório", path + ".bodySite");
        if (observation.hasDevice()) {
            reference(observation.getDevice(), path + ".device");
        }
        for (int index = 0; index < observation.getDerivedFrom().size(); index++) {
            reference(observation.getDerivedFrom().get(index), path + ".derivedFrom[" + index + "]");
        }
        boolean exam = observation.getCategory().stream().flatMap(category -> category.getCoding().stream())
                .anyMatch(coding -> FhirConstants.FHIR_OBSERVATION_CATEGORY_SYSTEM.equals(coding.getSystem())
                        && "exam".equals(coding.getCode()));
        require(exam, "Observation.category deve incluir a codificação observation-category#exam", path);
    }

    private static void validateProvenance(Provenance provenance, String path) {
        require(provenance.hasTarget(), "Provenance.target é obrigatório", path + ".target");
        for (int index = 0; index < provenance.getTarget().size(); index++) {
            requireLiteral(provenance.getTarget().get(index), "Provenance.target", path + ".target[" + index + "]");
        }
        require(provenance.hasRecorded(), "Provenance.recorded é obrigatório", path + ".recorded");
        require(provenance.hasActivity(), "Provenance.activity é obrigatório", path + ".activity");
        require(provenance.hasAgent(), "Provenance.agent é obrigatório", path + ".agent");
        for (int index = 0; index < provenance.getAgent().size(); index++) {
            var agent = provenance.getAgent().get(index);
            String agentPath = path + ".agent[" + index + "]";
            require(agent.hasType(), "Provenance.agent.type é obrigatório", agentPath + ".type");
            requireLiteral(agent.hasWho() ? agent.getWho() : null, "Provenance.agent.who", agentPath + ".who");
        }
    }

    /** Código HealPlus da Observation, sem depender da ordem das codificações. */
    public static String observationCode(Observation observation) {
        return observation.getCode().getCoding().stream()
                .filter(coding -> WOUND_ASSESSMENT_SYSTEM.equals(coding.getSystem()) && coding.hasCode())
                .map(Coding::getCode)
                .findFirst()
                .orElse(null);
    }

    private static boolean isWoundCondition(Condition condition) {
        return condition.getCategory().stream().map(CodeableConcept::getCoding).flatMap(List::stream)
                .anyMatch(coding -> "ferida".equals(coding.getCode()));
    }

    /** Reference FHIR deve identificar o destino por reference ou identifier. */
    private static void reference(Reference reference, String path) {
        if (reference == null || (!reference.hasReference() && !reference.hasIdentifier())) {
            throw FhirRequestException.invalid("Reference requer reference ou identifier", path);
        }
    }

    private static void requireLiteral(Reference reference, String element, String path) {
        reference(reference, path);
        if (!reference.hasReference()) {
            throw FhirRequestException.invalid(element + ".reference é obrigatório", path);
        }
    }

    private static void require(boolean condition, String message, String path) {
        if (!condition) {
            throw FhirRequestException.invalid(message, path);
        }
    }

    private static byte[] strictBase64(String value, String message, String path) {
        try {
            if (value == null) {
                throw new IllegalArgumentException();
            }
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException error) {
            throw FhirRequestException.invalid(message, path);
        }
    }

    private static byte[] sha1(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-1").digest(data);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    /** Resolução de referências do Bundle por fullUrl (urn:uuid) ou Tipo/id. */
    private record CrossReferences(Map<String, Resource> byFullUrl, Map<String, Resource> byTypeId, String path) {

        Resource resolve(Reference reference) {
            if (reference == null || !reference.hasReference()) {
                return null;
            }
            String value = reference.getReference();
            return value.startsWith("urn:uuid:") ? byFullUrl.get(value) : byTypeId.get(value);
        }

        void fail(String message) {
            throw FhirRequestException.invalid(message, path);
        }

        void validate(List<Patient> patients, List<Practitioner> practitioners, List<Encounter> encounters,
                List<Condition> conditions, List<Media> media, List<Observation> observations,
                List<Provenance> provenances) {
            if (patients.size() != 1) {
                fail("O Bundle deve conter exatamente um recurso Patient");
            }
            if (practitioners.size() != 1) {
                fail("O Bundle deve conter exatamente um recurso Practitioner");
            }
            if (encounters.size() != 1) {
                fail("O Bundle deve conter exatamente um recurso Encounter");
            }
            if (conditions.isEmpty()) {
                fail("O Bundle deve conter ao menos um recurso Condition");
            }
            if (provenances.size() != 1) {
                fail("O Bundle deve conter exatamente um recurso Provenance");
            }
            if (media.isEmpty()) {
                fail("O Bundle deve conter ao menos um recurso Media");
            }
            Patient patient = patients.getFirst();
            Encounter encounter = encounters.getFirst();
            List<Condition> wounds = conditions.stream().filter(AvaliacaoFeridaValidator::isWoundCondition).toList();
            if (wounds.size() != 1) {
                fail("O Bundle deve conter exatamente uma Condition de ferida (código de categoria 'ferida')");
            }
            Condition condition = wounds.getFirst();
            Practitioner practitioner = practitioners.getFirst();

            Set<String> missing = new TreeSet<>(REQUIRED_OBSERVATION_CODES);
            for (Observation item : observations) {
                String code = observationCode(item);
                if (code != null) {
                    missing.remove(code);
                }
                if (resolve(item.getSubject()) != patient) {
                    fail("Observation.subject deve referenciar o paciente do Bundle");
                }
                if (resolve(item.getEncounter()) != encounter) {
                    fail("Observation.encounter deve referenciar o atendimento do Bundle");
                }
                if (resolve(item.getFocusFirstRep()) != condition) {
                    fail("Observation.focus deve referenciar a Condition de ferida");
                }
                for (Reference source : item.getDerivedFrom()) {
                    if (!(resolve(source) instanceof Media)) {
                        fail("Observation.derivedFrom deve referenciar um recurso Media");
                    }
                }
                if (QUALITY_CAPTURE_CODE.equals(code) && item.getDerivedFrom().size() != 1) {
                    fail("Observation qualidade-captura-imagem requer exatamente um Media em derivedFrom");
                }
            }
            if (!missing.isEmpty()) {
                fail("Faltam códigos obrigatórios de Observation no Bundle: " + String.join(", ", missing));
            }

            Map<Media, Integer> qualityByMedia = new IdentityHashMap<>();
            for (Observation observation : observations) {
                if (QUALITY_CAPTURE_CODE.equals(observationCode(observation))) {
                    Set<Media> targets = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                    for (Reference source : observation.getDerivedFrom()) {
                        if (resolve(source) instanceof Media target) {
                            targets.add(target);
                        }
                    }
                    targets.forEach(target -> qualityByMedia.merge(target, 1, Integer::sum));
                }
            }
            for (Media item : media) {
                if (resolve(item.getSubject()) != patient) {
                    fail("Media.subject deve referenciar o paciente do Bundle");
                }
                if (resolve(item.getEncounter()) != encounter) {
                    fail("Media.encounter deve referenciar o atendimento do Bundle");
                }
                if (item.hasDevice() && !(resolve(item.getDevice()) instanceof Device)) {
                    fail("Media.device deve referenciar um Device do Bundle");
                }
                if (qualityByMedia.getOrDefault(item, 0) != 1) {
                    fail("Cada Media requer exatamente uma Observation de qualidade de captura");
                }
            }

            if (resolve(condition.getSubject()) != patient) {
                fail("Condition.subject deve referenciar o paciente do Bundle");
            }
            if (resolve(condition.getEncounter()) != encounter) {
                fail("Condition.encounter deve referenciar o atendimento do Bundle");
            }
            if (resolve(encounter.getSubject()) != patient) {
                fail("Encounter.subject deve referenciar o paciente do Bundle");
            }
            for (var participant : encounter.getParticipant()) {
                if (resolve(participant.getIndividual()) != practitioner) {
                    fail("Encounter.participant.individual deve referenciar Practitioner");
                }
            }
            for (Reference target : provenances.getFirst().getTarget()) {
                if (resolve(target) == null) {
                    fail("Provenance.target deve referenciar um recurso do Bundle");
                }
            }
        }
    }

    /** Instante de captura informado no Media. */
    public static DateTimeType createdDateTime(Media media) {
        return media.getCreatedDateTimeType();
    }
}
