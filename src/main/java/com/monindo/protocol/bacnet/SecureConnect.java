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
 * The settings of a BACnet/SC node: the hub that it connects to, its operational credentials, its identity and its
 * timers. BACnet Secure Connect (BACnet/SC) carries BACnet over WebSocket connections that TLS protects.
 *
 * {@snippet class=JavadocSnippetsTest region=secure-connect}
 *
 * <p>The defaults are secure:
 * <ul>
 *   <li>TLS 1.3 only, with mutual authentication: each side shows a certificate.</li>
 *   <li>The node trusts only the CA certificates of {@link Builder#credentials credentials}, never the trust store of
 *       the platform.</li>
 *   <li>No check of the host name, as BACnet/SC specifies. {@link Builder#peerIdentity(String)} adds one.</li>
 *   <li>Heartbeat 60 s; reconnect after 10 s, then twice as long each time up to 600 s; connect and disconnect wait
 *       10 s; maximum BVLC message 1600 octets and NPDU 1497 octets.</li>
 *   <li>No direct connection: the node sends each message through its hub.</li>
 * </ul>
 *
 * <p>{@link Builder#build()} refuses a value outside the range that the standard makes each node support.
 *
 * <p>With {@link Builder#directConnectInitiate(boolean) direct connections}, the node asks the hub for the address of
 * a peer, then sends its unicast messages to that peer over a direct connection while the connection is up. The path
 * through the hub stays the fallback.
 *
 * <p>Instances are immutable and thread-safe.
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
     * Starts the settings of a node.
     *
     * @param primaryHub the URI of the primary hub: {@code wss://host[:port][/path]}
     * @param deviceUuid the UUID of the device (RFC 4122): make it once, store it, and never change it
     * @return a builder
     * @throws IllegalArgumentException if the URI is not a {@code wss} URI with a host
     */
    public static Builder builder(URI primaryHub, UUID deviceUuid) {
        return new Builder(primaryHub, deviceUuid);
    }

    /**
     * The URI of the primary hub.
     *
     * @return the {@code wss} URI
     */
    public URI primaryHub() {
        return primaryHub;
    }

    /**
     * The URI of the failover hub: the node uses it when the primary hub cannot be reached.
     *
     * @return the {@code wss} URI, or {@code null} if there is none
     */
    public URI failoverHub() {
        return failoverHub;
    }

    /**
     * The UUID of the device.
     *
     * @return the UUID
     */
    public UUID deviceUuid() {
        return deviceUuid;
    }

    /**
     * The fixed VMAC of the node.
     *
     * @return a copy of the VMAC, or {@code null} if the node makes a random VMAC (Random-48) when it starts
     */
    public byte[] vmac() {
        return vmac == null ? null : vmac.clone();
    }

    /**
     * The file of the operational certificate of the node.
     *
     * @return the PEM file
     */
    public Path certificate() {
        return certificate;
    }

    /**
     * The file of the private key of the operational certificate.
     *
     * @return the PEM file
     */
    public Path privateKey() {
        return privateKey;
    }

    /**
     * The files of the CA certificates that the node trusts to sign the certificates of its peers.
     *
     * @return the PEM files, at least one; an unmodifiable list
     */
    public List<Path> caCertificates() {
        return caCertificates;
    }

    /**
     * The file of the certificate revocation list.
     *
     * @return the CRL file, or {@code null} if there is none
     */
    public Path revocationList() {
        return revocationList;
    }

    /**
     * The name that the certificate of each peer must hold.
     *
     * @return the DNS name or IP address of the subject alternative name, or {@code null} for no check of the name
     */
    public String peerIdentity() {
        return peerIdentity;
    }

    /**
     * The first wait before the node connects again to a hub.
     *
     * @return the wait, 2 s to 300 s
     */
    public Duration minimumReconnect() {
        return minimumReconnect;
    }

    /**
     * The longest wait before the node connects again to a hub.
     *
     * @return the wait, 2 s to 600 s
     */
    public Duration maximumReconnect() {
        return maximumReconnect;
    }

    /**
     * How long the node waits for the answer to a Connect-Request.
     *
     * @return the time, 5 s to 300 s
     */
    public Duration connectWait() {
        return connectWait;
    }

    /**
     * How long the node waits for the answer to a Disconnect-Request.
     *
     * @return the time, 5 s to 300 s
     */
    public Duration disconnectWait() {
        return disconnectWait;
    }

    /**
     * How long a connection can stay without traffic before the node sends a heartbeat.
     *
     * @return the time, 3 s to 300 s
     */
    public Duration heartbeat() {
        return heartbeat;
    }

    /**
     * The longest BVLC message that the node receives.
     *
     * @return the length in octets, 1500 to 65535
     */
    public int maxBvlc() {
        return maxBvlc;
    }

    /**
     * The longest NPDU that the node receives.
     *
     * @return the length in octets, 1497 to 65535
     */
    public int maxNpdu() {
        return maxNpdu;
    }

    /**
     * Whether the node opens direct connections to its peers.
     *
     * @return {@code true} if it does; the default is {@code false}
     */
    public boolean directConnectInitiate() {
        return directInitiate;
    }

    /**
     * The largest number of direct connections that the node keeps open at a time.
     *
     * @return 0 to 64; the default is 8
     */
    public int maxDirectConnections() {
        return maxDirectConnections;
    }

    /**
     * How long a direct connection stays open without an NPDU in either direction.
     *
     * @return the time, 60 s to 24 h; the default is 600 s
     */
    public Duration directConnectIdleClose() {
        return directIdleClose;
    }

    /**
     * The URIs of direct connections that the application gave for some peers. The node tries them before the URIs
     * that a peer gives in an Address-Resolution-ACK.
     *
     * @return an unmodifiable map: the key is the VMAC of the peer as 12 lower-case hexadecimal digits
     */
    public Map<String, List<URI>> directPeers() {
        return directPeers;
    }

    /**
     * The builder of the settings. A method checks the format of its argument; {@link #build()} checks the ranges.
     * A builder is not thread-safe.
     */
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

        /**
         * Sets the failover hub: the node uses it when the primary hub cannot be reached. Default: none.
         *
         * @param uri the {@code wss} URI of the hub, or {@code null} for none
         * @return this builder
         * @throws IllegalArgumentException if the URI is not a {@code wss} URI with a host
         */
        public Builder failoverHub(URI uri) {
            this.failoverHub = uri == null ? null : checkUri(uri);
            return this;
        }

        /**
         * Sets a fixed VMAC. Default: a random VMAC (Random-48) that the node makes when it starts.
         *
         * @param vmac the VMAC, 6 octets, not all zero and not all ones; the builder keeps a copy
         * @return this builder
         * @throws IllegalArgumentException if the VMAC does not have 6 octets, or is all zero or all ones
         */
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

        /**
         * Sets the credentials of the node. They are required.
         *
         * @param certificate    the PEM file of the operational certificate
         * @param privateKey     the PEM file of its private key
         * @param caCertificates the PEM files of the CA certificates that sign the certificates of the peers: at least
         *                       one. The node trusts only these.
         * @return this builder
         */
        public Builder credentials(Path certificate, Path privateKey, List<Path> caCertificates) {
            this.certificate = Objects.requireNonNull(certificate, "certificate");
            this.privateKey = Objects.requireNonNull(privateKey, "privateKey");
            this.caCertificates = List.copyOf(caCertificates);
            return this;
        }

        /**
         * Sets a certificate revocation list. The node reads it from the file, and never from the network. Default:
         * none.
         *
         * @param crl the CRL file, or {@code null} for none
         * @return this builder
         */
        public Builder revocationList(Path crl) {
            this.revocationList = crl;
            return this;
        }

        /**
         * Adds a check of the name: the certificate of each peer must hold this name. Default: no check, as
         * BACnet/SC specifies.
         *
         * @param san a DNS name or an IP address, as a subject alternative name; {@code null} for no check
         * @return this builder
         */
        public Builder peerIdentity(String san) {
            this.peerIdentity = san;
            return this;
        }

        /**
         * Sets the first wait before the node connects again to a hub. Each next wait is twice as long, up to
         * {@link #maximumReconnect(Duration)}. Default 10 s.
         *
         * @param d the wait, 2 s to 300 s
         * @return this builder
         */
        public Builder minimumReconnect(Duration d) {
            this.minimumReconnect = d;
            return this;
        }

        /**
         * Sets the longest wait before the node connects again to a hub. Default 600 s.
         *
         * @param d the wait, 2 s to 600 s
         * @return this builder
         */
        public Builder maximumReconnect(Duration d) {
            this.maximumReconnect = d;
            return this;
        }

        /**
         * Sets how long the node waits for the answer to a Connect-Request. Default 10 s.
         *
         * @param d the time, 5 s to 300 s
         * @return this builder
         */
        public Builder connectWait(Duration d) {
            this.connectWait = d;
            return this;
        }

        /**
         * Sets how long the node waits for the answer to a Disconnect-Request. Default 10 s.
         *
         * @param d the time, 5 s to 300 s
         * @return this builder
         */
        public Builder disconnectWait(Duration d) {
            this.disconnectWait = d;
            return this;
        }

        /**
         * Sets how long a connection can stay without traffic before the node sends a heartbeat. Default 60 s.
         *
         * @param d the time, 3 s to 300 s
         * @return this builder
         */
        public Builder heartbeat(Duration d) {
            this.heartbeat = d;
            return this;
        }

        /**
         * Sets the longest BVLC message that the node receives. Default 1600.
         *
         * @param octets the length in octets, 1500 to 65535
         * @return this builder
         */
        public Builder maxBvlc(int octets) {
            this.maxBvlc = octets;
            return this;
        }

        /**
         * Sets the longest NPDU that the node receives. Default 1497.
         *
         * @param octets the length in octets, 1497 to 65535
         * @return this builder
         */
        public Builder maxNpdu(int octets) {
            this.maxNpdu = octets;
            return this;
        }

        /**
         * Lets the node open direct connections to its peers. After the first unicast message to a peer, the node
         * asks the hub for the address of the peer. If the peer accepts direct connections, the node connects to it.
         * Default: off.
         *
         * @param enable {@code true} to open direct connections
         * @return this builder
         */
        public Builder directConnectInitiate(boolean enable) {
            this.directInitiate = enable;
            return this;
        }

        /**
         * Sets the largest number of direct connections that the node keeps open at a time. Default 8.
         *
         * @param count 0 to 64; 0 opens none
         * @return this builder
         */
        public Builder maxDirectConnections(int count) {
            this.maxDirectConnections = count;
            return this;
        }

        /**
         * Sets how long a direct connection stays open without an NPDU in either direction. Default 600 s.
         *
         * @param idle the time, 60 s to 24 h
         * @return this builder
         */
        public Builder directConnectIdleClose(Duration idle) {
            this.directIdleClose = idle;
            return this;
        }

        /**
         * Gives the URIs of the direct connections of one peer. The node tries them in order, before the URIs that
         * the peer gives. Another call for the same VMAC replaces them.
         *
         * @param peerVmac the VMAC of the peer, 6 octets
         * @param wssUris  the {@code wss} URIs of the peer, 1 to 8
         * @return this builder
         * @throws IllegalArgumentException if the VMAC or a URI is not valid, if there are 0 or more than 8 URIs, or
         *                                  if the builder already has 64 peers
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

        /**
         * Makes the settings.
         *
         * @return the settings
         * @throws NullPointerException     if {@link #credentials credentials} were not set
         * @throws IllegalArgumentException if there is no CA certificate, or if a value is out of range
         */
        public SecureConnect build() {
            return new SecureConnect(this);
        }
    }
}
