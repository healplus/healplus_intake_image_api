package br.com.healplus.intake.shared.security;

import br.com.healplus.intake.shared.config.HealplusProperties;
import br.com.healplus.intake.shared.fhir.FhirRequestException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Autentica tokens Bearer provisionados por cliente nas rotas clínicas.
 * Equivalente a {@code require_client} da versão Python.
 *
 * <p>A rota é marcada como auditada antes da autenticação, para que recusas
 * (401, 403, 503) também gerem {@code AuditEvent}.
 */
@Component
public class ClientAuthenticationInterceptor implements HandlerInterceptor {

    private final HealplusProperties properties;

    public ClientAuthenticationInterceptor(HealplusProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        request.setAttribute(ClinicalRequest.AUDITED, Boolean.TRUE);
        if (request.getAttribute(ClinicalRequest.AUTHORIZED_CLIENT) != null) {
            return true;
        }
        request.setAttribute(ClinicalRequest.CLIENT_ID, ClinicalRequest.ANONYMOUS);
        Map<String, String> tokens = properties.getClientTokens();
        if (tokens.isEmpty()) {
            throw new FhirRequestException(503, "security",
                    "Configure API_CLIENT_TOKENS antes de usar os recursos clínicos");
        }
        if (properties.isRequireHttps() && !"https".equalsIgnoreCase(request.getScheme())) {
            throw new FhirRequestException(403, "security", "HTTPS obrigatório neste ambiente");
        }
        String credentials = bearerCredentials(request.getHeader(HttpHeaders.AUTHORIZATION));
        if (credentials == null) {
            throw new FhirRequestException(401, "login", "Token Bearer obrigatório");
        }
        byte[] supplied = sha256(credentials);
        String matched = null;
        // Percorre todos os clientes com comparação em tempo constante.
        for (Map.Entry<String, String> entry : tokens.entrySet()) {
            if (MessageDigest.isEqual(supplied, sha256(entry.getValue()))) {
                matched = entry.getKey();
            }
        }
        if (matched == null) {
            throw new FhirRequestException(401, "login", "Credencial inválida");
        }
        request.setAttribute(ClinicalRequest.CLIENT_ID, matched);
        request.setAttribute(ClinicalRequest.AUTHORIZED_CLIENT, matched);
        return true;
    }

    private static String bearerCredentials(String header) {
        if (header == null) {
            return null;
        }
        String[] parts = header.strip().split("\\s+", 2);
        if (parts.length != 2 || !parts[0].equalsIgnoreCase("Bearer") || parts[1].isBlank()) {
            return null;
        }
        return parts[1].strip();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
