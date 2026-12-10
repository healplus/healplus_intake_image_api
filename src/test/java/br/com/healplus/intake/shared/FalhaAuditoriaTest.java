package br.com.healplus.intake.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;

import br.com.healplus.intake.shared.audit.AccessAuditService;
import br.com.healplus.intake.shared.audit.AuditEvents;
import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;

/** Indisponibilidade da trilha de auditoria (test_request_limits_and_audit_failures.py). */
class FalhaAuditoriaTest extends IntegrationTest {

    @MockitoSpyBean
    AccessAuditService accessAudit;

    @MockitoSpyBean
    AuditEvents auditEvents;

    @Test
    void submissionAndCreationAuditAreCommittedAtomically() throws Exception {
        doThrow(new IllegalStateException("synthetic creation audit outage"))
                .when(auditEvents).submission(anyString(), anyString());

        MvcResult response = submitFhir(Payloads.intake());

        assertThat(status(response)).isGreaterThanOrEqualTo(500);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pacotes_fhir", Integer.class)).isZero();
    }

    @Test
    void noClinicalDataIsReturnedIfAccessAuditCannotBeWritten() throws Exception {
        MvcResult submit = submitFhir(Payloads.intake());
        assertThat(status(submit)).isEqualTo(202);
        doThrow(new IllegalStateException("synthetic audit outage")).when(accessAudit).record(any());

        MvcResult read = read(header(submit, "Content-Location"));

        assertThat(status(read)).isEqualTo(503);
        assertThat(json(read).get("resourceType").asText()).isEqualTo("OperationOutcome");
        assertThat(json(read).has("focus")).isFalse();
        assertThat(header(read, "ETag")).isNull();
    }
}
