package br.com.healplus.intake.shared.web;

import br.com.healplus.intake.shared.config.HealplusProperties;
import br.com.healplus.intake.shared.fhir.FhirConstants;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.shared.fhir.OperationOutcomes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limita o corpo antes do parser JSON, inclusive em envio chunked, e marca as
 * respostas clínicas como privadas. Equivalente ao {@code RequestLimitsMiddleware}.
 *
 * <p>Executa antes da autenticação: um corpo excessivo recebe 413 sem auditoria,
 * como na versão Python.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLimitsFilter extends OncePerRequestFilter {

    private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH");

    private final HealplusProperties properties;
    private final FhirJson fhirJson;

    public RequestLimitsFilter(HealplusProperties properties, FhirJson fhirJson) {
        this.properties = properties;
        this.fhirJson = fhirJson;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean clinical = request.getRequestURI()
                .startsWith(request.getContextPath() + FhirConstants.FHIR_BASE_PATH + "/");
        if (clinical) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
        }
        long limit = properties.getMaxRequestBytes();
        String contentLength = request.getHeader(HttpHeaders.CONTENT_LENGTH);
        if (contentLength != null) {
            long declared;
            try {
                declared = Long.parseLong(contentLength.strip());
            } catch (NumberFormatException error) {
                declared = limit + 1;
            }
            if (declared < 0 || declared > limit) {
                tooLarge(response);
                return;
            }
        }
        if (BODY_METHODS.contains(request.getMethod())) {
            byte[] body = readBounded(request.getInputStream(), limit);
            if (body == null) {
                tooLarge(response);
                return;
            }
            chain.doFilter(new CachedBodyRequest(request, body), response);
            return;
        }
        chain.doFilter(request, response);
    }

    /** Lê o corpo contando bytes; retorna {@code null} ao ultrapassar o limite. */
    static byte[] readBounded(InputStream input, long limit) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = input.read(chunk)) != -1) {
            if ((long) body.size() + read > limit) {
                return null;
            }
            body.write(chunk, 0, read);
        }
        return body.toByteArray();
    }

    private void tooLarge(HttpServletResponse response) throws IOException {
        String json = fhirJson.encode(OperationOutcomes.error("too-costly",
                "Corpo da requisição excede o limite permitido", List.of("Parameters")));
        response.setStatus(413);
        response.setContentType(FhirConstants.FHIR_JSON + ";charset=UTF-8");
        response.getOutputStream().write(json.getBytes(StandardCharsets.UTF_8));
    }

    /** Reapresenta o corpo já lido e limitado aos componentes seguintes. */
    static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return input.read(buffer, offset, length);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
