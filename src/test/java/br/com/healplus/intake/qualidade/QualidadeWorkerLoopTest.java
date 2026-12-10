package br.com.healplus.intake.qualidade;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import br.com.healplus.intake.qualidade.worker.QualidadeWorker;
import br.com.healplus.intake.support.IntegrationTest;
import br.com.healplus.intake.support.Payloads;

/**
 * Worker contínuo real (thread do SmartLifecycle), em banco H2 próprio para não
 * consumir tarefas de outras classes de teste. O contexto é fechado ao final.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
    "healplus.worker.enabled=true",
    "healplus.worker-poll-seconds=0.05",
    "spring.datasource.url=jdbc:h2:mem:worker-loop;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
})
class QualidadeWorkerLoopTest extends IntegrationTest {

    @Autowired
    QualidadeWorker worker;

    @Test
    void backgroundWorkerCompletesSubmittedTaskAndStopsPromptly() throws Exception {
        assertThat(worker.isRunning()).isTrue();
        MvcResult response = submitFhir(Payloads.intake());
        assertThat(status(response)).isEqualTo(202);
        String taskId = json(response).get("id").asText();

        Instant deadline = Instant.now().plusSeconds(15);
        String state = null;
        while (Instant.now().isBefore(deadline)) {
            state = jdbc.queryForObject("SELECT estado FROM tarefas_analise WHERE identificador = ?", String.class,
                    taskId);
            if ("completed".equals(state) || "failed".equals(state)) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(state).isEqualTo("completed");
        assertThat(json(read(header(response, "Content-Location"))).get("status").asText()).isEqualTo("completed");

        Instant stopping = Instant.now();
        worker.stop();
        assertThat(worker.isRunning()).isFalse();
        assertThat(Duration.between(stopping, Instant.now())).isLessThan(Duration.ofSeconds(5));
    }
}
