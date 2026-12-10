package br.com.healplus.intake.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.web.servlet.MvcResult;

import br.com.healplus.intake.support.IntegrationTest;

/** Registro real do pós-processador de ambiente e documentação OpenAPI. */
class InicializacaoTest extends IntegrationTest {

    /** Fonte vazia: sem anotação, para não virar a configuração deste teste. */
    static class Empty {
    }

    @Test
    void databaseUrlPostProcessorIsRegisteredInSpringFactories() {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .properties("DATABASE_URL=postgresql+psycopg://usuario:senha@db.example.test:5432/healplus")
                .run()) {
            assertThat(context.getEnvironment().getProperty("spring.datasource.url"))
                    .isEqualTo("jdbc:postgresql://db.example.test:5432/healplus");
            assertThat(context.getEnvironment().getProperty("spring.datasource.username")).isEqualTo("usuario");
        }
    }

    @Test
    void openApiDocumentDescribesTheOperation() throws Exception {
        MvcResult response = read("/openapi.json", "Authorization", null);
        assertThat(status(response)).isEqualTo(200);
        assertThat(response.getResponse().getContentAsString()).contains("$avaliar-feridas").contains("consultarRecurso");
        assertThat(status(read("/docs", "Authorization", null))).isIn(200, 302);
    }
}
