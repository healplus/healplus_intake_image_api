package br.com.healplus.intake.shared.fhir;

import java.util.List;
import org.hl7.fhir.r4.model.OperationOutcome;
import org.hl7.fhir.r4.model.OperationOutcome.IssueSeverity;
import org.hl7.fhir.r4.model.OperationOutcome.IssueType;

/** Fábrica de {@code OperationOutcome} com um único issue. */
public final class OperationOutcomes {

    private OperationOutcomes() {
    }

    public static OperationOutcome error(String code, String diagnostics, List<String> expression) {
        OperationOutcome outcome = new OperationOutcome();
        var issue = outcome.addIssue()
                .setSeverity(IssueSeverity.ERROR)
                .setCode(IssueType.fromCode(code))
                .setDiagnostics(diagnostics);
        expression.forEach(issue::addExpression);
        return outcome;
    }

    public static OperationOutcome of(FhirRequestException error) {
        return error(error.getIssueCode(), error.getDiagnostics(), error.getExpression());
    }
}
