package com.monindo.protocol.bacnet.transport.sc;

import com.monindo.protocol.bacnet.ErrorCode;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;

/**
 * The initiating peer's connection set-up, shared by hub connections and direct connections (Annex
 * AB.5.2 and AB.4): TCP, TLS 1.3 with mutual authentication, the WebSocket upgrade with
 * the given sub-protocol, and the Connect-Request / Connect-Accept exchange bounded by the connect wait.
 */
final class ScDial {

    /** An established, not yet reading connection and what the peer said in its Connect-Accept. */
    record Opened(SSLSocket socket, WsConnection ws, ScCodec.Connect peer) {
    }

    private ScDial() {
    }

    /**
     * Connects to {@code uri}.
     *
     * @param onSocket called with the socket as soon as it exists and with {@code null} when the attempt ends, so that
     *                 the owner can abort an attempt in progress
     * @param closed   polled after the socket exists: a closed owner ends the attempt
     * @throws ScTransportException with the error code {@code NODE_DUPLICATE_VMAC} when the peer refuses the VMAC
     */
    static Opened open(ScSettings settings, URI uri, String subprotocol, byte[] vmac, int messageId,
                       Consumer<SSLSocket> onSocket, BooleanSupplier closed) throws IOException {
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path += "?" + uri.getRawQuery();
        }
        int wait = (int) Math.min(Integer.MAX_VALUE, settings.connectWait().toMillis());
        SSLSocket s = newSocket(settings);
        onSocket.accept(s);
        try {
            if (closed.getAsBoolean()) {
                throw new IOException("the connector is closed");
            }
            s.setSSLParameters(ScTls.parameters(host, true));
            s.setUseClientMode(true);
            try {
                s.connect(new InetSocketAddress(host, port), wait);
                s.setTcpNoDelay(true);
            } catch (UnknownHostException e) {
                // no host and no cause: the URI of a direct connection is peer-supplied (SEC-ERR-002)
                throw new ScTransportException(code(ErrorCode.DNS_NAME_RESOLUTION_FAILED), "cannot resolve the host");
            } catch (SocketTimeoutException e) {
                throw new ScTransportException(code(ErrorCode.TCP_CONNECT_TIMEOUT), "TCP connect timeout", e);
            } catch (ConnectException e) {
                throw new ScTransportException(code(ErrorCode.TCP_CONNECTION_REFUSED), "TCP connection refused", e);
            } catch (SSLException e) {
                throw e;
            } catch (IOException e) {
                throw new ScTransportException(code(ErrorCode.TCP_ERROR), "TCP error: " + ScErrors.describe(e), e);
            }
            s.setSoTimeout(wait);
            try {
                s.startHandshake();
            } catch (SSLException e) {
                throw new ScTransportException(tlsCode(e), "TLS handshake failed: " + ScErrors.describe(e), e);
            }
            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 8192);
            WsHandshake.client(in, s.getOutputStream(), port == 443 ? host : host + ":" + port, path, subprotocol);
            WsConnection w = new WsConnection(in, s.getOutputStream(), true, settings.maxBvlc());
            ScCodec.Connect self = new ScCodec.Connect(vmac, uuidBytes(settings.deviceUuid()), settings.maxBvlc(),
                    settings.maxNpdu());
            w.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.CONNECT_REQUEST, messageId, null, null,
                    self.encode())));
            ScCodec.Connect peer = awaitAccept(w);
            s.setSoTimeout(0);
            return new Opened(s, w, peer);
        } catch (IOException | RuntimeException e) {
            closeQuietly(s);
            throw e;
        } finally {
            onSocket.accept(null);
        }
    }

    /** AWAITING_ACCEPT, bounded by the connect wait through the socket timeout. */
    private static ScCodec.Connect awaitAccept(WsConnection w) throws IOException {
        while (true) {
            byte[] frame;
            try {
                frame = w.receive();
            } catch (SocketTimeoutException e) {
                throw new ScTransportException(-1, "connect wait timeout", e);
            } catch (WsClosedException e) {
                throw new ScTransportException(-1, "closed during the connect handshake", e);
            }
            ScMessage m;
            try {
                m = ScCodec.decode(frame);
            } catch (ScCodecException e) {
                continue;
            }
            if (m.function() == ScMessage.CONNECT_ACCEPT) {
                return ScCodec.connect(m);
            }
            if (m.function() == ScMessage.BVLC_RESULT) {
                ScCodec.Result r = ScCodec.result(m);
                if (r.nak() && r.resultFor() == ScMessage.CONNECT_REQUEST) {
                    if (r.errorCode() == code(ErrorCode.NODE_DUPLICATE_VMAC)) {
                        throw new ScTransportException(r.errorCode(), "Connect-Request refused: duplicate VMAC");
                    }
                    // the peer's error details are not echoed (SEC-ERR-002)
                    throw new ScTransportException(r.errorCode(), "Connect-Request refused: error " + r.errorCode());
                }
            }
        }
    }

    private static SSLSocket newSocket(ScSettings settings) throws IOException {
        if (settings.tls().getSocketFactory().createSocket() instanceof SSLSocket s) {
            return s;
        }
        throw new ScTransportException(code(ErrorCode.TLS_ERROR), "the TLS context does not make SSL sockets");
    }

    static byte[] uuidBytes(UUID uuid) {
        ByteBuffer b = ByteBuffer.allocate(16);
        b.putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits());
        return b.array();
    }

    static int code(ErrorCode c) {
        return (int) c.value();
    }

    static int tlsCode(SSLException e) {
        Throwable t = e;
        while (t != null) {
            if (t instanceof java.security.cert.CertificateExpiredException
                    || t instanceof java.security.cert.CertificateNotYetValidException) {
                return code(ErrorCode.TLS_SERVER_CERTIFICATE_EXPIRED);
            }
            if (t instanceof ScCertificateException c && c.revoked()) {
                return code(ErrorCode.TLS_SERVER_CERTIFICATE_REVOKED);
            }
            if (t instanceof java.security.cert.CertificateException) {
                return code(ErrorCode.TLS_SERVER_CERTIFICATE_ERROR);
            }
            t = t.getCause();
        }
        String m = String.valueOf(e.getMessage());
        if (e instanceof SSLHandshakeException && (m.contains("bad_certificate") || m.contains("unknown_ca")
                || m.contains("certificate_unknown") || m.contains("certificate_required"))) {
            return code(ErrorCode.TLS_CLIENT_AUTHENTICATION_FAILED);
        }
        return code(ErrorCode.TLS_ERROR);
    }

    static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException e) {
                // already closed
            }
        }
    }
}
