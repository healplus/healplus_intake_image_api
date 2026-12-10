package br.com.healplus.intake.shared.security;

import br.com.healplus.intake.shared.audit.AccessAuditService;
import br.com.healplus.intake.shared.audit.AuditEvents;
import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirHttp;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.shared.fhir.OperationOutcomes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Audita leituras (inclusive 304), submissões e recusas de autenticação.
 * Equivalente ao {@code AuditedRoute} da versão Python.
 *
 * <p>A resposta fica em buffer até a gravação da auditoria: se o registro falhar
 * numa resposta de sucesso, o conteúdo clínico é descartado e a API responde 503
 * (falha fechada: nenhuma leitura clínica sem trilha persistida).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AccessAuditFilter extends OncePerRequestFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(AccessAuditFilter.class);

    private final AccessAuditService auditService;
    private final AuditEvents auditEvents;
    private final FhirHttp fhirHttp;
    private final FhirJson fhirJson;

    public AccessAuditFilter(AccessAuditService auditService, AuditEvents auditEvents, FhirHttp fhirHttp,
            FhirJson fhirJson) {
        this.auditService = auditService;
        this.auditEvents = auditEvents;
        this.fhirHttp = fhirHttp;
        this.fhirJson = fhirJson;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + FhirConstants.FHIR_BASE_PATH + "/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ContentCachingResponseWrapper buffered = new ContentCachingResponseWrapper(response);
        int status = 500;
        try {
            chain.doFilter(request, buffered);
            status = buffered.getStatus();
        } finally {
            if (Boolean.TRUE.equals(request.getAttribute(ClinicalRequest.AUDITED))) {
                try {
                    auditService.record(auditEvents.access(
                            (String) request.getAttribute(ClinicalRequest.CLIENT_ID),
                            request.getMethod(),
                            routePattern(request),
                            status,
                            pathValues(request),
                            (String) request.getAttribute(ClinicalRequest.SUBMITTED_TASK_ID)));
                } catch (RuntimeException error) {
                    LOGGER.error("Auditoria indisponível ({})", error.getClass().getSimpleName());
                    if (status < 400) {
                        replaceWithUnavailable(request, buffered);
                    }
                }
            }
            buffered.copyBodyToResponse();
        }
    }

    private void replaceWithUnavailable(HttpServletRequest request, ContentCachingResponseWrapper response) {
        response.resetBuffer();
        for (String header : List.of(HttpHeaders.ETAG, HttpHeaders.LAST_MODIFIED, HttpHeaders.CONTENT_LOCATION,
                HttpHeaders.RETRY_AFTER)) {
            response.setHeader(header, null);
        }
        String mediaType = fhirHttp.negotiateOrDefault(request.getHeader(HttpHeaders.ACCEPT));
        response.setStatus(503);
        response.setContentType(mediaType + ";charset=UTF-8");
        String body = fhirJson.encode(OperationOutcomes.error("transient", "Auditoria indisponível", List.of()));
        try {
            response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static String routePattern(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern == null ? null : pattern.toString();
    }

    @SuppressWarnings("unchecked")
    private static List<String> pathValues(HttpServletRequest request) {
        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (variables instanceof Map<?, ?> map) {
            return new ArrayList<>(((Map<String, String>) map).values());
        }
        return List.of();
    }
}
