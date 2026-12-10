package br.com.healplus.intake.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;

import br.com.healplus.intake.qualidade.service.AnaliseQualidadeProcessor;
import br.com.healplus.intake.shared.config.HealplusProperties;

/** Base dos testes HTTP: contexto Spring completo, H2 em memória e MockMvc. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

    public static final String TOKEN = "a".repeat(40);
    public static final String OTHER_TOKEN = "b".repeat(40);
    public static final String OPERATION = "/api/fhir/r4/$avaliar-feridas";
    public static final String FHIR_JSON = "application/fhir+json";

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected HealplusProperties properties;

    @Autowired
    protected AnaliseQualidadeProcessor processor;

    private Map<String, String> tokens;
    private boolean requireHttps;
    private long maxRequestBytes;
    private String fhirBaseUrl;

    @BeforeEach
    void cleanDatabase() {
        for (String table : new String[] {"entradas_pacote", "codificacoes_tipo_imagem", "imagens_clinicas",
                "tarefas_analise", "pacotes_fhir", "eventos_auditoria"}) {
            jdbc.update("DELETE FROM " + table);
        }
        tokens = new LinkedHashMap<>(properties.getClientTokens());
        requireHttps = properties.isRequireHttps();
        maxRequestBytes = properties.getMaxRequestBytes();
        fhirBaseUrl = properties.getFhirBaseUrl();
    }

    @AfterEach
    void restoreSettings() {
        properties.setClientTokens(tokens);
        properties.setRequireHttps(requireHttps);
        properties.setMaxRequestBytes(maxRequestBytes);
        properties.setFhirBaseUrl(fhirBaseUrl);
        processor.setObservationFactory(null);
        processor.setClock(null);
    }

    /** POST na operação; cabeçalhos em pares nome/valor (valor nulo remove o padrão). */
    protected MvcResult submit(Object body, String... headers) throws Exception {
        byte[] content = body instanceof byte[] bytes ? bytes
                : body instanceof JsonNode node ? Payloads.json(node).getBytes(StandardCharsets.UTF_8)
                : body.toString().getBytes(StandardCharsets.UTF_8);
        return perform(post(OPERATION).content(content), headers);
    }

    protected MvcResult submitFhir(JsonNode payload) throws Exception {
        return submit(payload, "Content-Type", FHIR_JSON);
    }

    protected MvcResult read(String url, String... headers) throws Exception {
        return perform(get(url), headers);
    }

    protected MvcResult perform(MockHttpServletRequestBuilder request, String... headers) throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("Authorization", "Bearer " + TOKEN);
        for (int i = 0; i < headers.length; i += 2) {
            values.put(headers[i], headers[i + 1]);
        }
        values.forEach((name, value) -> {
            if (value == null) {
                return;
            }
            if (name.equalsIgnoreCase("Content-Type")) {
                request.contentType(value);
            } else {
                request.header(name, value);
            }
        });
        return mvc.perform(request).andReturn();
    }

    protected static JsonNode json(MvcResult result) {
        return Payloads.parse(result.getResponse().getContentAsByteArray());
    }

    protected static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    protected static String header(MvcResult result, String name) {
        return result.getResponse().getHeader(name);
    }

    /** Caminho relativo da URL de Content-Location (MockMvc não aceita host absoluto). */
    protected static String path(String url) {
        int index = url.indexOf("/api/fhir/r4/");
        return index >= 0 ? url.substring(index) : url;
    }

    protected static String fhir(String reference) {
        return "/api/fhir/r4/" + reference;
    }
}
