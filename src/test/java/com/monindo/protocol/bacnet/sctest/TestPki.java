package com.monindo.protocol.bacnet.sctest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Throw-away certificates for tests, made with the JDK's own {@code keytool} (P-256, as the BACnet/SC profile asks):
 * a CA, certificates signed by it, and the failing ones. Created lazily, once per JVM, in a temporary directory.
 */
public final class TestPki {

    /** A certificate and its private key as PEM files. */
    public record Identity(Path cert, Path key) {
    }

    private static final String PASS = "changeit";
    private static TestPki shared;

    private final Path dir;
    private final String keytool;
    private final Map<String, Identity> identities = new HashMap<>();
    private final Map<String, Path> authorities = new HashMap<>();

    private TestPki() throws IOException {
        dir = Files.createTempDirectory("bacnet-sc-pki");
        dir.toFile().deleteOnExit();
        keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    }

    /** The PKI shared by every test of the JVM. */
    public static synchronized TestPki shared() {
        try {
            if (shared == null) {
                shared = new TestPki();
            }
            return shared;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The certificate of the default CA (PEM). */
    public synchronized Path ca() {
        return authority("ca");
    }

    /** The certificate of a second CA that signed nothing the default CA trusts. */
    public synchronized Path otherCa() {
        return authority("other-ca");
    }

    /** A valid certificate for {@code name}, signed by the default CA, with SAN 127.0.0.1 and localhost. */
    public synchronized Identity valid(String name) {
        return identity(name, "ca", 365, "0d");
    }

    /** A certificate signed by the default CA that expired yesterday. */
    public synchronized Identity expired() {
        return identity("expired", "ca", 1, "-3d");
    }

    /** A valid certificate signed by the second CA. */
    public synchronized Identity signedByOtherCa() {
        return identity("foreign", "other-ca", 365, "0d");
    }

    /** A self-signed certificate. */
    public synchronized Identity selfSigned() {
        return identity("selfsigned", null, 365, "0d");
    }

    private Path authority(String alias) {
        return authorities.computeIfAbsent(alias, a -> {
            try {
                Path store = dir.resolve(a + ".p12");
                run("-genkeypair", "-alias", a, "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg",
                        "SHA256withECDSA", "-dname", "CN=" + a, "-ext", "bc:c", "-validity", "3650", "-keystore",
                        store.toString(), "-storetype", "PKCS12", "-storepass", PASS);
                Path pem = dir.resolve(a + ".pem");
                run("-exportcert", "-alias", a, "-keystore", store.toString(), "-storepass", PASS, "-rfc", "-file",
                        pem.toString());
                return pem;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private Identity identity(String name, String signer, int validityDays, String startOffset) {
        return identities.computeIfAbsent(name, n -> {
            try {
                Path store = dir.resolve(n + ".p12");
                String san = "san=ip:127.0.0.1,dns:localhost";
                run("-genkeypair", "-alias", n, "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg",
                        "SHA256withECDSA", "-dname", "CN=" + n, "-ext", san, "-validity",
                        Integer.toString(validityDays), "-keystore", store.toString(), "-storetype", "PKCS12",
                        "-storepass", PASS, "-startdate", startOffset.startsWith("-") ? startOffset : "+0d");
                Path pem = dir.resolve(n + ".pem");
                if (signer == null) {
                    run("-exportcert", "-alias", n, "-keystore", store.toString(), "-storepass", PASS, "-rfc",
                            "-file", pem.toString());
                } else {
                    authority(signer);
                    Path csr = dir.resolve(n + ".csr");
                    run("-certreq", "-alias", n, "-keystore", store.toString(), "-storepass", PASS, "-file",
                            csr.toString());
                    run("-gencert", "-alias", signer, "-keystore", dir.resolve(signer + ".p12").toString(),
                            "-storepass", PASS, "-infile", csr.toString(), "-outfile", pem.toString(), "-rfc",
                            "-validity", Integer.toString(validityDays), "-sigalg", "SHA256withECDSA", "-ext", san,
                            "-startdate", startOffset.startsWith("-") ? startOffset : "+0d");
                }
                KeyStore ks = KeyStore.getInstance("PKCS12");
                try (InputStream in = Files.newInputStream(store)) {
                    ks.load(in, PASS.toCharArray());
                }
                PrivateKey key = (PrivateKey) ks.getKey(n, PASS.toCharArray());
                Path keyPem = dir.resolve(n + ".key.pem");
                // The key is generated by this test run; only the PEM header is a literal.
                Files.writeString(keyPem, "-----BEGIN PRIVATE KEY-----\n" // gitleaks:allow
                        + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(key.getEncoded()) + "\n-----END PRIVATE KEY-----\n");
                return new Identity(pem, keyPem);
            } catch (IOException | java.security.GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private void run(String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(keytool, "-J-XX:TieredStopAtLevel=1", "-J-Xshare:auto"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        byte[] out = p.getInputStream().readAllBytes();
        try {
            if (!p.waitFor(60, TimeUnit.SECONDS) || p.exitValue() != 0) {
                throw new IOException("keytool failed: " + new String(out, StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }
}
