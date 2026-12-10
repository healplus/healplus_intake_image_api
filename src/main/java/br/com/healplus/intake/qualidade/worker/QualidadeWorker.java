package br.com.healplus.intake.qualidade.worker;

import br.com.healplus.intake.qualidade.service.AnaliseQualidadeProcessor;
import br.com.healplus.intake.shared.config.HealplusProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Worker contínuo da fila persistida (equivalente a {@code python -m ...worker}).
 * Ativado por {@code HEALPLUS_WORKER_ENABLED=true} ou pelo perfil {@code worker}.
 * Sem memória volátil: leases permitem recuperação por outra instância.
 */
@Component
@ConditionalOnProperty(prefix = "healplus.worker", name = "enabled", havingValue = "true")
public class QualidadeWorker implements SmartLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(QualidadeWorker.class);

    private final AnaliseQualidadeProcessor processor;
    private final HealplusProperties properties;
    private volatile boolean running;
    private Thread thread;

    public QualidadeWorker(AnaliseQualidadeProcessor processor, HealplusProperties properties) {
        this.processor = processor;
        this.properties = properties;
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofPlatform().name("healplus-quality-worker").daemon(false).start(this::loop);
    }

    private void loop() {
        while (running) {
            boolean worked = false;
            try {
                worked = processor.processNextTask();
            } catch (RuntimeException error) {
                // Um erro de conexão não encerra a fila; leases permitem recuperação.
                LOGGER.error("Fila temporariamente indisponível ({})", error.getClass().getSimpleName());
            }
            if (!worked) {
                try {
                    Thread.sleep((long) (properties.getWorkerPollSeconds() * 1000));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(10_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        LOGGER.info("Worker encerrado");
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
