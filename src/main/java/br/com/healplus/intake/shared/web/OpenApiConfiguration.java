package br.com.healplus.intake.shared.web;

import br.com.healplus.intake.shared.fhir.FhirConstants;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.Components;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfiguration {

    @Bean
    OpenAPI healplusOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("API HealPlus de Avaliação Clínica de Feridas FHIR R4")
                        .version(FhirConstants.SOFTWARE_VERSION)
                        .description("""
                                API para recebimento assíncrono de avaliações clínicas de feridas por meio de \
                                recursos FHIR R4. A operação `$avaliar-feridas` recebe um `Parameters` com um \
                                `Bundle` de recursos clínicos e retorna uma `Task` para acompanhamento da análise.
                                """))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }
}
