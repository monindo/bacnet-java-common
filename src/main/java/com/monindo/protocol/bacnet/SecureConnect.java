package com.monindo.protocol.bacnet;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Settings of a BACnet/SC node (Annex AB): the hub it connects to, its operational credentials, its identity and the
 * connection timers. Immutable; build with {@link #builder(URI, UUID)}.
 *
 * <p>Secure defaults: TLS 1.3 only with mutual authentication, the trust anchor is the configured CA
 * certificates only (never the platform trust store), no host-name check, heartbeat 60 s, reconnect 10 s doubling to
 * 600 s, connect and disconnect wait 10 s, maximum BVLC 1600 and NPDU 1497. A configured value outside the range the
 * standard requires an implementation to support is refused.
 *
 * <p>Direct connections (Annex AB.4) are off by default: a node that does not call {@link Builder#directConnectInitiate}
 * only ever talks through its hub. With initiating enabled it resolves the address of a peer through the hub and then
 * sends unicast messages for that peer over a direct connection while one is up; the hub path is always the fallback.
 */
public final class SecureConnect {

    private final URI primaryHub;
    private final URI failoverHub;
    private final UUID deviceUuid;
    private final byte[] vmac;
    private final Path certificate;
    private final Path privateKey;
    private final List<Path> caCertificates;
    private final Path revocationList;
    private final String peerIdentity;
    private final Duration minimumReconnect;
    private final Duration maximumReconnect;
    private final Duration connectWait;
    private final Duration disconnectWait;
    private final Duration heartbeat;
    private final int maxBvlc;
    private final int maxNpdu;
    private final boolean directInitiate;
    private final int maxDirectConnections;
    private final Duration directIdleClose;
    private final Map<String, List<URI>> directPeers;

    /** Direct connections a node initiates: default, and the largest value accepted. */
    static final int DEFAULT_DIRECT_CONNECTIONS = 8;
    static final int MAX_DIRECT_CONNECTIONS = 64;
    /** Configured direct peers, and the URIs of one peer. */
    static final int MAX_DIRECT_PEERS = 64;
    static final int MAX_DIRECT_PEER_URIS = 8;

    private SecureConnect(Builder b) {
        this.primaryHub = b.primaryHub;
        this.failoverHub = b.failoverHub;
        this.deviceUuid = b.deviceUuid;
        this.vmac = b.vmac == null ? null : b.vmac.clone();
        this.certificate = Objects.requireNonNull(b.certificate, "certificate");
        this.privateKey = Objects.requireNonNull(b.privateKey, "privateKey");
        if (b.caCertificates.isEmpty()) {
            throw new IllegalArgumentException("at least one CA certificate is required");
        }
        this.caCertificates = List.copyOf(b.caCertificates);
        this.revocationList = b.revocationList;
        this.peerIdentity = b.peerIdentity;
        this.minimumReconnect = range("minimum reconnect time", b.minimumReconnect, 2, 300);
        this.maximumReconnect = range("maximum reconnect time", b.maximumReconnect, 2, 600);
        this.connectWait = range("connect wait timeout", b.connectWait, 5, 300);
        this.disconnectWait = range("disconnect wait timeout", b.disconnectWait, 5, 300);
        this.heartbeat = range("heartbeat timeout", b.heartbeat, 3, 300);
        if (b.maxBvlc < 1500 || b.maxBvlc > 0xFFFF || b.maxNpdu < 1497 || b.maxNpdu > 0xFFFF) {
            throw new IllegalArgumentException("maximum BVLC must be 1500..65535 and NPDU 1497..65535");
        }
        this.maxBvlc = b.maxBvlc;
        this.maxNpdu = b.maxNpdu;
        this.directInitiate = b.directInitiate;
        if (b.maxDirectConnections < 0 || b.maxDirectConnections > MAX_DIRECT_CONNECTIONS) {
            throw new IllegalArgumentException("maximum direct connections must be 0.." + MAX_DIRECT_CONNECTIONS + ": "
                    + b.maxDirectConnections);
        }
        this.maxDirectConnections = b.maxDirectConnections;
        this.directIdleClose = range("direct connection idle time", b.directIdleClose, 60, 86_400);
        Map<String, List<URI>> peers = new LinkedHashMap<>();
        b.directPeers.forEach((k, v) -> peers.put(k, List.copyOf(v)));
        this.directPeers = Map.copyOf(peers);
    }

    private static Duration range(String what, Duration d, int minSeconds, int maxSeconds) {
        Objects.requireNonNull(d, what);
        if (d.compareTo(Duration.ofSeconds(minSeconds)) < 0 || d.compareTo(Duration.ofSeconds(maxSeconds)) > 0) {
            throw new IllegalArgumentException(what + " must be " + minSeconds + ".." + maxSeconds + " s: " + d);
        }
        return d;
    }

    /**
     * Starts the settings.
     *
     * @param primaryHub the primary hub URI; only {@code wss://} is accepted
     * @param deviceUuid the device UUID (RFC 4122): generated once, stored, never changed
     */
    public static Builder builder(URI primaryHub, UUID deviceUuid) {
        return new Builder(primaryHub, deviceUuid);
    }

    public URI primaryHub() {
        return primaryHub;
    }

    /** The failover hub URI, or {@code null}. */
    public URI failoverHub() {
        return failoverHub;
    }

    public UUID deviceUuid() {
        return deviceUuid;
    }

    /** The fixed VMAC (a copy), or {@code null} for a Random-48 VMAC. */
    public byte[] vmac() {
        return vmac == null ? null : vmac.clone();
    }

    public Path certificate() {
        return certificate;
    }

    public Path privateKey() {
        return privateKey;
    }

    public List<Path> caCertificates() {
        return caCertificates;
    }

    /** The CRL file, or {@code null}. */
    public Path revocationList() {
        return revocationList;
    }

    /** The SAN every peer certificate must carry, or {@code null} (no name check). */
    public String peerIdentity() {
        return peerIdentity;
    }

    public Duration minimumReconnect() {
        return minimumReconnect;
    }

    public Duration maximumReconnect() {
        return maximumReconnect;
    }

    public Duration connectWait() {
        return connectWait;
    }

    public Duration disconnectWait() {
        return disconnectWait;
    }

    public Duration heartbeat() {
        return heartbeat;
    }

    public int maxBvlc() {
        return maxBvlc;
    }

    public int maxNpdu() {
        return maxNpdu;
    }

    /** {@code true}: the node resolves peers and opens direct connections to them (default {@code false}). */
    public boolean directConnectInitiate() {
        return directInitiate;
    }

    /** The most direct connections the node opens at a time (default 8; 0 opens none). */
    public int maxDirectConnections() {
        return maxDirectConnections;
    }

    /** A direct connection with no NPDU in either direction for this long is closed (default 600 s). */
    public Duration directConnectIdleClose() {
        return directIdleClose;
    }

    /**
     * The configured direct-connection URIs per peer, keyed by the peer's VMAC as 12 lower-case hexadecimal digits.
     * They take precedence over the URIs a peer returns in an Address-Resolution-ACK.
     */
    public Map<String, List<URI>> directPeers() {
        return directPeers;
    }

    /** Builder for {@link SecureConnect}. */
    public static final class Builder {
        private final URI primaryHub;
        private final UUID deviceUuid;
        private URI failoverHub;
        private byte[] vmac;
        private Path certificate;
        private Path privateKey;
        private List<Path> caCertificates = List.of();
        private Path revocationList;
        private String peerIdentity;
        private Duration minimumReconnect = Duration.ofSeconds(10);
        private Duration maximumReconnect = Duration.ofSeconds(600);
        private Duration connectWait = Duration.ofSeconds(10);
        private Duration disconnectWait = Duration.ofSeconds(10);
        private Duration heartbeat = Duration.ofSeconds(60);
        private int maxBvlc = 1600;
        private int maxNpdu = 1497;
        private boolean directInitiate;
        private int maxDirectConnections = DEFAULT_DIRECT_CONNECTIONS;
        private Duration directIdleClose = Duration.ofSeconds(600);
        private final Map<String, List<URI>> directPeers = new LinkedHashMap<>();

        private Builder(URI primaryHub, UUID deviceUuid) {
            this.primaryHub = checkUri(primaryHub);
            this.deviceUuid = Objects.requireNonNull(deviceUuid, "deviceUuid");
        }

        private static URI checkUri(URI u) {
            Objects.requireNonNull(u, "hub URI");
            if (!com.monindo.protocol.bacnet.transport.sc.Ascii.equalsIgnoreCase("wss", String.valueOf(u.getScheme())) || u.getHost() == null) {
                throw new IllegalArgumentException("a hub URI must be wss://host[:port][/path]: " + u);
            }
            return u;
        }

        /** The failover hub URI (optional). */
        public Builder failoverHub(URI uri) {
            this.failoverHub = uri == null ? null : checkUri(uri);
            return this;
        }

        /** A fixed VMAC (6 octets, not all zero or all one); by default a Random-48 VMAC is drawn. */
        public Builder vmac(byte[] vmac) {
            checkVmac(vmac);
            this.vmac = vmac.clone();
            return this;
        }

        private static void checkVmac(byte[] vmac) {
            Objects.requireNonNull(vmac, "vmac");
            if (vmac.length != 6) {
                throw new IllegalArgumentException("a VMAC has 6 octets");
            }
            boolean zero = true;
            boolean ones = true;
            for (byte b : vmac) {
                zero &= b == 0;
                ones &= b == (byte) 0xFF;
            }
            if (zero || ones) {
                throw new IllegalArgumentException("000000000000 and ffffffffffff are not device VMACs");
            }
        }

        /** The operational certificate, its private key (PEM) and the CA certificates accepted as signers (PEM). */
        public Builder credentials(Path certificate, Path privateKey, List<Path> caCertificates) {
            this.certificate = Objects.requireNonNull(certificate, "certificate");
            this.privateKey = Objects.requireNonNull(privateKey, "privateKey");
            this.caCertificates = List.copyOf(caCertificates);
            return this;
        }

        /** A CRL file applied to peer certificates (no network fetch). */
        public Builder revocationList(Path crl) {
            this.revocationList = crl;
            return this;
        }

        /** Opt-in: every peer certificate must carry this DNS name or IP address as a SAN. */
        public Builder peerIdentity(String san) {
            this.peerIdentity = san;
            return this;
        }

        public Builder minimumReconnect(Duration d) {
            this.minimumReconnect = d;
            return this;
        }

        public Builder maximumReconnect(Duration d) {
            this.maximumReconnect = d;
            return this;
        }

        public Builder connectWait(Duration d) {
            this.connectWait = d;
            return this;
        }

        public Builder disconnectWait(Duration d) {
            this.disconnectWait = d;
            return this;
        }

        public Builder heartbeat(Duration d) {
            this.heartbeat = d;
            return this;
        }

        public Builder maxBvlc(int octets) {
            this.maxBvlc = octets;
            return this;
        }

        public Builder maxNpdu(int octets) {
            this.maxNpdu = octets;
            return this;
        }

        /**
         * Lets the node open direct connections to its peers (Annex AB.4): after the first unicast to a peer it asks the
         * hub for the peer's address and, when the peer accepts direct connections, connects to it. Default off.
         */
        public Builder directConnectInitiate(boolean enable) {
            this.directInitiate = enable;
            return this;
        }

        /** The most direct connections open at a time, 0..64 (default 8; 0 disables opening them). */
        public Builder maxDirectConnections(int count) {
            this.maxDirectConnections = count;
            return this;
        }

        /** Closes a direct connection with no NPDU for this long, 60 s to 24 h (default 600 s). */
        public Builder directConnectIdleClose(Duration idle) {
            this.directIdleClose = idle;
            return this;
        }

        /**
         * The {@code wss://} URIs of the direct-connection listener of the peer with this VMAC, tried in order before
         * any URI the peer returns itself. At most 64 peers and 8 URIs each; another call for the same VMAC replaces it.
         */
        public Builder directPeer(byte[] peerVmac, List<URI> wssUris) {
            checkVmac(peerVmac);
            Objects.requireNonNull(wssUris, "wssUris");
            if (wssUris.isEmpty() || wssUris.size() > MAX_DIRECT_PEER_URIS) {
                throw new IllegalArgumentException("a direct peer has 1.." + MAX_DIRECT_PEER_URIS + " URIs");
            }
            for (URI u : wssUris) {
                checkUri(u);
            }
            String key = HexFormat.of().formatHex(peerVmac);
            if (!directPeers.containsKey(key) && directPeers.size() >= MAX_DIRECT_PEERS) {
                throw new IllegalArgumentException("at most " + MAX_DIRECT_PEERS + " direct peers");
            }
            directPeers.put(key, List.copyOf(wssUris));
            return this;
        }

        public SecureConnect build() {
            return new SecureConnect(this);
        }
    }
}
