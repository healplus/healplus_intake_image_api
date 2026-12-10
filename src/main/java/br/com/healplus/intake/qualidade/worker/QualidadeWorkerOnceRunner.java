package br.com.healplus.intake.qualidade.worker;

import br.com.healplus.intake.qualidade.service.AnaliseQualidadeProcessor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/** Modo {@code --once}: processa no máximo uma Task e encerra. */
@Component
@ConditionalOnProperty(prefix = "healplus.worker", name = "once", havingValue = "true")
public class QualidadeWorkerOnceRunner implements ApplicationRunner {

    private final AnaliseQualidadeProcessor processor;
    private final ConfigurableApplicationContext context;

    public QualidadeWorkerOnceRunner(AnaliseQualidadeProcessor processor, ConfigurableApplicationContext context) {
        this.processor = processor;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        processor.processNextTask();
        System.exit(SpringApplication.exit(context, () -> 0));
    }
}
