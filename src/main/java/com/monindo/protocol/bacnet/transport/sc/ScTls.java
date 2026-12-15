package com.monindo.protocol.bacnet.transport.sc;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509CRL;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * TLS for BACnet/SC (Annex AB.7.4): TLS 1.3 only, mutual authentication, the
 * mandatory profile first, and a trust decision that is exactly the standard's: the peer certificate is well formed,
 * currently valid, not revoked (when a CRL is configured) and directly signed by one of the configured CA certificates.
 * The platform trust store is never consulted and no host name is checked unless {@code peerIdentity} is set.
 */
public final class ScTls {

    /** Cipher suites, mandatory profile first. */
    static final String[] CIPHER_SUITES = {"TLS_AES_128_GCM_SHA256", "TLS_AES_256_GCM_SHA384"};
    /** Key exchange groups, secp256r1 first so the first ClientHello carries its key share. */
    static final String[] NAMED_GROUPS = {"secp256r1", "x25519", "secp384r1"};
    static final String[] SIGNATURE_SCHEMES = {"ecdsa_secp256r1_sha256", "ecdsa_secp384r1_sha384"};

    private ScTls() {
    }

    /**
     * Builds the context from PEM files.
     *
     * @param certificate the operational certificate (leaf first, PEM)
     * @param privateKey its private key (PEM, PKCS#8 or SEC1 EC)
     * @param caCertificates the CA certificates accepted as signers (PEM)
     * @param crl an optional CRL file (PEM or DER), or {@code null}
     * @param peerIdentity an optional SAN (DNS name or IP) every peer certificate must carry, or {@code null}
     */
    public static SSLContext context(Path certificate, Path privateKey, List<Path> caCertificates, Path crl,
                                     String peerIdentity) throws IOException, GeneralSecurityException {
        List<X509Certificate> chain = certificates(Files.readAllBytes(certificate));
        if (chain.isEmpty()) {
            throw new CertificateException("no certificate in " + certificate.getFileName());
        }
        PrivateKey key = privateKey(Files.readString(privateKey, StandardCharsets.US_ASCII));
        List<X509Certificate> trust = new ArrayList<>();
        for (Path p : caCertificates) {
            trust.addAll(certificates(Files.readAllBytes(p)));
        }
        List<X509CRL> crls = new ArrayList<>();
        if (crl != null) {
            CertificateFactory f = CertificateFactory.getInstance("X.509");
            for (var c : f.generateCRLs(new ByteArrayInputStream(Files.readAllBytes(crl)))) {
                crls.add((X509CRL) c);
            }
        }
        return context(chain, key, trust, crls, peerIdentity);
    }

    /**
     * The Annex AB error code for a TLS handshake failure on the accepting side, where the peer is the client:
     * 184 client certificate expired, 186 revoked, 180 certificate error, 182 client authentication failed, else 188.
     */
    public static int acceptCode(javax.net.ssl.SSLException e) {
        Throwable t = e;
        while (t != null) {
            if (t instanceof java.security.cert.CertificateExpiredException
                    || t instanceof java.security.cert.CertificateNotYetValidException) {
                return ScDial.code(com.monindo.protocol.bacnet.ErrorCode.TLS_CLIENT_CERTIFICATE_EXPIRED);
            }
            if (t instanceof ScCertificateException c && c.revoked()) {
                return ScDial.code(com.monindo.protocol.bacnet.ErrorCode.TLS_CLIENT_CERTIFICATE_REVOKED);
            }
            if (t instanceof CertificateException) {
                return ScDial.code(com.monindo.protocol.bacnet.ErrorCode.TLS_CLIENT_CERTIFICATE_ERROR);
            }
            t = t.getCause();
        }
        String m = String.valueOf(e.getMessage());
        if (m.contains("bad_certificate") || m.contains("unknown_ca") || m.contains("certificate_unknown")
                || m.contains("certificate_required")) {
            return ScDial.code(com.monindo.protocol.bacnet.ErrorCode.TLS_CLIENT_AUTHENTICATION_FAILED);
        }
        return ScDial.code(com.monindo.protocol.bacnet.ErrorCode.TLS_ERROR);
    }

    /** Builds the context from parsed material. */
    public static SSLContext context(List<X509Certificate> chain, PrivateKey key, List<X509Certificate> trust,
                                     List<X509CRL> crls, String peerIdentity) throws GeneralSecurityException {
        if (trust.isEmpty()) {
            throw new CertificateException("no CA certificate configured");
        }
        X509Certificate leaf = chain.get(0);
        leaf.checkValidity();
        if (!leaf.getPublicKey().getAlgorithm().equals(key.getAlgorithm())) {
            throw new GeneralSecurityException("the private key does not match the certificate");
        }
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try {
            ks.load(null, null);
        } catch (IOException e) {
            throw new GeneralSecurityException(e);
        }
        char[] pw = new char[0];
        ks.setKeyEntry("operational", key, pw, chain.toArray(new X509Certificate[0]));
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pw);
        SSLContext ctx = SSLContext.getInstance("TLSv1.3");
        ctx.init(kmf.getKeyManagers(), new TrustManager[] {new SiteTrust(trust, crls, peerIdentity)},
                new SecureRandom());
        return ctx;
    }

    /** Applies the BACnet/SC parameters to a socket or engine: protocol, suites, groups, signatures, SNI. */
    public static SSLParameters parameters(String host, boolean client) {
        SSLParameters p = new SSLParameters();
        p.setProtocols(new String[] {"TLSv1.3"});
        p.setCipherSuites(CIPHER_SUITES);
        p.setNamedGroups(NAMED_GROUPS);
        p.setSignatureSchemes(SIGNATURE_SCHEMES);
        if (client) {
            // No SNI for an IP literal (RFC 6066); the host name otherwise.
            if (host != null && !isIpLiteral(host)) {
                p.setServerNames(List.of(new SNIHostName(host)));
            } else {
                p.setServerNames(List.of());
            }
        } else {
            p.setNeedClientAuth(true);
        }
        return p;
    }

    static boolean isIpLiteral(String host) {
        return host.indexOf(':') >= 0 || host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
    }

    // ---- PEM ----------------------------------------------------------------------------------------------------

    static List<X509Certificate> certificates(byte[] pemOrDer) throws CertificateException {
        CertificateFactory f = CertificateFactory.getInstance("X.509");
        Collection<? extends java.security.cert.Certificate> all =
                f.generateCertificates(new ByteArrayInputStream(pemOrDer));
        List<X509Certificate> out = new ArrayList<>();
        for (var c : all) {
            out.add((X509Certificate) c);
        }
        return out;
    }

    /** A PEM private key: {@code PRIVATE KEY} (PKCS#8) or {@code EC PRIVATE KEY} (SEC1). */
    static PrivateKey privateKey(String pem) throws GeneralSecurityException {
        String label = pem.contains("BEGIN EC PRIVATE KEY") ? "EC PRIVATE KEY" : "PRIVATE KEY";
        int start = pem.indexOf("-----BEGIN " + label + "-----");
        int end = pem.indexOf("-----END " + label + "-----");
        if (start < 0 || end < 0) {
            throw new GeneralSecurityException("no PKCS#8 or SEC1 EC private key in PEM");
        }
        String b64 = pem.substring(start + ("-----BEGIN " + label + "-----").length(), end).replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(b64);
        if (label.equals("EC PRIVATE KEY")) {
            der = sec1ToPkcs8(der);
        }
        GeneralSecurityException last = null;
        for (String alg : new String[] {"EC", "RSA"}) {
            try {
                return KeyFactory.getInstance(alg).generatePrivate(new PKCS8EncodedKeySpec(der));
            } catch (GeneralSecurityException e) {
                last = e;
            }
        }
        throw last;
    }

    /** Wraps a SEC1 ECPrivateKey (RFC 5915) into PKCS#8: SEQUENCE { 0, { ecPublicKey, curve OID }, OCTET STRING }. */
    private static byte[] sec1ToPkcs8(byte[] sec1) throws GeneralSecurityException {
        try {
            int[] p = {0};
            expect(sec1, p, 0x30); // ECPrivateKey SEQUENCE
            length(sec1, p);
            expect(sec1, p, 0x02); // version
            skip(sec1, p);
            expect(sec1, p, 0x04); // privateKey
            skip(sec1, p);
            expect(sec1, p, 0xA0); // [0] parameters
            length(sec1, p);
            int oidStart = p[0];
            expect(sec1, p, 0x06);
            int oidLen = length(sec1, p);
            byte[] curveOid = java.util.Arrays.copyOfRange(sec1, oidStart, p[0] + oidLen);
            byte[] ecPublicKey = {0x06, 0x07, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x02, 0x01};
            byte[] algorithm = der(0x30, concat(ecPublicKey, curveOid));
            byte[] version = {0x02, 0x01, 0x00};
            return der(0x30, concat(version, algorithm, der(0x04, sec1)));
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new GeneralSecurityException("malformed SEC1 EC private key", e);
        }
    }

    private static void expect(byte[] d, int[] p, int tag) throws GeneralSecurityException {
        if ((d[p[0]++] & 0xFF) != tag) {
            throw new GeneralSecurityException("unexpected DER structure in the EC private key");
        }
    }

    /** Skips a value: its length, then that many octets. */
    private static void skip(byte[] d, int[] p) {
        int n = length(d, p);
        p[0] += n;
    }

    private static int length(byte[] d, int[] p) {
        int b = d[p[0]++] & 0xFF;
        if (b < 0x80) {
            return b;
        }
        int n = b & 0x7F;
        int v = 0;
        for (int i = 0; i < n; i++) {
            v = (v << 8) | (d[p[0]++] & 0xFF);
        }
        return v;
    }

    private static byte[] der(int tag, byte[] content) {
        byte[] len;
        if (content.length < 0x80) {
            len = new byte[] {(byte) content.length};
        } else if (content.length <= 0xFF) {
            len = new byte[] {(byte) 0x81, (byte) content.length};
        } else {
            len = new byte[] {(byte) 0x82, (byte) (content.length >> 8), (byte) content.length};
        }
        return concat(new byte[] {(byte) tag}, len, content);
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] b : parts) {
            n += b.length;
        }
        byte[] out = new byte[n];
        int at = 0;
        for (byte[] b : parts) {
            System.arraycopy(b, 0, out, at, b.length);
            at += b.length;
        }
        return out;
    }

    // ---- trust --------------------------------------------------------------------------------------------------

    /** The standard's four checks and nothing else (plus an opt-in SAN match). */
    static final class SiteTrust extends X509ExtendedTrustManager {
        private final List<X509Certificate> authorities;
        private final List<X509CRL> crls;
        private final String peerIdentity;

        SiteTrust(List<X509Certificate> authorities, List<X509CRL> crls, String peerIdentity) {
            this.authorities = List.copyOf(authorities);
            this.crls = List.copyOf(crls);
            this.peerIdentity = peerIdentity;
        }

        private void check(X509Certificate[] chain) throws CertificateException {
            if (chain == null || chain.length == 0) {
                throw new CertificateException("no peer certificate");
            }
            X509Certificate leaf = chain[0];
            leaf.checkValidity(); // active now (expired or not yet valid)
            boolean signed = false;
            for (X509Certificate ca : authorities) {
                if (leaf.getIssuerX500Principal().equals(ca.getSubjectX500Principal())) {
                    try {
                        leaf.verify(ca.getPublicKey());
                        ca.checkValidity();
                        signed = true;
                        break;
                    } catch (GeneralSecurityException e) {
                        // try the next configured CA
                    }
                }
            }
            if (!signed) {
                throw new CertificateException("the certificate is not directly signed by a configured CA");
            }
            for (X509CRL crl : crls) {
                if (crl.isRevoked(leaf)) {
                    throw new ScCertificateException("the certificate is revoked", true);
                }
            }
            if (peerIdentity != null && !hasSan(leaf, peerIdentity)) {
                throw new CertificateException("the certificate does not carry " + peerIdentity);
            }
        }

        private static boolean hasSan(X509Certificate c, String expected) throws CertificateException {
            var sans = c.getSubjectAlternativeNames();
            if (sans != null) {
                for (List<?> san : sans) {
                    if (san.get(1) instanceof String s && Ascii.equalsIgnoreCase(s, expected)) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            check(chain);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            check(chain);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            check(chain);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            check(chain);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            check(chain);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            check(chain);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return authorities.toArray(new X509Certificate[0]);
        }
    }
}
