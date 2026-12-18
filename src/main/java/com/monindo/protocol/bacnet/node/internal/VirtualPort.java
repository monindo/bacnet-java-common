package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.link.DataLink;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.Link;
import java.io.IOException;
import java.util.Arrays;

/**
 * The link of a virtual node: its station on a {@link DefaultVirtualNetwork}. The BACnet/IP frame that the node builds
 * loses its BVLC header on the way out and gets one again on the way in (Original-Unicast or Original-Broadcast), as
 * on an application's data link.
 */
final class VirtualPort implements Link {

    private static final int BVLC_HEADER = 4;

    private final DefaultVirtualNetwork network;
    private final DefaultVirtualNetwork.Station station;

    private VirtualPort(DefaultVirtualNetwork network, DefaultVirtualNetwork.Station station) {
        this.network = network;
        this.station = station;
    }

    /** Puts {@code node} on {@code network} with {@code mac}. */
    static VirtualPort open(DefaultVirtualNetwork network, byte[] mac, int instance, DefaultBACnetNode node)
            throws IOException {
        DefaultVirtualNetwork.Station s = network.attach(mac, instance, (npdu, source, broadcast) -> {
            byte[] datagram = BvlcCodec.wrap(broadcast ? Bvlc.ORIGINAL_BROADCAST_NPDU : Bvlc.ORIGINAL_UNICAST_NPDU,
                    npdu);
            try {
                node.onFrame(datagram, datagram.length, BACnetAddress.link(source));
            } finally {
                Arrays.fill(datagram, (byte) 0);
            }
        });
        return new VirtualPort(network, s);
    }

    DefaultVirtualNetwork network() {
        return network;
    }

    byte[] mac() {
        return station.mac();
    }

    @Override
    public void send(byte[] datagram, BACnetAddress destination) throws IOException {
        byte[] mac = destination.linkMac();
        if (mac == null) {
            throw new IOException("not an address on the virtual network: " + destination);
        }
        check(datagram, Bvlc.ORIGINAL_UNICAST_NPDU);
        // a device behind the router: the NPDU already names it, the frame goes to the router's MAC
        network.unicast(station, mac, datagram, BVLC_HEADER, datagram.length - BVLC_HEADER);
    }

    @Override
    public void broadcast(byte[] datagram) throws IOException {
        check(datagram, Bvlc.ORIGINAL_BROADCAST_NPDU);
        network.broadcast(station, datagram, BVLC_HEADER, datagram.length - BVLC_HEADER,
                Router.whoIsRange(datagram, BVLC_HEADER, datagram.length - BVLC_HEADER));
    }

    private static void check(byte[] datagram, int function) throws IOException {
        if (datagram.length <= BVLC_HEADER || (datagram[0] & 0xFF) != Bvlc.TYPE_BIP
                || (datagram[1] & 0xFF) != function) {
            throw new IOException("this frame has no equivalent on a virtual network");
        }
        if (datagram.length - BVLC_HEADER > DataLink.MAX_NPDU_LENGTH) {
            throw new IOException("NPDU longer than " + DataLink.MAX_NPDU_LENGTH + " octets");
        }
    }

    @Override
    public void close() {
        network.detach(station);
    }
}
