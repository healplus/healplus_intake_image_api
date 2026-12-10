package br.com.healplus.intake.shared.config;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Converte o {@code DATABASE_URL} no formato SQLAlchemy da versão Python
 * ({@code postgresql+psycopg://usuario:senha@host:5432/banco}) para as propriedades
 * JDBC do Spring. Assim o mesmo {@code .env} serve às duas implementações.
 *
 * <p>Executa depois do carregamento do {@code .env} (config data). Uma
 * {@code spring.datasource.url} explícita sempre prevalece.
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE_NAME = "healplusDatabaseUrl";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String databaseUrl = environment.getProperty("DATABASE_URL");
        if (databaseUrl == null || databaseUrl.isBlank()) {
            return;
        }
        String explicitUrl = environment.getProperty("spring.datasource.url");
        if (explicitUrl != null && !explicitUrl.isBlank()) {
            return;
        }
        environment.getPropertySources().addFirst(new MapPropertySource(SOURCE_NAME, toJdbcProperties(databaseUrl)));
    }

    static Map<String, Object> toJdbcProperties(String databaseUrl) {
        Map<String, Object> properties = new HashMap<>();
        if (databaseUrl.startsWith("jdbc:")) {
            properties.put("spring.datasource.url", databaseUrl);
            return properties;
        }
        URI uri = URI.create(databaseUrl);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme();
        String driver = scheme.contains("+") ? scheme.substring(0, scheme.indexOf('+')) : scheme;
        if (driver.equals("postgres")) {
            driver = "postgresql";
        }
        StringBuilder jdbc = new StringBuilder("jdbc:").append(driver).append("://").append(uri.getHost());
        if (uri.getPort() > 0) {
            jdbc.append(':').append(uri.getPort());
        }
        jdbc.append(uri.getRawPath() == null ? "" : uri.getRawPath());
        if (uri.getRawQuery() != null) {
            jdbc.append('?').append(uri.getRawQuery());
        }
        properties.put("spring.datasource.url", jdbc.toString());
        String userInfo = uri.getRawUserInfo();
        if (userInfo != null) {
            int separator = userInfo.indexOf(':');
            String user = separator >= 0 ? userInfo.substring(0, separator) : userInfo;
            properties.put("spring.datasource.username", URLDecoder.decode(user, StandardCharsets.UTF_8));
            if (separator >= 0) {
                properties.put("spring.datasource.password",
                        URLDecoder.decode(userInfo.substring(separator + 1), StandardCharsets.UTF_8));
            }
        }
        return properties;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
