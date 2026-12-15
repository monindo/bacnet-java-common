package com.monindo.protocol.bacnet.transport.sc;

import com.monindo.protocol.bacnet.SecureConnect;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.SSLContext;

/**
 * What the connector runs on: the public {@link SecureConnect} resolved into an SSL context, plus the raw timers (tests
 * in this package build it directly with short timers, which {@link SecureConnect} refuses).
 */
public record ScSettings(URI primaryHub, URI failoverHub, UUID deviceUuid, byte[] fixedVmac, SSLContext tls,
                         Duration minimumReconnect, Duration maximumReconnect, Duration connectWait,
                         Duration disconnectWait, Duration heartbeat, int maxBvlc, int maxNpdu, Direct direct) {

    /**
     * The direct-connection settings (Annex AB.4). {@code acceptUris} is {@code null} when the node does not accept
     * direct connections, and otherwise the URIs it returns in an Address-Resolution-ACK (possibly none).
     */
    public record Direct(boolean initiate, int maxInitiated, Duration idleClose, Map<String, List<URI>> peers,
                         List<URI> acceptUris, int maxAccepted) {
        /** No direct connections at all: what a hub-only node runs on. */
        public static final Direct NONE = new Direct(false, 0, Duration.ofSeconds(600), Map.of(), null, 0);

        public Direct {
            peers = Map.copyOf(peers);
            acceptUris = acceptUris == null ? null : List.copyOf(acceptUris);
        }

        /** {@code true} when the node accepts direct connections. */
        public boolean accepts() {
            return acceptUris != null;
        }

        /** These settings, accepting direct connections: the URIs to advertise and the most connections at a time. */
        public Direct accepting(List<URI> uris, int maxConnections) {
            return new Direct(initiate, maxInitiated, idleClose, peers, uris, maxConnections);
        }
    }

    /** Settings without direct connections. */
    public ScSettings(URI primaryHub, URI failoverHub, UUID deviceUuid, byte[] fixedVmac, SSLContext tls,
                      Duration minimumReconnect, Duration maximumReconnect, Duration connectWait,
                      Duration disconnectWait, Duration heartbeat, int maxBvlc, int maxNpdu) {
        this(primaryHub, failoverHub, deviceUuid, fixedVmac, tls, minimumReconnect, maximumReconnect, connectWait,
                disconnectWait, heartbeat, maxBvlc, maxNpdu, Direct.NONE);
    }

    public ScSettings {
        fixedVmac = fixedVmac == null ? null : fixedVmac.clone();
        java.util.Objects.requireNonNull(direct, "direct");
    }

    /** These settings, accepting direct connections (the server calls this before it opens the link). */
    public ScSettings withDirectAccept(List<URI> uris, int maxConnections) {
        return new ScSettings(primaryHub, failoverHub, deviceUuid, fixedVmac, tls, minimumReconnect, maximumReconnect,
                connectWait, disconnectWait, heartbeat, maxBvlc, maxNpdu, direct.accepting(uris, maxConnections));
    }

    /** The fixed VMAC (a copy), or {@code null} for a Random-48 VMAC. */
    @Override
    public byte[] fixedVmac() {
        return fixedVmac == null ? null : fixedVmac.clone();
    }

    /** Reads the credential files and builds the TLS context (fails closed on any problem). */
    public static ScSettings from(SecureConnect s) throws java.io.IOException, java.security.GeneralSecurityException {
        SSLContext tls = ScTls.context(s.certificate(), s.privateKey(), s.caCertificates(), s.revocationList(),
                s.peerIdentity());
        Direct direct = new Direct(s.directConnectInitiate(), s.maxDirectConnections(), s.directConnectIdleClose(),
                s.directPeers(), null, 0);
        return new ScSettings(s.primaryHub(), s.failoverHub(), s.deviceUuid(), s.vmac(), tls, s.minimumReconnect(),
                s.maximumReconnect(), s.connectWait(), s.disconnectWait(), s.heartbeat(), s.maxBvlc(), s.maxNpdu(),
                direct);
    }
}
