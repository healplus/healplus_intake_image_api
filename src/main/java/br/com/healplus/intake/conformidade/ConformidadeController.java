package br.com.healplus.intake.conformidade;

import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirHttp;
import br.com.healplus.intake.shared.fhir.FhirRequestException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.hl7.fhir.r4.model.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Recursos de conformidade FHIR públicos. Equivalente a {@code api/routes/conformance.py}. */
@RestController
@RequestMapping(FhirConstants.FHIR_BASE_PATH)
@Tag(name = "Conformidade FHIR R4", description = "CapabilityStatement, definição da operação e perfis HealPlus.")
public class ConformidadeController {

    private final FhirHttp fhirHttp;

    public ConformidadeController(FhirHttp fhirHttp) {
        this.fhirHttp = fhirHttp;
    }

    @GetMapping("/metadata")
    @Operation(summary = "Capacidades do servidor", description = "Retorna o CapabilityStatement FHIR R4.")
    public ResponseEntity<byte[]> metadados(@RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) {
        return fhirHttp.respond(ConformidadeRecursos.capabilityStatement(), fhirHttp.negotiate(accept));
    }

    @GetMapping("/OperationDefinition/avaliar-feridas")
    @Operation(summary = "Consultar definição da operação",
            description = "Retorna a definição FHIR da operação `$avaliar-feridas`.")
    public ResponseEntity<byte[]> definicaoOperacao(
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) {
        return fhirHttp.respond(ConformidadeRecursos.operationDefinition(), fhirHttp.negotiate(accept));
    }

    @GetMapping("/StructureDefinition/{profileId}")
    @Operation(summary = "Consultar perfil FHIR", description = "Retorna um dos perfis FHIR publicados pelo HealPlus.")
    public ResponseEntity<byte[]> definicaoEstrutura(@PathVariable String profileId,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) {
        String mediaType = fhirHttp.negotiate(accept);
        return fhirHttp.respond(found(ConformidadeRecursos.profiles().get(profileId),
                "StructureDefinition não encontrada"), mediaType);
    }

    @GetMapping("/CodeSystem/{terminologyId}")
    @Operation(summary = "Consultar CodeSystem", description = "Códigos técnicos experimentais e suas definições.")
    public ResponseEntity<byte[]> sistemaCodigos(@PathVariable String terminologyId,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) {
        String mediaType = fhirHttp.negotiate(accept);
        return fhirHttp.respond(found(ConformidadeRecursos.codeSystem(terminologyId), "CodeSystem não encontrado"),
                mediaType);
    }

    @GetMapping("/ValueSet/{terminologyId}")
    @Operation(summary = "Consultar ValueSet", description = "Conjuntos fechados de códigos da saída técnica.")
    public ResponseEntity<byte[]> conjuntoValores(@PathVariable String terminologyId,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) {
        String mediaType = fhirHttp.negotiate(accept);
        return fhirHttp.respond(found(ConformidadeRecursos.valueSet(terminologyId), "ValueSet não encontrado"),
                mediaType);
    }

    private static Resource found(Resource resource, String message) {
        if (resource == null) {
            throw new FhirRequestException(404, "not-found", message);
        }
        return resource;
    }
}
