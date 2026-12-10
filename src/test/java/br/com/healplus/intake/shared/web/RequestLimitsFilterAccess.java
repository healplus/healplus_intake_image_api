package br.com.healplus.intake.shared.web;

import java.io.IOException;
import java.io.InputStream;

/** Expõe aos testes a leitura limitada usada para corpos sem Content-Length. */
public final class RequestLimitsFilterAccess {

    private RequestLimitsFilterAccess() {
    }

    public static byte[] readBounded(InputStream input, long limit) throws IOException {
        return RequestLimitsFilter.readBounded(input, limit);
    }
}
