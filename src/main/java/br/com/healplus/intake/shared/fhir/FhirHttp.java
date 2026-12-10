package br.com.healplus.intake.shared.fhir;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.hl7.fhir.r4.model.Meta;
import org.hl7.fhir.r4.model.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * Respostas HTTP FHIR: negociação de conteúdo, versionamento e leitura
 * condicional. Equivalente a {@code core/fhir.py}.
 */
@Component
public class FhirHttp {

    /** HTTP-date (RFC 9110), sempre com dia de dois dígitos e GMT. */
    private static final DateTimeFormatter HTTP_DATE =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC);

    private final FhirJson fhirJson;

    public FhirHttp(FhirJson fhirJson) {
        this.fhirJson = fhirJson;
    }

    /** Seleciona a representação JSON aceita pelo cliente ou responde 406. */
    public String negotiate(String accept) {
        if (accept == null) {
            return FhirConstants.FHIR_JSON;
        }
        Set<String> accepted = Arrays.stream(accept.split(","))
                .map(value -> value.split(";", 2)[0].trim())
                .collect(Collectors.toSet());
        if (accepted.contains(FhirConstants.FHIR_JSON) || accepted.contains("*/*")) {
            return FhirConstants.FHIR_JSON;
        }
        if (accepted.contains(FhirConstants.JSON)) {
            return FhirConstants.JSON;
        }
        throw new FhirRequestException(406, "not-supported",
                "O cabeçalho Accept deve aceitar application/fhir+json ou application/json");
    }

    /** Negociação tolerante, usada ao renderizar erros. */
    public String negotiateOrDefault(String accept) {
        try {
            return negotiate(accept);
        } catch (FhirRequestException error) {
            return FhirConstants.FHIR_JSON;
        }
    }

    /** Exige FHIR JSON em requisições que transportam um recurso FHIR. */
    public void requireFhirContentType(String contentType) {
        String value = contentType == null ? "" : contentType.split(";", 2)[0].trim();
        if (!value.equals(FhirConstants.FHIR_JSON)) {
            throw new FhirRequestException(415, "not-supported",
                    "O cabeçalho Content-Type deve ser application/fhir+json");
        }
    }

    /** Valida a preferência FHIR de processamento assíncrono, quando informada. */
    public void requireAsyncPreference(String prefer) {
        if (prefer == null) {
            return;
        }
        boolean async = Arrays.stream(prefer.split(",")).map(String::trim).anyMatch("respond-async"::equals);
        if (!async) {
            throw new FhirRequestException(400, "required",
                    "O cabeçalho Prefer deve incluir respond-async para $avaliar-feridas");
        }
    }

    public ResponseEntity<byte[]> respond(Resource resource, int status, HttpHeaders extra, String mediaType) {
        HttpHeaders headers = resourceHeaders(resource);
        if (extra != null) {
            headers.addAll(extra);
        }
        return body(status, headers, mediaType, fhirJson.encode(resource));
    }

    public ResponseEntity<byte[]> respond(Resource resource, String mediaType) {
        return respond(resource, 200, null, mediaType);
    }

    /** Retorna o recurso ou 304 quando sua versão não foi alterada. */
    public ResponseEntity<byte[]> conditional(Resource resource, String ifNoneMatch, String ifModifiedSince,
            String mediaType, HttpHeaders extra) {
        HttpHeaders headers = resourceHeaders(resource);
        if (extra != null) {
            headers.addAll(extra);
        }
        String etag = headers.getFirst(HttpHeaders.ETAG);
        if (ifNoneMatch != null && !ifNoneMatch.isEmpty()) {
            boolean matches = ifNoneMatch.strip().equals("*") || Arrays.stream(ifNoneMatch.split(","))
                    .map(String::strip).anyMatch(value -> value.equals(etag));
            if (matches) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers).build();
            }
        }
        if ((ifNoneMatch == null || ifNoneMatch.isEmpty()) && ifModifiedSince != null
                && headers.getFirst(HttpHeaders.LAST_MODIFIED) != null) {
            Instant modified = lastUpdated(resource);
            if (!"Task".equals(resource.fhirType())) {
                // Last-Modified tem precisão de segundos.
                modified = modified.truncatedTo(ChronoUnit.SECONDS);
            }
            // Task pode mudar várias vezes por segundo; compara o instante completo
            // para não ocultar a conclusão.
            Instant since = parseHttpDate(ifModifiedSince);
            if (since != null && !modified.isAfter(since)) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED).headers(headers).build();
            }
        }
        return body(200, headers, mediaType, fhirJson.encode(resource));
    }

    /**
     * Grava a resposta já decidida diretamente no servlet, sem a revalidação
     * condicional automática do Spring MVC para {@code ResponseEntity}.
     */
    public void write(ResponseEntity<byte[]> entity, HttpServletResponse response) throws IOException {
        response.setStatus(entity.getStatusCode().value());
        entity.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
        byte[] body = entity.getBody();
        if (body != null) {
            response.setContentLength(body.length);
            response.getOutputStream().write(body);
        }
    }

    /** Mapeia metadados do recurso para ETag e Last-Modified. */
    public HttpHeaders resourceHeaders(Resource resource) {
        HttpHeaders headers = new HttpHeaders();
        Meta meta = resource.getMeta();
        if (meta.hasVersionId()) {
            headers.set(HttpHeaders.ETAG, "W/\"" + meta.getVersionId() + "\"");
        }
        if (meta.hasLastUpdated()) {
            headers.set(HttpHeaders.LAST_MODIFIED, HTTP_DATE.format(lastUpdated(resource)));
        }
        return headers;
    }

    public ResponseEntity<byte[]> body(int status, HttpHeaders headers, String mediaType, String json) {
        return ResponseEntity.status(status)
                .headers(headers)
                .contentType(MediaType.parseMediaType(mediaType + ";charset=UTF-8"))
                .body(json.getBytes(StandardCharsets.UTF_8));
    }

    private static Instant lastUpdated(Resource resource) {
        return resource.getMeta().getLastUpdatedElement().getValue().toInstant();
    }

    private static Instant parseHttpDate(String value) {
        try {
            return ZonedDateTime.parse(value.strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException error) {
            return null;
        }
    }
}
