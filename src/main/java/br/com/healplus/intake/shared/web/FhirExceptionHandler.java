package br.com.healplus.intake.shared.web;

import br.com.healplus.intake.shared.fhir.FhirHttp;
import br.com.healplus.intake.shared.fhir.FhirRequestException;
import br.com.healplus.intake.shared.fhir.OperationOutcomes;
import br.com.healplus.intake.shared.fhir.FhirJson;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Renderiza erros da API como {@code OperationOutcome} FHIR. O contrato FHIR
 * prevalece sobre o {@code ProblemDetail} usado no rnds-connector.
 */
@RestControllerAdvice
public class FhirExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(FhirExceptionHandler.class);

    private final FhirHttp fhirHttp;
    private final FhirJson fhirJson;

    public FhirExceptionHandler(FhirHttp fhirHttp, FhirJson fhirJson) {
        this.fhirHttp = fhirHttp;
        this.fhirJson = fhirJson;
    }

    @ExceptionHandler(FhirRequestException.class)
    public ResponseEntity<byte[]> handleFhirRequest(FhirRequestException error, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        if (error.getStatusCode() == 401) {
            headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        String mediaType = error.getStatusCode() == 422
                ? validationMediaType(request.getHeader(HttpHeaders.ACCEPT))
                : fhirHttp.negotiateOrDefault(request.getHeader(HttpHeaders.ACCEPT));
        return fhirHttp.body(error.getStatusCode(), headers, mediaType,
                fhirJson.encode(OperationOutcomes.of(error)));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<byte[]> handleNotFound(HttpServletRequest request) {
        return handleFhirRequest(new FhirRequestException(404, "not-found", "Recurso não encontrado"), request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<byte[]> handleMethod(HttpServletRequest request) {
        return handleFhirRequest(new FhirRequestException(405, "not-supported", "Método HTTP não suportado"),
                request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<byte[]> handleUnexpected(Exception error, HttpServletRequest request) {
        LOGGER.error("Falha interna ({})", error.getClass().getSimpleName());
        return handleFhirRequest(new FhirRequestException(500, "exception", "Erro interno do servidor", List.of()),
                request);
    }

    /** Falhas de validação respeitam {@code Accept: application/json}, como na versão Python. */
    private static String validationMediaType(String accept) {
        return accept != null && accept.startsWith("application/json") ? "application/json" : "application/fhir+json";
    }
}
