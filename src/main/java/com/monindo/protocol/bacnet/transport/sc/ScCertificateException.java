package com.monindo.protocol.bacnet.transport.sc;

import java.security.cert.CertificateException;

/** A peer certificate that the SC trust decision refused because it is revoked (told apart for the error code). */
final class ScCertificateException extends CertificateException {

    private static final long serialVersionUID = 1L;

    private final boolean revoked;

    ScCertificateException(String message, boolean revoked) {
        super(message);
        this.revoked = revoked;
    }

    boolean revoked() {
        return revoked;
    }
}
