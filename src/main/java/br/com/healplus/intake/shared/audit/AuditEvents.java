package br.com.healplus.intake.shared.audit;

import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirJson;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.hl7.fhir.r4.model.AuditEvent;
import org.hl7.fhir.r4.model.AuditEvent.AuditEventAction;
import org.hl7.fhir.r4.model.AuditEvent.AuditEventOutcome;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Reference;
import org.springframework.stereotype.Component;

/**
 * Construção de eventos FHIR de auditoria sem conteúdo clínico ou segredos.
 * Equivalente a {@code core/audit.py} e à parte de registro de {@code core/security.py}.
 */
@Component
public class AuditEvents {

    private final FhirJson fhirJson;

    public AuditEvents(FhirJson fhirJson) {
        this.fhirJson = fhirJson;
    }

    /** Evento persistido na mesma transação da criação da Task. */
    public EventoAuditoria submission(String clientId, String taskId) {
        String eventId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        AuditEvent event = base(eventId, clientId, now, AuditEventAction.C, AuditEventOutcome._0, "Intake persistido");
        event.addEntity().setWhat(new Reference("Task/" + taskId));
        return new EventoAuditoria(eventId, clientId, now, fhirJson.encode(event));
    }

    /**
     * Evento de acesso clínico: registra a rota parametrizada, somente IDs UUID
     * dos parâmetros de caminho e a Task criada, nunca token, query ou corpo.
     */
    public EventoAuditoria access(String clientId, String method, String routePattern, int statusCode,
            List<String> pathValues, String submittedTaskId) {
        String eventId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        AuditEventAction action = "GET".equals(method) ? AuditEventAction.R : AuditEventAction.C;
        AuditEvent event = base(eventId, clientId, now, action,
                statusCode < 400 ? AuditEventOutcome._0 : AuditEventOutcome._4, "HTTP " + statusCode);
        event.addEntity().setName(routePattern == null ? "clinical-access" : routePattern);
        for (String value : pathValues) {
            try {
                String safeId = UUID.fromString(value).toString();
                if (!safeId.equalsIgnoreCase(value)) {
                    continue;
                }
                event.addEntity().setWhat(new Reference().setIdentifier(
                        new Identifier().setSystem("urn:ietf:rfc:4122").setValue(safeId)));
            } catch (IllegalArgumentException ignored) {
                // IDs do servidor são UUID; não copie parâmetros arbitrários para a trilha.
            }
        }
        if (submittedTaskId != null) {
            event.addEntity().setWhat(new Reference("Task/" + submittedTaskId));
        }
        return new EventoAuditoria(eventId, clientId, now, fhirJson.encode(event));
    }

    private static AuditEvent base(String eventId, String clientId, Instant now, AuditEventAction action,
            AuditEventOutcome outcome, String outcomeDesc) {
        AuditEvent event = new AuditEvent();
        event.setId(eventId);
        event.setType(new Coding(FhirConstants.AUDIT_EVENT_TYPE_SYSTEM, "rest", null));
        event.setAction(action);
        event.setRecorded(Date.from(now));
        event.setOutcome(outcome);
        event.setOutcomeDesc(outcomeDesc);
        event.addAgent()
                .setWho(new Reference().setIdentifier(
                        new Identifier().setSystem(FhirConstants.API_CLIENT_SYSTEM).setValue(clientId)))
                .setRequestor(true);
        event.getSource().setObserver(new Reference().setIdentifier(
                new Identifier().setSystem(FhirConstants.SERVICE_SYSTEM).setValue(FhirConstants.SERVICE_NAME)));
        return event;
    }
}
