package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticListener;
import com.monindo.protocol.bacnet.tsm.TsmLimits;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;

/**
 * Validated configuration of a node. Nullable: {@code bindAddress} (every interface), {@code broadcastAddress}
 * (derived), {@code secureConnect} (BACnet/IP), {@code identity} (no Device), the executors, the thread factory
 * (daemon threads named {@code threadPrefix}) and the listener. {@code anomalyReports}: log a report of each frame
 * dropped as malformed ({@code AnomalyReports}). Addresses are IP literals ({@link #literal}). An IPv6
 * {@code bindAddress} makes a BACnet/IPv6 node; its {@code broadcastAddress} is then the multicast group.
 */
public record NodeSettings(String bindAddress, int port, String broadcastAddress, int broadcastPort,
                           SecureConnect secureConnect, DeviceIdentity identity, Duration apduTimeout, int retries,
                           Duration segmentTimeout, TsmLimits tsmLimits, int maxRepliesPerSecond, int maxIAmPerSecond,
                           int maxDiagnosticEventsPerSecond, Executor callbackExecutor,
                           ScheduledExecutorService scheduler, ThreadFactory threadFactory,
                           DiagnosticListener diagnosticListener, String threadPrefix, boolean anomalyReports) {

    /** As the canonical constructor, without anomaly reports. */
    public NodeSettings(String bindAddress, int port, String broadcastAddress, int broadcastPort,
                        SecureConnect secureConnect, DeviceIdentity identity, Duration apduTimeout, int retries,
                        Duration segmentTimeout, TsmLimits tsmLimits, int maxRepliesPerSecond, int maxIAmPerSecond,
                        int maxDiagnosticEventsPerSecond, Executor callbackExecutor,
                        ScheduledExecutorService scheduler, ThreadFactory threadFactory,
                        DiagnosticListener diagnosticListener, String threadPrefix) {
        this(bindAddress, port, broadcastAddress, broadcastPort, secureConnect, identity, apduTimeout, retries,
                segmentTimeout, tsmLimits, maxRepliesPerSecond, maxIAmPerSecond, maxDiagnosticEventsPerSecond,
                callbackExecutor, scheduler, threadFactory, diagnosticListener, threadPrefix, false);
    }

    /** The IP literal of {@code address}, or {@code null}. */
    public static String literal(InetAddress address) {
        return address == null ? null : address.getHostAddress();
    }

    /** The multicast group of a BACnet/IPv6 node that does not set one: link-local FF02::BAC0. */
    public static final String DEFAULT_MULTICAST_GROUP = "ff02::bac0";

    /** Whether the node is on BACnet/IPv6. */
    public boolean ipv6() {
        return bind() instanceof Inet6Address;
    }

    public InetAddress bind() {
        return address(bindAddress);
    }

    public InetAddress broadcast() {
        return address(broadcastAddress);
    }

    private static InetAddress address(String literal) {
        if (literal == null) {
            return null;
        }
        try {
            return InetAddress.getByName(literal); // a literal: no resolution
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The broadcast destination port: {@code configured} when set, else the local port, else 47808. */
    public static int broadcastPort(int configured, int localPort) {
        if (configured > 0) {
            return configured;
        }
        return localPort == 0 ? BACnetAddress.DEFAULT_PORT : localPort;
    }
}
