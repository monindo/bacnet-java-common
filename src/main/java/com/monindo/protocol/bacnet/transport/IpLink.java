package com.monindo.protocol.bacnet.transport;

import java.net.InetSocketAddress;

/** A {@link Link} over UDP, BACnet/IP or BACnet/IPv6. */
public interface IpLink extends Link {

    /** The bound local endpoint. */
    InetSocketAddress localAddress();
}
