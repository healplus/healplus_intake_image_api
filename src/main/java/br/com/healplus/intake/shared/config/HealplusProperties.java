package br.com.healplus.intake.shared.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Configuração da API, equivalente ao {@code Settings} Pydantic da versão Python.
 *
 * <p>Os valores vêm das mesmas variáveis de ambiente do {@code .env.example}
 * ({@code FHIR_BASE_URL}, {@code API_CLIENT_TOKENS} etc.), mapeadas em
 * {@code application.yaml}. As validações são aplicadas nos setters, de modo que
 * uma configuração fraca ou ambígua impede a inicialização.
 */
@ConfigurationProperties(prefix = "healplus")
public class HealplusProperties {

    public static final String LEGACY_OWNER_PREFIX = "__legacy__";
    public static final String API_VERSION = "0.2.0";

    private String fhirBaseUrl = "http://127.0.0.1:8000/api/fhir/r4";
    private Map<String, String> clientTokens = Map.of();
    private boolean requireHttps;
    private long maxRequestBytes = 32L * 1024 * 1024;
    private int analysisTimeoutSeconds = 120;
    private int analysisMaxAttempts = 3;
    private double analysisRetryBaseSeconds = 2;
    private int analysisLeaseSeconds = 60;
    private double workerPollSeconds = 1;

    public String getFhirBaseUrl() {
        return fhirBaseUrl;
    }

    /** Exige URL HTTP absoluta sem credenciais, query ou fragmento; remove a barra final. */
    public void setFhirBaseUrl(String value) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equals("http") || scheme.equals("https"))
                    || uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException();
            }
        } catch (URISyntaxException | IllegalArgumentException error) {
            throw new IllegalArgumentException(
                    "FHIR_BASE_URL deve ser uma URL HTTP absoluta sem credenciais, query ou fragmento");
        }
        this.fhirBaseUrl = value.replaceAll("/+$", "");
    }

    /** Segredos por cliente. Nunca registre este mapa em log. */
    public Map<String, String> getClientTokens() {
        return clientTokens;
    }

    /** Recebe o JSON {@code {"cliente":"segredo"}} de {@code API_CLIENT_TOKENS}. */
    public void setApiClientTokens(String json) {
        Map<String, String> parsed;
        try {
            parsed = JsonMapper.shared().readValue(
                    json == null || json.isBlank() ? "{}" : json, new TypeReference<LinkedHashMap<String, String>>() {
                    });
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("API_CLIENT_TOKENS deve ser um objeto JSON cliente: segredo");
        }
        setClientTokens(parsed);
    }

    /** Impede credenciais fracas ou ambíguas entre clientes. */
    public void setClientTokens(Map<String, String> tokens) {
        for (String client : tokens.keySet()) {
            if (client == null || client.isBlank() || client.length() > 128
                    || client.startsWith(LEGACY_OWNER_PREFIX)) {
                throw new IllegalArgumentException("Identificador de cliente inválido");
            }
        }
        var values = tokens.values();
        if (values.stream().anyMatch(value -> value == null || value.length() < 32)
                || new HashSet<>(values).size() != values.size()) {
            throw new IllegalArgumentException("Tokens devem ser únicos e ter pelo menos 32 caracteres");
        }
        this.clientTokens = Collections.unmodifiableMap(new LinkedHashMap<>(tokens));
    }

    public boolean isRequireHttps() {
        return requireHttps;
    }

    public void setRequireHttps(boolean requireHttps) {
        this.requireHttps = requireHttps;
    }

    public long getMaxRequestBytes() {
        return maxRequestBytes;
    }

    public void setMaxRequestBytes(long maxRequestBytes) {
        require(maxRequestBytes >= 1024, "MAX_REQUEST_BYTES deve ser pelo menos 1024");
        this.maxRequestBytes = maxRequestBytes;
    }

    public int getAnalysisTimeoutSeconds() {
        return analysisTimeoutSeconds;
    }

    public void setAnalysisTimeoutSeconds(int analysisTimeoutSeconds) {
        require(analysisTimeoutSeconds >= 1, "ANALYSIS_TIMEOUT_SECONDS deve ser pelo menos 1");
        this.analysisTimeoutSeconds = analysisTimeoutSeconds;
    }

    public int getAnalysisMaxAttempts() {
        return analysisMaxAttempts;
    }

    public void setAnalysisMaxAttempts(int analysisMaxAttempts) {
        require(analysisMaxAttempts >= 1 && analysisMaxAttempts <= 20,
                "ANALYSIS_MAX_ATTEMPTS deve estar entre 1 e 20");
        this.analysisMaxAttempts = analysisMaxAttempts;
    }

    public double getAnalysisRetryBaseSeconds() {
        return analysisRetryBaseSeconds;
    }

    public void setAnalysisRetryBaseSeconds(double analysisRetryBaseSeconds) {
        require(analysisRetryBaseSeconds > 0, "ANALYSIS_RETRY_BASE_SECONDS deve ser positivo");
        this.analysisRetryBaseSeconds = analysisRetryBaseSeconds;
    }

    public int getAnalysisLeaseSeconds() {
        return analysisLeaseSeconds;
    }

    public void setAnalysisLeaseSeconds(int analysisLeaseSeconds) {
        require(analysisLeaseSeconds >= 1, "ANALYSIS_LEASE_SECONDS deve ser pelo menos 1");
        this.analysisLeaseSeconds = analysisLeaseSeconds;
    }

    public double getWorkerPollSeconds() {
        return workerPollSeconds;
    }

    public void setWorkerPollSeconds(double workerPollSeconds) {
        require(workerPollSeconds > 0, "WORKER_POLL_SECONDS deve ser positivo");
        this.workerPollSeconds = workerPollSeconds;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
