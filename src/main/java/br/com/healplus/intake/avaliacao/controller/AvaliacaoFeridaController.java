package br.com.healplus.intake.avaliacao.controller;

import br.com.healplus.intake.avaliacao.service.AvaliacaoFeridaService;
import br.com.healplus.intake.avaliacao.service.AvaliacaoFeridaService.Submission;
import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirHttp;
import br.com.healplus.intake.shared.security.ClinicalRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.Task;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rotas FHIR de intake e leituras clínicas autenticadas e auditadas.
 * Equivalente a {@code api/routes/avaliacao_ferida.py}.
 *
 * <p>O controller só trata HTTP: autenticação fica no interceptor, auditoria no
 * filtro e regras de validação e persistência no serviço.
 */
@RestController
@RequestMapping(FhirConstants.FHIR_BASE_PATH)
@Tag(name = "Avaliação clínica de feridas FHIR R4",
        description = "Submissão e consulta de Bundles, Media e Tasks da análise.")
public class AvaliacaoFeridaController {

    /** Recursos legíveis pelo cliente que submeteu a avaliação. */
    public static final Set<String> READABLE_TYPES = Set.of("Task", "Bundle", "Media", "Patient", "Practitioner",
            "Encounter", "Condition", "Observation", "Device", "Provenance");

    private final AvaliacaoFeridaService service;
    private final FhirHttp fhirHttp;

    public AvaliacaoFeridaController(AvaliacaoFeridaService service, FhirHttp fhirHttp) {
        this.service = service;
        this.fhirHttp = fhirHttp;
    }

    @PostMapping("/$avaliar-feridas")
    @Operation(operationId = "submeterAvaliacao", summary = "Submeter avaliação de feridas",
            description = """
                    Aceita um `Parameters` com exatamente um parâmetro `bundle` (Bundle.type=collection) e \
                    retorna a `Task` da análise. Um reenvio idêntico com o mesmo Bundle.identifier recupera a \
                    mesma Task.""",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = FhirConstants.FHIR_JSON,
                            schema = @Schema(type = "object", description = "FHIR R4 Parameters"))))
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Avaliação aceita; nova Task."),
            @ApiResponse(responseCode = "200", description = "Reenvio idêntico, mesma Task."),
            @ApiResponse(responseCode = "409", description = "Identifier reutilizado com conteúdo diferente."),
            @ApiResponse(responseCode = "413", description = "Corpo acima do limite configurado."),
            @ApiResponse(responseCode = "415", description = "Content-Type diferente de application/fhir+json."),
            @ApiResponse(responseCode = "422", description = "Bundle fora do perfil HealPlus.")})
    public ResponseEntity<byte[]> submeterAvaliacao(
            HttpServletRequest request,
            @Parameter(in = ParameterIn.HEADER, description = "Deve incluir respond-async, quando informado")
            @RequestHeader(value = "Prefer", required = false) String prefer,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) throws IOException {
        fhirHttp.requireFhirContentType(request.getContentType());
        fhirHttp.requireAsyncPreference(prefer);
        String mediaType = fhirHttp.negotiate(accept);
        Bundle bundle = service.parseRequest(request.getInputStream().readAllBytes());
        Submission submission = service.submeter(bundle, ClinicalRequest.clientId(request));
        Task task = submission.task();
        String taskId = task.getIdElement().getIdPart();
        request.setAttribute(ClinicalRequest.SUBMITTED_TASK_ID, taskId);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_LOCATION, FhirConstants.FHIR_BASE_PATH + "/Task/" + taskId);
        headers.set(HttpHeaders.RETRY_AFTER, "2");
        return fhirHttp.respond(task, submission.created() ? 202 : 200, headers, mediaType);
    }

    @GetMapping("/{resourceType:Task|Bundle|Media|Patient|Practitioner|Encounter|Condition|Observation|Device|Provenance}/{resourceId}")
    @Operation(operationId = "consultarRecurso", summary = "Consultar recurso clínico",
            description = "Leitura com ETag, Last-Modified e 304; restrita ao cliente que submeteu a avaliação.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Recurso FHIR R4.",
                    content = @Content(mediaType = FhirConstants.FHIR_JSON, schema = @Schema(type = "object"))),
            @ApiResponse(responseCode = "304", description = "Recurso não modificado."),
            @ApiResponse(responseCode = "404", description = "Recurso inexistente ou de outro cliente.")})
    public void lerRecurso(
            HttpServletRequest request,
            HttpServletResponse response,
            @PathVariable String resourceType,
            @PathVariable String resourceId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            @RequestHeader(value = HttpHeaders.IF_MODIFIED_SINCE, required = false) String ifModifiedSince,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) throws IOException {
        String mediaType = fhirHttp.negotiate(accept);
        Resource resource = service.lerRecurso(resourceType, resourceId, ClinicalRequest.clientId(request));
        HttpHeaders extra = new HttpHeaders();
        if (resource instanceof Task task
                && (task.getStatus() == Task.TaskStatus.ACCEPTED || task.getStatus() == Task.TaskStatus.INPROGRESS)) {
            extra.set(HttpHeaders.RETRY_AFTER, "2");
        }
        // Escrita direta: o Spring reavaliaria If-Modified-Since com precisão de segundos
        // e responderia 304 para uma Task concluída no mesmo segundo do aceite.
        fhirHttp.write(fhirHttp.conditional(resource, ifNoneMatch, ifModifiedSince, mediaType, extra), response);
    }
}
