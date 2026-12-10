package br.com.healplus.intake.shared.web;

import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.security.ClientAuthenticationInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Restringe as rotas clínicas ao cliente autenticado; conformidade é pública. */
@Configuration
public class WebConfiguration implements WebMvcConfigurer {

    private final ClientAuthenticationInterceptor authenticationInterceptor;

    public WebConfiguration(ClientAuthenticationInterceptor authenticationInterceptor) {
        this.authenticationInterceptor = authenticationInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        String base = FhirConstants.FHIR_BASE_PATH;
        registry.addInterceptor(authenticationInterceptor)
                .addPathPatterns(base + "/**")
                .excludePathPatterns(
                        base + "/metadata",
                        base + "/OperationDefinition/**",
                        base + "/StructureDefinition/**",
                        base + "/CodeSystem/**",
                        base + "/ValueSet/**");
    }
}
