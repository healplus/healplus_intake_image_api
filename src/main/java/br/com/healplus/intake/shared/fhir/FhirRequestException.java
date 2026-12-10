package br.com.healplus.intake.shared.fhir;

import java.util.List;

/**
 * Erro da aplicação renderizado como {@code OperationOutcome}, equivalente ao
 * {@code FHIRRequestError} da versão Python.
 */
public class FhirRequestException extends RuntimeException {

    private final int statusCode;
    private final String issueCode;
    private final List<String> expression;

    public FhirRequestException(int statusCode, String issueCode, String diagnostics) {
        this(statusCode, issueCode, diagnostics, List.of());
    }

    public FhirRequestException(int statusCode, String issueCode, String diagnostics, List<String> expression) {
        super(diagnostics);
        this.statusCode = statusCode;
        this.issueCode = issueCode;
        this.expression = expression == null ? List.of() : List.copyOf(expression);
    }

    public FhirRequestException(int statusCode, String issueCode, String diagnostics, Throwable cause) {
        super(diagnostics, cause);
        this.statusCode = statusCode;
        this.issueCode = issueCode;
        this.expression = List.of();
    }

    /** Falha de validação do contrato de entrada (HTTP 422, issue {@code invalid}). */
    public static FhirRequestException invalid(String diagnostics, String... expression) {
        return new FhirRequestException(422, "invalid", diagnostics,
                expression.length == 0 ? List.of("Parameters") : List.of(expression));
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getIssueCode() {
        return issueCode;
    }

    public String getDiagnostics() {
        return getMessage();
    }

    public List<String> getExpression() {
        return expression;
    }
}
