package com.monindo.protocol.bacnet.transport;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.io.IOException;

/**
 * What a client or server sends BACnet/IP-framed datagrams through, whatever the data link underneath: a UDP socket
 * ({@link BipLink}) or a BACnet/SC connection to a hub. The datagram is always built as a BACnet/IP frame (BVLC
 * function 0x0A unicast or 0x0B broadcast, then the NPDU); a link that is not UDP translates it at the edge.
 */
public interface Link extends AutoCloseable {

    /** Sends {@code datagram} to one device. */
    void send(byte[] datagram, BACnetAddress destination) throws IOException;

    /** Sends {@code datagram} to every device of the local network. */
    void broadcast(byte[] datagram) throws IOException;

    @Override
    void close();
}
