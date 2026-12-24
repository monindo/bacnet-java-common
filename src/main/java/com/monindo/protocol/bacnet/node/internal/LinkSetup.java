package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.transport.BipLink;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.transport.UdpTransport;
import com.monindo.protocol.bacnet.transport.sc.ScLink;
import com.monindo.protocol.bacnet.transport.sc.ScSettings;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Opens the links of a node: BACnet/IP, BACnet/IPv6 and BACnet/SC. It holds no state of an open link. */
final class LinkSetup {

    /** What an open link needs of its node. */
    interface Host {
        /** The role that answers for the node as a whole. */
        NodeRole primary();

        /** Whether DeviceCommunicationControl lets the node answer. */
        boolean answers();

        /** One UDP datagram, on a receive thread. */
        void onDatagram(byte[] data, int length, InetSocketAddress source);

        /** One BACnet/IPv6 datagram, on a receive thread. */
        void receive6(Bip6Link six, byte[] data, int length, InetSocketAddress source);

        /** One frame of a BACnet/SC link, on a receive thread. */
        void onFrame(byte[] data, int length, BACnetAddress source);

        /** The detail of a diagnostic event, with an anomaly report when the node makes them. */
        String reported(Kind kind, BACnetAddress peer, String detail, RuntimeException unexpected);
    }

    private final NodeSettings settings;
    private final ScheduledExecutorService scheduler;
    private final ThreadFactory threadFactory;
    private final ForeignRegistration foreign;
    private final Bbmd bbmd;
    private final BbmdSettings bbmdSettings6;
    private final BbmdTables tables6;
    private final Host host;

    LinkSetup(NodeSettings settings, ScheduledExecutorService scheduler, ThreadFactory threadFactory,
              ForeignRegistration foreign, Bbmd bbmd, BbmdSettings bbmdSettings6, BbmdTables tables6, Host host) {
        this.settings = settings;
        this.scheduler = scheduler;
        this.threadFactory = threadFactory;
        this.foreign = foreign;
        this.bbmd = bbmd;
        this.bbmdSettings6 = bbmdSettings6;
        this.tables6 = tables6;
        this.host = host;
    }

    Link openUdp() throws BACnetTransportException {
        try {
            UdpTransport udp = UdpTransport.open(settings.bind(), settings.network().port(), host::onDatagram,
                    new TransportEvents(), threadFactory);
            try {
                BipLink bip = new BipLink(udp, new InetSocketAddress(broadcastAddress(), settings.network().broadcastPort()));
                if (bbmd != null) {
                    return new BbmdLink(bip, bbmd);
                }
                return foreign == null ? bip : new ForeignDeviceLink(bip, foreign.bbmd());
            } catch (IOException | RuntimeException e) {
                udp.close();
                throw e;
            }
        } catch (IOException | RuntimeException e) {
            host.primary().openFailed();
            throw new BACnetTransportException("cannot bind UDP port " + settings.network().port(), e);
        }
    }

    Link openIp6() throws BACnetTransportException {
        try {
            int port = settings.network().port();
            Ip6Wire wire = new Ip6Wire(settings.multicast());
            Bip6Link six = new Bip6Link(wire, new Ip6Host(),
                    settings.identity() == null ? -1 : settings.identity().instance(),
                    foreign == null ? null : foreign.bbmd(), scheduler, settings.rates().maxRepliesPerSecond());
            if (tables6 != null) {
                six.bbmd(new Bbmd6(bbmdSettings6, tables6, wire,
                        (kind, peer, detail) -> host.primary().drop(kind, Bbmd.peer(peer), detail)));
            }
            wire.open(six, port);
            six.announce();
            return six;
        } catch (IOException | RuntimeException e) {
            host.primary().openFailed();
            throw new BACnetTransportException("cannot bind UDP port " + settings.network().port(), e);
        }
    }

    /** The sockets of a BACnet/IPv6 node. */
    private final class Ip6Wire implements Bip6Link.Wire {
        private final InetAddress group;
        private volatile UdpTransport udp;
        private volatile InetSocketAddress groupTarget;

        Ip6Wire(InetAddress group) {
            this.group = group;
        }

        void open(Bip6Link six, int port) throws IOException {
            // A datagram can arrive before openMulticast returns: the link's answers wait for this lock.
            synchronized (this) {
                udp = UdpTransport.openMulticast(settings.bind(), port, group,
                        (data, length, source) -> host.receive6(six, data, length, source), new TransportEvents(),
                        threadFactory);
                int target = NodeSettings.broadcastPort(-1, udp.localAddress().getPort());
                groupTarget = new InetSocketAddress(group, port == 0 ? BACnetAddress.DEFAULT_PORT : target);
            }
        }

        private synchronized UdpTransport udp() {
            return udp;
        }

        @Override
        public void send(byte[] datagram, InetSocketAddress destination) {
            try {
                udp().send(datagram, destination);
            } catch (IOException | RuntimeException e) {
                host.primary().networkError(Bbmd.peer(destination), "send failed: " + e.getClass().getSimpleName());
            }
        }

        @Override
        public void multicast(byte[] datagram) {
            send(datagram, groupTarget);
        }

        @Override
        public InetSocketAddress own() {
            return udp().localAddress();
        }

        @Override
        public void close() {
            UdpTransport u = udp;
            if (u != null) {
                u.close();
            }
        }
    }

    private final class Ip6Host implements Bip6Link.Host {
        @Override
        public void deliver(byte[] frame, InetSocketAddress source) {
            host.onDatagram(frame, frame.length, source);
        }

        @Override
        public void report(Kind kind, InetSocketAddress peer, String detail) {
            host.primary().drop(kind, Bbmd.peer(peer), detail);
        }

        @Override
        public void reportUnexpected(Kind kind, InetSocketAddress peer, String detail, RuntimeException e) {
            BACnetAddress p = Bbmd.peer(peer);
            host.primary().drop(kind, p, host.reported(kind, p, detail, e));
        }

        @Override
        public boolean answers() {
            return host.answers();
        }
    }

    private InetAddress broadcastAddress() throws IOException {
        if (settings.broadcast() != null) {
            return settings.broadcast();
        }
        InetAddress bind = settings.bind();
        if (bind != null && !bind.isAnyLocalAddress()) {
            InetAddress b = UdpTransport.broadcastAddressOf(bind);
            if (b != null) {
                return b;
            }
        }
        return InetAddress.getByAddress(new byte[] {(byte) 255, (byte) 255, (byte) 255, (byte) 255});
    }

    /**
     * BACnet/SC: reads the credentials (fail closed), starts the hub connector and waits for the first hub connection,
     * so that what follows can send. The connector keeps reconnecting afterwards.
     */
    Link openSecureConnect() throws BACnetTransportException {
        ScSettings sc;
        try {
            sc = ScSettings.from(settings.secureConnect());
        } catch (IOException | GeneralSecurityException e) {
            host.primary().openFailed();
            throw new BACnetTransportException("cannot use the BACnet/SC credentials: " + e.getMessage(), e);
        }
        return openSecureLink(sc, link -> { });
    }

    /**
     * Opens a BACnet/SC link with {@code sc}, runs {@code prepare} on it before it connects, and waits for the first
     * hub connection.
     */
    ScLink openSecureLink(ScSettings sc, LinkOpener.Preparation prepare) throws BACnetTransportException {
        SecureEvents events = new SecureEvents();
        ScLink secure = new ScLink(sc, host::onFrame, events, threadFactory, scheduler);
        try {
            prepare.accept(secure);
        } catch (BACnetTransportException | RuntimeException e) {
            secure.close();
            throw e;
        }
        secure.start();
        long deadline = System.nanoTime() + sc.connectWait().toNanos() * 2 + TimeUnit.SECONDS.toNanos(2);
        int attempts = sc.failoverHub() == null ? 1 : 2; // every configured hub has been tried once
        while (secure.hubStatus() == 0) {
            if (System.nanoTime() > deadline || events.lastFailure != null && events.failures.get() >= attempts) {
                String why = events.lastFailure;
                secure.close();
                host.primary().openFailed();
                throw new BACnetTransportException("no BACnet/SC hub connection"
                        + (why == null ? "" : ": " + why), null);
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                secure.close();
                throw new BACnetTransportException("interrupted while connecting to the BACnet/SC hub", e);
            }
        }
        return secure;
    }

    /** Link events on BACnet/SC: failures and hub status changes become diagnostics. */
    private final class SecureEvents implements ScLink.Events {
        volatile String lastFailure;
        final AtomicInteger failures = new AtomicInteger();

        @Override
        public void onFailure(int errorCode, String detail) {
            lastFailure = detail;
            failures.incrementAndGet();
            host.primary().networkError(null, "BACnet/SC: " + detail
                    + (errorCode >= 0 ? " (error " + errorCode + ")" : ""));
        }

        @Override
        public void onHubStatus(int status) {
            host.primary().stateChanged("BACnet/SC hub connection: "
                    + (status == 0 ? "none" : status == 1 ? "primary" : "failover"));
        }

        @Override
        public void onDropped(String why) {
            host.primary().datagramDropped();
        }
    }

    private final class TransportEvents implements UdpTransport.Events {
        @Override
        public void onOwnDatagramDropped() {
            host.primary().datagramDropped();
        }

        @Override
        public void onOversizeDatagramDropped(InetSocketAddress source) {
            host.primary().drop(Kind.MALFORMED_DATAGRAM, BACnetAddress.ip(source), "oversized datagram");
        }

        @Override
        public void onReceiveError(IOException e) {
            host.primary().networkError(null, "receive failed: " + e.getClass().getSimpleName());
        }
    }
}
