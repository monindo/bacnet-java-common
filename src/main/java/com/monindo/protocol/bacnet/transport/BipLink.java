package com.monindo.protocol.bacnet.transport;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.util.Objects;

/** An {@link IpLink} over a {@link UdpTransport}: unicasts go to the peer's socket address, broadcasts to one target. */
public final class BipLink implements IpLink {

    private final UdpTransport transport;
    private final InetSocketAddress broadcastTarget;

    public BipLink(UdpTransport transport, InetSocketAddress broadcastTarget) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.broadcastTarget = Objects.requireNonNull(broadcastTarget, "broadcastTarget");
    }

    @Override
    public void send(byte[] datagram, BACnetAddress destination) throws IOException {
        InetSocketAddress to = destination.socketAddress();
        if (to == null || !(to.getAddress() instanceof Inet4Address)) {
            throw new IOException("not a BACnet/IP address: " + destination);
        }
        transport.send(datagram, to);
    }

    @Override
    public void broadcast(byte[] datagram) throws IOException {
        transport.send(datagram, broadcastTarget);
    }

    @Override
    public InetSocketAddress localAddress() {
        return transport.localAddress();
    }

    @Override
    public void close() {
        transport.close();
    }
}
