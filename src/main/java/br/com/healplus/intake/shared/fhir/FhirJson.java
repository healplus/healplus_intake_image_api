package br.com.healplus.intake.shared.fhir;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import ca.uhn.fhir.util.FhirTerser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.hl7.fhir.instance.model.api.IBase;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.Parameters;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.springframework.stereotype.Component;

/**
 * Parser e serializador FHIR R4 (HAPI FHIR), configurado para preservar a
 * identidade declarada em cada entrada do Bundle e as referências literais.
 */
@Component
public class FhirJson {

    private final FhirContext context;

    public FhirJson() {
        context = FhirContext.forR4();
        // Por padrão o HAPI troca o id de cada recurso pelo fullUrl da entrada.
        context.getParserOptions().setOverrideResourceIdWithBundleEntryFullUrl(false);
        context.getParserOptions().setStripVersionsFromReferences(false);
        context.getParserOptions().setAutoContainReferenceTargetsWithNoId(false);
    }

    public FhirContext context() {
        return context;
    }

    public FhirTerser terser() {
        return context.newTerser();
    }

    /**
     * Todos os elementos do tipo pedido, inclusive dentro de {@code Bundle.entry.resource},
     * {@code Parameters.parameter.resource} e recursos contidos. O {@link FhirTerser}
     * não desce nesses recursos aninhados por conta própria.
     */
    public <T extends IBase> List<T> allOfType(IBaseResource resource, Class<T> type) {
        Set<IBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<T> found = new ArrayList<>();
        collect(resource, type, seen, found);
        return found;
    }

    private <T extends IBase> void collect(IBaseResource resource, Class<T> type, Set<IBase> seen, List<T> found) {
        if (resource == null || !seen.add(resource)) {
            return;
        }
        for (T element : terser().getAllPopulatedChildElementsOfType(resource, type)) {
            if (seen.add(element)) {
                found.add(element);
            }
        }
        if (resource instanceof Bundle bundle) {
            bundle.getEntry().forEach(entry -> collect(entry.getResource(), type, seen, found));
        }
        if (resource instanceof Parameters parameters) {
            collectParameters(parameters.getParameter(), type, seen, found);
        }
        if (resource instanceof DomainResource domain) {
            domain.getContained().forEach(contained -> collect(contained, type, seen, found));
        }
    }

    private <T extends IBase> void collectParameters(List<Parameters.ParametersParameterComponent> parameters,
            Class<T> type, Set<IBase> seen, List<T> found) {
        for (Parameters.ParametersParameterComponent parameter : parameters) {
            collect(parameter.getResource(), type, seen, found);
            collectParameters(parameter.getPart(), type, seen, found);
        }
    }

    /** Converte JSON em recurso; valores inválidos lançam {@code DataFormatException}. */
    public <T extends IBaseResource> T parse(Class<T> type, String json) {
        T resource = parser().parseResource(type, json);
        detachReferenceTargets(resource);
        return resource;
    }

    public IBaseResource parse(String json) {
        IBaseResource resource = parser().parseResource(json);
        detachReferenceTargets(resource);
        return resource;
    }

    public String encode(IBaseResource resource) {
        return context.newJsonParser().setPrettyPrint(false).encodeResourceToString(resource);
    }

    /** Cópia profunda por serialização, análoga ao {@code deepcopy} da versão Python. */
    @SuppressWarnings("unchecked")
    public <T extends Resource> T copy(T resource) {
        return (T) resource.copy();
    }

    private IParser parser() {
        return context.newJsonParser().setParserErrorHandler(new StrictValueErrorHandler());
    }

    /**
     * O parser pode associar objetos às referências do Bundle; o encoder então
     * reescreveria a referência literal. Mantém somente o texto da referência.
     */
    private void detachReferenceTargets(IBaseResource resource) {
        for (Reference reference : allOfType(resource, Reference.class)) {
            reference.setResource(null);
        }
    }
}
