package br.com.healplus.intake.shared.fhir;

/** URLs canônicas, sistemas de codificação e versões publicadas pelo HealPlus. */
public final class FhirConstants {

    public static final String FHIR_BASE_PATH = "/api/fhir/r4";
    public static final String FHIR_JSON = "application/fhir+json";
    public static final String JSON = "application/json";

    public static final String PROFILE_VERSION = "1.1.0";
    public static final String CONTRACT_VERSION = PROFILE_VERSION;
    public static final String SOFTWARE_VERSION = "0.2.0";

    public static final String CANONICAL_BASE = "https://healplus.com.br/fhir";
    public static final String PROFILE_BASE = CANONICAL_BASE + "/StructureDefinition/";
    public static final String CODE_SYSTEM_BASE = CANONICAL_BASE + "/CodeSystem/";

    public static final String HEALPLUS_MEDIA_PROFILE = PROFILE_BASE + "HealPlusImagemClinica";
    public static final String HEALPLUS_WOUND_ASSESSMENT_BUNDLE_PROFILE = PROFILE_BASE + "HealPlusAvaliacaoFerida";
    public static final String HEALPLUS_ANALYSIS_TASK_PROFILE = PROFILE_BASE + "HealPlusTarefaAnalise";

    public static final String FHIR_MEDIA_TYPE_SYSTEM = "http://terminology.hl7.org/CodeSystem/media-type";
    public static final String FHIR_OBSERVATION_CATEGORY_SYSTEM =
            "http://terminology.hl7.org/CodeSystem/observation-category";
    public static final String AUDIT_EVENT_TYPE_SYSTEM = "http://terminology.hl7.org/CodeSystem/audit-event-type";
    public static final String API_CLIENT_SYSTEM = "https://healplus.com.br/fhir/NamingSystem/api-client";
    public static final String SERVICE_SYSTEM = "https://healplus.com.br/fhir/NamingSystem/service";
    public static final String SERVICE_NAME = "healplus-intake-image-api";

    private FhirConstants() {
    }

    /** Versiona referências canônicas sem alterar a identidade da definição. */
    public static String versioned(String url) {
        int separator = url.indexOf('|');
        return (separator >= 0 ? url.substring(0, separator) : url) + "|" + PROFILE_VERSION;
    }
}
