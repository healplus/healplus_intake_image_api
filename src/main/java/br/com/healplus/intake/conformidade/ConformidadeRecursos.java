package br.com.healplus.intake.conformidade;

import static br.com.healplus.intake.shared.fhir.FhirConstants.CANONICAL_BASE;
import static br.com.healplus.intake.shared.fhir.FhirConstants.HEALPLUS_ANALYSIS_TASK_PROFILE;
import static br.com.healplus.intake.shared.fhir.FhirConstants.HEALPLUS_MEDIA_PROFILE;
import static br.com.healplus.intake.shared.fhir.FhirConstants.HEALPLUS_WOUND_ASSESSMENT_BUNDLE_PROFILE;
import static br.com.healplus.intake.shared.fhir.FhirConstants.PROFILE_BASE;
import static br.com.healplus.intake.shared.fhir.FhirConstants.PROFILE_VERSION;
import static br.com.healplus.intake.shared.fhir.FhirConstants.SOFTWARE_VERSION;
import static br.com.healplus.intake.shared.fhir.FhirConstants.versioned;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.hl7.fhir.r4.model.CanonicalType;
import org.hl7.fhir.r4.model.CapabilityStatement;
import org.hl7.fhir.r4.model.CodeSystem;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.ElementDefinition;
import org.hl7.fhir.r4.model.Enumerations.BindingStrength;
import org.hl7.fhir.r4.model.Enumerations.FHIRVersion;
import org.hl7.fhir.r4.model.Enumerations.PublicationStatus;
import org.hl7.fhir.r4.model.OperationDefinition;
import org.hl7.fhir.r4.model.StructureDefinition;
import org.hl7.fhir.r4.model.ValueSet;

/**
 * Recursos de conformidade FHIR publicados pelo servidor. Equivalente às
 * constantes de {@code api/routes/conformance.py}, construídas com o modelo HAPI.
 */
public final class ConformidadeRecursos {

    private static final String DATE = "2026-11-16";

    static final String PATIENT_PROFILE = PROFILE_BASE + "HealPlusPaciente";
    static final String PRACTITIONER_PROFILE = PROFILE_BASE + "HealPlusProfissional";
    static final String DEVICE_PROFILE = PROFILE_BASE + "HealPlusDispositivoAnalise";
    static final String ENCOUNTER_PROFILE = PROFILE_BASE + "HealPlusAtendimentoAvaliacaoFerida";
    static final String CONDITION_PROFILE = PROFILE_BASE + "HealPlusFerida";
    static final String PROVENANCE_PROFILE = PROFILE_BASE + "HealPlusProvenienciaAvaliacao";
    static final String QUALITY_PROFILE = PROFILE_BASE + "HealPlusResultadoQualidadeImagem";
    static final String QUALITY_DEVICE_PROFILE = PROFILE_BASE + "HealPlusModeloQualidadeImagem";
    static final String QUALITY_PROVENANCE_PROFILE = PROFILE_BASE + "HealPlusProvenienciaAnaliseQualidade";
    static final List<String> OBSERVATION_PROFILES = List.of("HealPlusDimensoesFerida", "HealPlusTecidoFerida",
            "HealPlusSinaisInfeccaoFerida", "HealPlusExsudatoFerida", "HealPlusDorFerida", "HealPlusBordasFerida",
            "HealPlusPelePerilesional", "HealPlusQualidadeCapturaImagem");

    /**
     * Vocabulários técnicos do algoritmo demonstrativo. Estes códigos não
     * descrevem tecido, diagnóstico, dor ou conduta clínica.
     */
    public static final Map<String, Map<String, String>> TERMINOLOGY = terminology();

    private ConformidadeRecursos() {
    }

    /** Elemento diferencial: id, path e atributos opcionais. */
    private record Element(String path, Integer min, String max, String fixedCode, String shortText,
            List<String> targetProfiles, String typeCode, String bindingValueSet) {

        static Element of(String path) {
            return new Element(path, null, null, null, null, null, null, null);
        }

        static Element min(String path) {
            return new Element(path, 1, null, null, null, null, null, null);
        }

        Element fixed(String code) {
            return new Element(path, min, max, code, shortText, targetProfiles, typeCode, bindingValueSet);
        }

        Element shortText(String text) {
            return new Element(path, min, max, fixedCode, text, targetProfiles, typeCode, bindingValueSet);
        }

        Element max(String value) {
            return new Element(path, min, value, fixedCode, shortText, targetProfiles, typeCode, bindingValueSet);
        }

        Element reference(String... profiles) {
            return new Element(path, min, max, fixedCode, shortText, List.of(profiles), "Reference", bindingValueSet);
        }

        Element type(String code) {
            return new Element(path, min, max, fixedCode, shortText, targetProfiles, code, bindingValueSet);
        }

        Element binding(String valueSet) {
            return new Element(path, min, max, fixedCode, shortText, targetProfiles, typeCode, valueSet);
        }

        ElementDefinition toDefinition() {
            ElementDefinition definition = new ElementDefinition();
            definition.setId(path);
            definition.setPath(path);
            if (min != null) {
                definition.setMin(min);
            }
            if (max != null) {
                definition.setMax(max);
            }
            if (fixedCode != null) {
                definition.setFixed(new CodeType(fixedCode));
            }
            if (shortText != null) {
                definition.setShort(shortText);
            }
            if (typeCode != null) {
                var type = definition.addType().setCode(typeCode);
                if (targetProfiles != null) {
                    targetProfiles.forEach(type::addTargetProfile);
                }
            }
            if (bindingValueSet != null) {
                definition.getBinding().setStrength(BindingStrength.REQUIRED).setValueSet(bindingValueSet);
            }
            return definition;
        }
    }

    private static StructureDefinition structure(String url, String name, String title, String description,
            String resourceType, List<Element> elements) {
        StructureDefinition definition = new StructureDefinition();
        definition.setId(name);
        definition.setUrl(url.split("\\|", 2)[0]);
        definition.setVersion(PROFILE_VERSION);
        definition.setName(name);
        definition.setTitle(title);
        definition.setStatus(PublicationStatus.ACTIVE);
        definition.setDateElement(new DateTimeType(DATE));
        definition.setPublisher("HealPlus");
        definition.setDescription(description);
        definition.setLanguage("pt-BR");
        definition.setFhirVersion(FHIRVersion._4_0_1);
        definition.setKind(StructureDefinition.StructureDefinitionKind.RESOURCE);
        definition.setAbstract(false);
        definition.setType(resourceType);
        definition.setBaseDefinition("http://hl7.org/fhir/StructureDefinition/" + resourceType);
        definition.setDerivation(StructureDefinition.TypeDerivationRule.CONSTRAINT);
        definition.getDifferential().addElement(Element.of(resourceType).toDefinition());
        elements.forEach(element -> definition.getDifferential().addElement(element.toDefinition()));
        return definition;
    }

    /** Perfis por id, criados a cada chamada para que o chamador possa serializar livremente. */
    public static Map<String, StructureDefinition> profiles() {
        Map<String, StructureDefinition> profiles = new LinkedHashMap<>();
        add(profiles, structure(PATIENT_PROFILE, "HealPlusPaciente", "Paciente HealPlus",
                "Perfil HealPlus para identificação mínima do paciente.", "Patient", List.of(
                        Element.min("Patient.identifier"), Element.min("Patient.identifier.system"),
                        Element.min("Patient.identifier.value"))));
        add(profiles, structure(PRACTITIONER_PROFILE, "HealPlusProfissional", "Profissional HealPlus",
                "Perfil HealPlus para profissional da avaliação.", "Practitioner",
                List.of(Element.of("Practitioner.identifier"))));
        add(profiles, structure(DEVICE_PROFILE, "HealPlusDispositivoAnalise", "Dispositivo de Análise HealPlus",
                "Perfil HealPlus para dispositivo/modelo de análise assistiva.", "Device",
                List.of(Element.min("Device.status"), Element.min("Device.manufacturer"))));
        add(profiles, structure(ENCOUNTER_PROFILE, "HealPlusAtendimentoAvaliacaoFerida",
                "Atendimento de Avaliação de Ferida", "Perfil HealPlus para Encounter da avaliação.", "Encounter",
                List.of(Element.min("Encounter.subject"), Element.min("Encounter.period.start"))));
        add(profiles, structure(CONDITION_PROFILE, "HealPlusFerida", "Ferida HealPlus",
                "Perfil HealPlus para Condition da ferida avaliada.", "Condition", List.of(
                        Element.min("Condition.subject"), Element.min("Condition.encounter"),
                        Element.min("Condition.bodySite"))));
        add(profiles, structure(HEALPLUS_MEDIA_PROFILE, "HealPlusImagemClinica", "Imagem Clínica HealPlus",
                "Perfil HealPlus para fotografia clínica JPEG associada a uma avaliação de ferida.", "Media", List.of(
                        Element.min("Media.status"), Element.min("Media.type"), Element.min("Media.subject"),
                        Element.min("Media.subject.reference"), Element.min("Media.content"),
                        Element.min("Media.content.contentType").fixed("image/jpeg"),
                        Element.min("Media.content.data"), Element.min("Media.content.size"),
                        Element.min("Media.content.hash")
                                .shortText("SHA-1 dos bytes JPEG em Base64, conferido pelo servidor"),
                        Element.min("Media.width"), Element.min("Media.height"))));
        add(profiles, structure(HEALPLUS_WOUND_ASSESSMENT_BUNDLE_PROFILE, "HealPlusAvaliacaoFerida",
                "Bundle de Avaliação de Ferida HealPlus",
                "Perfil HealPlus para Bundle FHIR collection de avaliação clínica de feridas.", "Bundle", List.of(
                        Element.min("Bundle.type").fixed("collection"), Element.min("Bundle.entry"),
                        Element.min("Bundle.entry.resource"), Element.min("Bundle.identifier"),
                        Element.min("Bundle.identifier.system"), Element.min("Bundle.identifier.value"))));
        add(profiles, structure(HEALPLUS_ANALYSIS_TASK_PROFILE, "HealPlusTarefaAnalise", "Tarefa de Análise HealPlus",
                "Perfil HealPlus para Task de acompanhamento assíncrono da análise de imagens clínicas.", "Task",
                List.of(Element.min("Task.status"), Element.min("Task.intent").fixed("order"),
                        Element.min("Task.focus"), Element.min("Task.code"), Element.min("Task.input"),
                        Element.of("Task.input.value[x]").reference(versioned(HEALPLUS_MEDIA_PROFILE)),
                        Element.of("Task.output.value[x]").reference(QUALITY_PROFILE + "|" + PROFILE_VERSION),
                        Element.of("Task.businessStatus"), Element.of("Task.executionPeriod"),
                        Element.min("Task.restriction.period"))));
        add(profiles, structure(PROVENANCE_PROFILE, "HealPlusProvenienciaAvaliacao", "Proveniência da Avaliação",
                "Perfil HealPlus para Provenance da submissão clínica.", "Provenance",
                List.of(Element.min("Provenance.target"), Element.min("Provenance.agent"))));
        for (String name : OBSERVATION_PROFILES) {
            add(profiles, structure(PROFILE_BASE + name, name, name.replace("HealPlus", "").strip(),
                    "Perfil HealPlus para observação clínica " + name + ".", "Observation", List.of(
                            Element.min("Observation.status"), Element.min("Observation.code"),
                            Element.min("Observation.subject"), Element.min("Observation.focus"))));
        }
        add(profiles, structure(QUALITY_PROFILE, "HealPlusResultadoQualidadeImagem",
                "Resultado técnico de qualidade de imagem",
                "Resultado experimental assistivo da fotografia. Critérios não implementados usam "
                        + "dataAbsentReason; não avalia ferida, dor, diagnóstico ou conduta.", "Observation", List.of(
                        Element.of("Observation.status").fixed("preliminary"),
                        Element.min("Observation.category"), Element.min("Observation.subject"),
                        Element.min("Observation.encounter"),
                        Element.min("Observation.focus").max("1").reference(versioned(HEALPLUS_MEDIA_PROFILE)),
                        Element.min("Observation.derivedFrom"),
                        Element.min("Observation.device").reference(versioned(QUALITY_DEVICE_PROFILE)),
                        Element.min("Observation.method"),
                        Element.min("Observation.value[x]").type("CodeableConcept")
                                .binding(CANONICAL_BASE + "/ValueSet/veredito-qualidade-imagem|" + PROFILE_VERSION),
                        Element.min("Observation.component"),
                        Element.of("Observation.component.code")
                                .binding(CANONICAL_BASE + "/ValueSet/criterio-qualidade-imagem|" + PROFILE_VERSION),
                        Element.min("Observation.note"))));
        add(profiles, structure(QUALITY_DEVICE_PROFILE, "HealPlusModeloQualidadeImagem",
                "Algoritmo de qualidade de imagem",
                "Algoritmo experimental registrado pelo servidor, com versões e hash real do artefato.", "Device",
                List.of(Element.min("Device.identifier"), Element.min("Device.version"),
                        Element.min("Device.version.type"), Element.min("Device.version.value"))));
        add(profiles, structure(QUALITY_PROVENANCE_PROFILE, "HealPlusProvenienciaAnaliseQualidade",
                "Proveniência da análise de qualidade",
                "Vincula resultado, fotografia original, algoritmo e protocolo versionado.", "Provenance", List.of(
                        Element.min("Provenance.target"), Element.min("Provenance.agent"),
                        Element.min("Provenance.entity"), Element.min("Provenance.policy"))));
        return profiles;
    }

    private static void add(Map<String, StructureDefinition> profiles, StructureDefinition definition) {
        profiles.put(definition.getIdElement().getIdPart(), definition);
    }

    public static CodeSystem codeSystem(String name) {
        Map<String, String> codes = TERMINOLOGY.get(name);
        if (codes == null) {
            return null;
        }
        CodeSystem system = new CodeSystem();
        system.setId(name);
        system.setUrl(CANONICAL_BASE + "/CodeSystem/" + name);
        system.setVersion(PROFILE_VERSION);
        system.setName(codeSystemName(name));
        system.setStatus(PublicationStatus.DRAFT);
        system.setExperimental(true);
        system.setDateElement(new DateTimeType(DATE));
        system.setPublisher("HealPlus");
        system.setCaseSensitive(true);
        // O sistema de avaliação clínica contém outros códigos fora deste catálogo.
        system.setContent(name.equals("avaliacao-ferida")
                ? CodeSystem.CodeSystemContentMode.FRAGMENT : CodeSystem.CodeSystemContentMode.COMPLETE);
        system.setCount(codes.size());
        codes.forEach((code, definition) -> system.addConcept().setCode(code).setDisplay(code)
                .setDefinition(definition));
        return system;
    }

    public static ValueSet valueSet(String name) {
        Map<String, String> codes = TERMINOLOGY.get(name);
        if (codes == null) {
            return null;
        }
        ValueSet valueSet = new ValueSet();
        valueSet.setId(name);
        valueSet.setUrl(CANONICAL_BASE + "/ValueSet/" + name);
        valueSet.setVersion(PROFILE_VERSION);
        valueSet.setName(codeSystemName(name));
        valueSet.setStatus(PublicationStatus.DRAFT);
        valueSet.setExperimental(true);
        var include = valueSet.getCompose().addInclude()
                .setSystem(CANONICAL_BASE + "/CodeSystem/" + name)
                .setVersion(PROFILE_VERSION);
        codes.keySet().forEach(code -> include.addConcept().setCode(code));
        return valueSet;
    }

    /** {@code "HealPlus" + "".join(p.title() for p in name.split("-"))}. */
    static String codeSystemName(String name) {
        return "HealPlus" + Arrays.stream(name.split("-"))
                .map(part -> part.isEmpty() ? part : Character.toUpperCase(part.charAt(0)) + part.substring(1).toLowerCase())
                .collect(Collectors.joining());
    }

    public static OperationDefinition operationDefinition() {
        OperationDefinition operation = new OperationDefinition();
        operation.setId("avaliar-feridas");
        operation.setUrl("https://healplus.com.br/fhir/OperationDefinition/avaliar-feridas");
        operation.setVersion(PROFILE_VERSION);
        operation.setName("AvaliarFeridas");
        operation.setTitle("Submeter avaliação de feridas");
        operation.setStatus(PublicationStatus.ACTIVE);
        operation.setDateElement(new DateTimeType(DATE));
        operation.setPublisher("HealPlus");
        operation.setDescription("Submete um Bundle de avaliação clínica de feridas e inicia uma análise assíncrona.");
        operation.setKind(OperationDefinition.OperationKind.OPERATION);
        operation.setCode("avaliar-feridas");
        operation.setSystem(true);
        operation.setType(false);
        operation.setInstance(false);
        operation.setAffectsState(true);
        operation.addParameter().setName("bundle").setUse(OperationDefinition.OperationParameterUse.IN)
                .setMin(1).setMax("1").setType("Bundle")
                .addTargetProfile(versioned(HEALPLUS_WOUND_ASSESSMENT_BUNDLE_PROFILE));
        operation.addParameter().setName("return").setUse(OperationDefinition.OperationParameterUse.OUT)
                .setMin(1).setMax("1").setType("Task")
                .addTargetProfile(versioned(HEALPLUS_ANALYSIS_TASK_PROFILE));
        return operation;
    }

    public static CapabilityStatement capabilityStatement() {
        CapabilityStatement statement = new CapabilityStatement();
        statement.setId("healplus-avaliacao-ferida-intake");
        statement.setUrl("https://healplus.com.br/fhir/CapabilityStatement/healplus-avaliacao-ferida-intake");
        statement.setName("HealPlusAvaliacaoFeridaIntakeCapabilityStatement");
        statement.setTitle("Capacidades FHIR R4 do HealPlus");
        statement.setStatus(PublicationStatus.ACTIVE);
        statement.setDateElement(new DateTimeType(DATE));
        statement.setVersion(PROFILE_VERSION);
        statement.setKind(CapabilityStatement.CapabilityStatementKind.INSTANCE);
        statement.getSoftware().setName("API HealPlus de Avaliação de Feridas").setVersion(SOFTWARE_VERSION);
        statement.getImplementation().setDescription("Intake de avaliação clínica de feridas FHIR R4 HealPlus");
        statement.setFhirVersion(FHIRVersion._4_0_1);
        statement.addFormat("json");
        var rest = statement.addRest().setMode(CapabilityStatement.RestfulCapabilityMode.SERVER);
        rest.getSecurity().setDescription("Authorization: Bearer com credenciais provisionadas por cliente; "
                + "leituras clínicas restritas ao cliente que submeteu e auditoria persistida. "
                + "Não há emissão de tokens OAuth ou SMART Backend Services neste servidor. "
                + "Use TLS na implantação. Recursos de conformidade são públicos.");
        resource(rest, "Task", versioned(HEALPLUS_ANALYSIS_TASK_PROFILE));
        resource(rest, "Bundle", versioned(HEALPLUS_WOUND_ASSESSMENT_BUNDLE_PROFILE));
        resource(rest, "Encounter", versioned(ENCOUNTER_PROFILE));
        resource(rest, "Condition", versioned(CONDITION_PROFILE));
        resource(rest, "Observation", versioned(PROFILE_BASE + "HealPlusDimensoesFerida"))
                .addSupportedProfile(versioned(QUALITY_PROFILE));
        resource(rest, "Media", versioned(HEALPLUS_MEDIA_PROFILE));
        resource(rest, "Patient", versioned(PATIENT_PROFILE));
        resource(rest, "Practitioner", versioned(PRACTITIONER_PROFILE));
        resource(rest, "Device", null).addSupportedProfile(versioned(QUALITY_DEVICE_PROFILE));
        resource(rest, "Provenance", null).addSupportedProfile(versioned(QUALITY_PROVENANCE_PROFILE));
        rest.addOperation().setName("avaliar-feridas").setDefinition(operationDefinition().getUrl());
        return statement;
    }

    private static CapabilityStatement.CapabilityStatementRestResourceComponent resource(
            CapabilityStatement.CapabilityStatementRestComponent rest, String type, String profile) {
        var resource = rest.addResource().setType(type);
        if (profile != null) {
            resource.setProfileElement(new CanonicalType(profile));
        }
        resource.addInteraction().setCode(CapabilityStatement.TypeRestfulInteraction.READ);
        return resource;
    }

    private static Map<String, Map<String, String>> terminology() {
        Map<String, Map<String, String>> terms = new LinkedHashMap<>();
        terms.put("veredito-qualidade-imagem", ordered(
                "aceita", "Todos os critérios técnicos implementados foram satisfeitos.",
                "aceita-com-ressalva", "A imagem requer revisão, inclusive por critérios não avaliados.",
                "rejeitada", "Ao menos um critério técnico eliminatório implementado falhou."));
        terms.put("criterio-qualidade-imagem", ordered(
                "escore-global", "Escore técnico demonstrativo entre zero e um; não é probabilidade clínica.",
                "nitidez", "Variância do Laplaciano na imagem de luminância processada.",
                "exposicao-media", "Média da luminância dos pixels processados.",
                "pixels-subexpostos", "Fração de pixels no limiar inferior de luminância.",
                "pixels-saturados", "Fração de pixels no limiar superior de luminância.",
                "resolucao-menor-dimensao", "Menor dimensão da imagem original em pixels.",
                "integridade-arquivo", "O arquivo foi decodificado e os metadados declarados conferidos.",
                "referencia-escala-detectada", "Presença de referência física; não calculada pelo algoritmo v0.",
                "referencia-cor-detectada", "Presença de cartão de cor; não calculada pelo algoritmo v0.",
                "desvio-cor-delta-e", "Desvio de cor calibrado; não calculado pelo algoritmo v0.",
                "resolucao-espacial", "Pixels por unidade física; não calculado pelo algoritmo v0.",
                "angulo-captura", "Ângulo em relação à superfície; não calculado pelo algoritmo v0.",
                "reflexo", "Reflexo especular; não calculado pelo algoritmo v0.",
                "enquadramento", "Enquadramento clínico; não calculado pelo algoritmo v0.",
                "ita-pele-perilesional", "ITA perilesional; não coletado nem calculado pelo algoritmo v0.",
                "motivo-rejeicao", "Motivo técnico de rejeição ou ressalva.",
                "orientacao-recaptura", "Orientação técnica em português para nova captura ou revisão."));
        terms.put("motivo-rejeicao-imagem", ordered(
                "desfocada", "Nitidez inferior ao limiar demonstrativo.",
                "baixa-resolucao", "Menor dimensão em pixels inferior ao limiar demonstrativo.",
                "subexposta", "Luminância abaixo do limiar ou fração de pixels escuros excessiva.",
                "superexposta", "Luminância acima do limiar ou fração de pixels saturados excessiva.",
                "criterios-nao-avaliados", "O algoritmo v0 não avaliou todos os critérios clínicos de captura."));
        terms.put("orientacao-recaptura", ordered(
                "estabilizar-e-focar", "Estabilize o aparelho e ajuste o foco antes de fotografar novamente.",
                "aumentar-resolucao", "Use uma captura de maior resolução, sem ampliar artificialmente os pixels.",
                "ajustar-iluminacao", "Ajuste a iluminação e evite áreas excessivamente claras ou escuras.",
                "revisar-criterios-nao-avaliados", "Revise manualmente escala, cor, reflexos, ângulo e enquadramento."));
        terms.put("tarefa-analise", ordered(
                "imagem-avaliada", "Media submetida à análise técnica.",
                "resultado-qualidade-imagem", "Observation gerada pela análise técnica da imagem.",
                "analise-qualidade-imagem", "Executar a análise técnica das imagens da submissão."));
        terms.put("motivo-falha-analise", ordered(
                "tempo-esgotado", "O prazo máximo da Task foi ultrapassado.",
                "limite-tentativas", "O número máximo de tentativas técnicas foi atingido.",
                "falha-tecnica", "Falha técnica recuperável ou inesperada na execução.",
                "imagem-invalida", "O conteúdo persistido não pôde ser processado como imagem válida."));
        terms.put("atividade-proveniencia", ordered(
                "analise-qualidade-imagem", "Execução do algoritmo técnico de qualidade sobre a imagem de origem.",
                "captura-dados-clinicos", "Registro do conjunto de dados clínicos submetido pelo cliente."));
        terms.put("avaliacao-ferida", ordered(
                "resultado-qualidade-imagem", "Resultado técnico assistivo da fotografia.",
                "analise-automatizada-qualidade-imagem", "Método automático experimental de avaliação técnica."));
        return Collections.unmodifiableMap(terms);
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            map.put(pairs[index], pairs[index + 1]);
        }
        return Collections.unmodifiableMap(map);
    }
}
