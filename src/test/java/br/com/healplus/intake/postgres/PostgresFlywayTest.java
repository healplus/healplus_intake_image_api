package br.com.healplus.intake.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.fasterxml.jackson.databind.JsonNode;

import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;

/**
 * Fluxo completo em PostgreSQL real com o esquema criado pelas migrações Flyway.
 * Requer Docker; execute com {@code ./mvnw test -Ppostgres}.
 */
@Tag("postgres")
@Testcontainers
@TestPropertySource(properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=none"})
class PostgresFlywayTest extends IntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void intakeWorkerAndReadsRunOnMigratedSchema() throws Exception {
        MvcResult response = submit(Payloads.intake(), "Content-Type", FHIR_JSON);
        assertThat(status(response)).isEqualTo(202);
        JsonNode task = json(response);

        assertThat(processor.processTask(task.get("id").asText())).isTrue();

        JsonNode completed = json(read(header(response, "Content-Location")));
        assertThat(completed.get("status").asText()).isEqualTo("completed");
        String result = completed.at("/output/0/valueReference/reference").asText();
        assertThat(status(read(fhir(result)))).isEqualTo(200);
        assertThat(status(submit(Payloads.intake(), "Content-Type", FHIR_JSON))).isIn(200, 202);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success", Integer.class))
                .isEqualTo(2);
    }
}
