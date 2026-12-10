package br.com.healplus.intake;

import br.com.healplus.intake.shared.config.HealplusProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(HealplusProperties.class)
public class HealplusIntakeImageApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(HealplusIntakeImageApiApplication.class, args);
	}

}
