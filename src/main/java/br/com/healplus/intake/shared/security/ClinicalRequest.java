package br.com.healplus.intake.shared.security;

import jakarta.servlet.http.HttpServletRequest;

/** Atributos da requisição clínica compartilhados entre autenticação, controller e auditoria. */
public final class ClinicalRequest {

    public static final String AUDITED = ClinicalRequest.class.getName() + ".audited";
    public static final String CLIENT_ID = ClinicalRequest.class.getName() + ".clientId";
    public static final String AUTHORIZED_CLIENT = ClinicalRequest.class.getName() + ".authorizedClient";
    public static final String SUBMITTED_TASK_ID = ClinicalRequest.class.getName() + ".submittedTaskId";
    public static final String ANONYMOUS = "anonymous";

    private ClinicalRequest() {
    }

    /** Cliente autenticado pelo interceptor; nunca um ID declarado no payload. */
    public static String clientId(HttpServletRequest request) {
        Object value = request.getAttribute(AUTHORIZED_CLIENT);
        if (value == null) {
            throw new IllegalStateException("Requisição clínica sem cliente autenticado");
        }
        return (String) value;
    }
}
