package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.sctest.TestPki;
import com.monindo.protocol.bacnet.sctest.TestScHub;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.Test;

/** TLS 1.3 mutual authentication and the standard's four certificate checks, with real sockets. */
class ScTlsTest {

    private static final TestPki PKI = TestPki.shared();

    private static SSLContext context(TestPki.Identity id, Path ca) throws Exception {
        return ScTls.context(id.cert(), id.key(), List.of(ca), null, null);
    }

    /** One handshake between a server holding {@code server} and a client holding {@code client}. */
    private static SSLSocket handshake(SSLContext server, SSLContext client, String[] clientProtocols)
            throws Exception {
        try (SSLServerSocket ss = (SSLServerSocket) server.getServerSocketFactory().createServerSocket(0, 1,
                InetAddress.getLoopbackAddress())) {
            ss.setSSLParameters(ScTls.parameters(null, false));
            CompletableFuture<Void> accepted = CompletableFuture.runAsync(() -> {
                try (SSLSocket s = (SSLSocket) ss.accept()) {
                    s.startHandshake();
                    s.getInputStream().read();
                } catch (IOException e) {
                    // the failing side is asserted on the client
                }
            });
            SSLSocket c = (SSLSocket) client.getSocketFactory().createSocket(InetAddress.getLoopbackAddress(),
                    ss.getLocalPort());
            SSLParameters p = ScTls.parameters("127.0.0.1", true);
            if (clientProtocols != null) {
                p.setProtocols(clientProtocols);
            }
            c.setSSLParameters(p);
            c.setSoTimeout(500);
            try {
                c.startHandshake();
                c.getInputStream().read(); // TLS 1.3: a client-certificate refusal arrives after the handshake
            } catch (java.net.SocketTimeoutException e) {
                // nothing arrived: the server accepted us
            } catch (IOException e) {
                c.close();
                accepted.join();
                throw e;
            }
            return c;
        }
    }

    @Test
    @Requirement({"REQ-SC-001", "REQ-SC-033"})
    void mutualAuthenticationNegotiatesTls13WithTheMandatoryProfile() throws Exception {
        SSLContext server = context(PKI.valid("srv"), PKI.ca());
        SSLContext client = context(PKI.valid("cli"), PKI.ca());
        try (SSLServerSocket ss = (SSLServerSocket) server.getServerSocketFactory().createServerSocket(0, 1,
                InetAddress.getLoopbackAddress())) {
            ss.setSSLParameters(ScTls.parameters(null, false));
            CompletableFuture<String> peer = CompletableFuture.supplyAsync(() -> {
                try (SSLSocket s = (SSLSocket) ss.accept()) {
                    s.startHandshake();
                    return s.getSession().getPeerCertificates().length > 0 ? "client certificate seen" : "none";
                } catch (IOException e) {
                    return e.toString();
                }
            });
            try (SSLSocket c = (SSLSocket) client.getSocketFactory().createSocket(InetAddress.getLoopbackAddress(),
                    ss.getLocalPort())) {
                c.setSSLParameters(ScTls.parameters("127.0.0.1", true));
                c.startHandshake();
                assertThat(c.getSession().getProtocol()).isEqualTo("TLSv1.3");
                assertThat(c.getSession().getCipherSuite()).isEqualTo("TLS_AES_128_GCM_SHA256");
            }
            assertThat(peer.get()).isEqualTo("client certificate seen");
        }
    }

    @Test
    @Requirement({"REQ-SC-001", "REQ-SC-034"})
    void aClientCertificateFromAnUntrustedCaIsRefused() throws Exception {
        SSLContext server = context(PKI.valid("srv"), PKI.ca());
        SSLContext foreign = ScTls.context(PKI.signedByOtherCa().cert(), PKI.signedByOtherCa().key(),
                List.of(PKI.ca()), null, null);
        assertThatThrownBy(() -> handshake(server, foreign, null)).isInstanceOf(SSLException.class);
    }

    @Test
    @Requirement({"REQ-SC-001", "REQ-SC-034"})
    void aSelfSignedClientCertificateIsRefused() throws Exception {
        SSLContext server = context(PKI.valid("srv"), PKI.ca());
        SSLContext selfSigned = ScTls.context(PKI.selfSigned().cert(), PKI.selfSigned().key(), List.of(PKI.ca()),
                null, null);
        assertThatThrownBy(() -> handshake(server, selfSigned, null)).isInstanceOf(SSLException.class);
    }

    @Test
    @Requirement({"REQ-SC-001", "REQ-SC-034"})
    void anExpiredCertificateIsNotEvenUsableAsOurOwn() {
        assertThatThrownBy(() -> context(PKI.expired(), PKI.ca())).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    @Requirement({"REQ-SC-001", "REQ-SC-034"})
    void aServerCertificateFromAnUntrustedCaIsRefusedByTheClient() throws Exception {
        SSLContext foreignServer = ScTls.context(PKI.signedByOtherCa().cert(), PKI.signedByOtherCa().key(),
                List.of(PKI.ca()), null, null);
        SSLContext client = context(PKI.valid("cli"), PKI.ca());
        assertThatThrownBy(() -> handshake(foreignServer, client, null)).isInstanceOf(SSLException.class);
    }

    @Test
    @Requirement({"REQ-SC-001", "REQ-SC-033"})
    void tls12IsNotNegotiated() throws Exception {
        SSLContext server = context(PKI.valid("srv"), PKI.ca());
        SSLContext client = context(PKI.valid("cli"), PKI.ca());
        assertThatThrownBy(() -> handshake(server, client, new String[] {"TLSv1.2"})).isInstanceOf(SSLException.class);
    }

    @Test
    @Requirement("REQ-SC-035")
    void thePeerIdentityCheckIsOptIn() throws Exception {
        SSLContext server = context(PKI.valid("srv"), PKI.ca());
        // no name check by default: this certificate carries 127.0.0.1 and localhost only
        handshake(server, context(PKI.valid("cli"), PKI.ca()), null).close();
        SSLContext strict = ScTls.context(PKI.valid("cli").cert(), PKI.valid("cli").key(), List.of(PKI.ca()), null,
                "hub.example.org");
        assertThatThrownBy(() -> handshake(server, strict, null)).isInstanceOf(SSLException.class);
        SSLContext matching = ScTls.context(PKI.valid("cli").cert(), PKI.valid("cli").key(), List.of(PKI.ca()), null,
                "localhost");
        handshake(server, matching, null).close();
    }

    @Test
    @Requirement("REQ-SC-034")
    void aMissingOrMalformedCredentialFailsClosed(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path junk = Files.writeString(tmp.resolve("junk.pem"), "not a certificate");
        TestPki.Identity ok = PKI.valid("srv");
        assertThatThrownBy(() -> ScTls.context(junk, ok.key(), List.of(PKI.ca()), null, null))
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> ScTls.context(ok.cert(), junk, List.of(PKI.ca()), null, null))
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> ScTls.context(ok.cert(), ok.key(), List.of(), null, null))
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> ScTls.context(tmp.resolve("absent.pem"), ok.key(), List.of(PKI.ca()), null, null))
                .isInstanceOf(IOException.class);
    }

    @Test
    @Requirement("REQ-SC-034")
    void aSec1EcPrivateKeyIsReadLikeAPkcs8One(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        TestPki.Identity id = PKI.valid("srv");
        // Rewrap the PKCS#8 key as SEC1 with the curve parameters, as openssl writes it.
        String pem = Files.readString(id.key());
        byte[] pkcs8 = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
        byte[] inner = innerEcPrivateKey(pkcs8);
        byte[] oid = {0x06, 0x08, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x03, 0x01, 0x07};
        byte[] sec1Body = concat(new byte[] {0x02, 0x01, 0x01}, privateOctets(inner),
                concat(new byte[] {(byte) 0xA0, (byte) oid.length}, oid));
        byte[] sec1 = concat(new byte[] {0x30, (byte) sec1Body.length}, sec1Body);
        Path sec1File = tmp.resolve("sec1.pem");
        // The key is generated by this test run; only the PEM header is a literal.
        Files.writeString(sec1File, "-----BEGIN EC PRIVATE KEY-----\n" // gitleaks:allow
                + Base64.getEncoder().encodeToString(sec1) + "\n-----END EC PRIVATE KEY-----\n", StandardCharsets.US_ASCII);
        assertThat(ScTls.context(id.cert(), sec1File, List.of(PKI.ca()), null, null)).isNotNull();
        assertThat(KeyStore.getDefaultType()).isNotNull();
    }

    /** The OCTET STRING content of a PKCS#8 EC key: the ECPrivateKey SEQUENCE. */
    private static byte[] innerEcPrivateKey(byte[] pkcs8) {
        int[] p = {0};
        p[0]++; // SEQUENCE
        skipLength(pkcs8, p);
        p[0] += 3; // version
        p[0]++; // algorithm SEQUENCE
        int alg = len(pkcs8, p);
        p[0] += alg;
        p[0]++; // OCTET STRING
        int n = len(pkcs8, p);
        byte[] out = new byte[n];
        System.arraycopy(pkcs8, p[0], out, 0, n);
        return out;
    }

    /** From an ECPrivateKey SEQUENCE: the privateKey OCTET STRING element (tag, length, 32 octets). */
    private static byte[] privateOctets(byte[] seq) {
        int[] p = {1};
        skipLength(seq, p);
        p[0] += 3; // version
        int start = p[0];
        p[0]++;
        int n = len(seq, p);
        byte[] out = new byte[p[0] - start + n];
        System.arraycopy(seq, start, out, 0, out.length);
        return out;
    }

    private static void skipLength(byte[] d, int[] p) {
        int b = d[p[0]++] & 0xFF;
        if (b >= 0x80) {
            p[0] += b & 0x7F;
        }
    }

    private static int len(byte[] d, int[] p) {
        int b = d[p[0]++] & 0xFF;
        if (b < 0x80) {
            return b;
        }
        int v = 0;
        for (int i = 0; i < (b & 0x7F); i++) {
            v = (v << 8) | (d[p[0]++] & 0xFF);
        }
        return v;
    }

    private static byte[] concat(byte[]... parts) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (byte[] b : parts) {
            o.writeBytes(b);
        }
        return o.toByteArray();
    }
}
