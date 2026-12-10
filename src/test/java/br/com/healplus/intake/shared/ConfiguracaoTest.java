package br.com.healplus.intake.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import br.com.healplus.intake.shared.config.DatabaseUrlEnvironmentPostProcessor;
import br.com.healplus.intake.shared.config.HealplusProperties;

/** Validação de configuração e compatibilidade com o .env da versão Python. */
class ConfiguracaoTest {

    @Test
    void reservedLegacyOwnerIsRejected() {
        HealplusProperties properties = new HealplusProperties();
        assertThatThrownBy(() -> properties.setClientTokens(Map.of("__legacy__:x", "x".repeat(40))))
                .hasMessageContaining("cliente");
    }

    @Test
    void shortOrDuplicatedTokensAreRejected() {
        HealplusProperties properties = new HealplusProperties();
        assertThatThrownBy(() -> properties.setClientTokens(Map.of("a", "curto"))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> properties.setClientTokens(Map.of("a", "x".repeat(40), "b", "x".repeat(40))))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void parsesApiClientTokensJson() {
        HealplusProperties properties = new HealplusProperties();
        properties.setApiClientTokens("{\"app\":\"" + "z".repeat(40) + "\"}");
        assertThat(properties.getClientTokens()).containsEntry("app", "z".repeat(40));
    }

    @Test
    void translatesSqlAlchemyDatabaseUrl() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("DATABASE_URL", "postgresql+psycopg://healplus:segredo@db:5432/healplus");
        new DatabaseUrlEnvironmentPostProcessor().postProcessEnvironment(environment, null);
        assertThat(environment.getProperty("spring.datasource.url")).isEqualTo("jdbc:postgresql://db:5432/healplus");
        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("healplus");
        assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("segredo");
    }
}
