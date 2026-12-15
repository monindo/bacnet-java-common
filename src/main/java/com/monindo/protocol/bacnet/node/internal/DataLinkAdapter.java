package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.link.DataLink;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.Link;
import java.io.IOException;
import java.util.Arrays;

/**
 * An application's {@link DataLink} seen as a node {@link Link}: the BACnet/IP frame the node builds loses its BVLC
 * header on the way out and gets one on the way in. Delivery is serialised and bounded; buffers are overwritten.
 */
final class DataLinkAdapter implements Link {

    private static final int BVLC_HEADER = 4;

    private final DataLink link;
    private final DefaultBACnetNode node;
    /** One NPDU at a time, as on the node's own links. */
    private final Object delivery = new Object();
    private volatile boolean closed;

    private DataLinkAdapter(DataLink link, DefaultBACnetNode node) {
        this.link = link;
        this.node = node;
    }

    static DataLinkAdapter open(DataLink link, DefaultBACnetNode node) throws IOException {
        DataLinkAdapter adapter = new DataLinkAdapter(link, node);
        try {
            link.start(adapter::receive);
        } catch (RuntimeException e) {
            throw new IOException("the data link failed to start: " + e.getClass().getSimpleName(), e);
        }
        return adapter;
    }

    private void receive(byte[] npdu, BACnetAddress source) {
        synchronized (delivery) {
            if (closed) {
                return;
            }
            if (npdu == null || source == null || source.linkMac() == null || source.isRemote()) {
                node.linkDrop(null, "not an NPDU from a data-link address");
                return;
            }
            if (npdu.length > DataLink.MAX_NPDU_LENGTH) {
                node.linkDrop(source, "oversized NPDU");
                return;
            }
            byte[] datagram = BvlcCodec.wrap(Bvlc.ORIGINAL_UNICAST_NPDU, npdu);
            try {
                node.onFrame(datagram, datagram.length, source);
            } finally {
                Arrays.fill(datagram, (byte) 0);
            }
        }
    }

    @Override
    public void send(byte[] datagram, BACnetAddress destination) throws IOException {
        byte[] mac = destination.linkMac();
        if (mac == null) {
            throw new IOException("not a data-link address: " + destination);
        }
        // a device behind a router: the NPDU already names it, the link only reaches the router
        BACnetAddress next = BACnetAddress.link(mac);
        transmit(datagram, Bvlc.ORIGINAL_UNICAST_NPDU, npdu -> link.send(npdu, next));
    }

    @Override
    public void broadcast(byte[] datagram) throws IOException {
        transmit(datagram, Bvlc.ORIGINAL_BROADCAST_NPDU, link::broadcast);
    }

    @FunctionalInterface
    private interface Transmission {
        void send(byte[] npdu) throws IOException;
    }

    private void transmit(byte[] datagram, int function, Transmission transmission) throws IOException {
        if (datagram.length <= BVLC_HEADER || (datagram[0] & 0xFF) != Bvlc.TYPE_BIP
                || (datagram[1] & 0xFF) != function) {
            throw new IOException("this frame has no equivalent on a data link");
        }
        byte[] npdu = Arrays.copyOfRange(datagram, BVLC_HEADER, datagram.length);
        try {
            transmission.send(npdu);
        } catch (RuntimeException e) {
            throw new IOException("the data link failed: " + e.getClass().getSimpleName(), e);
        } finally {
            Arrays.fill(npdu, (byte) 0);
        }
    }

    @Override
    public void close() {
        closed = true;
        link.close();
    }
}
