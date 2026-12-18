package com.monindo.protocol.bacnet.node.internal;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.Enumeration;

/**
 * The IPv4 values of a node's BACnet/IP port, for its Network Port object.
 *
 * @param address the IPv4 address (4 octets); 0.0.0.0 when the node listens on every interface and none matches
 * @param udpPort the UDP port
 * @param mask    the subnet mask (4 octets); 255.255.255.255 when it is not known
 */
public record Ipv4Port(byte[] address, int udpPort, byte[] mask) {

    private static final byte[] UNKNOWN_MASK = {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};

    public Ipv4Port {
        address = address.clone();
        mask = mask.clone();
    }

    @Override
    public byte[] address() {
        return address.clone();
    }

    @Override
    public byte[] mask() {
        return mask.clone();
    }

    /**
     * The values of a port bound to {@code local}. A wildcard address takes the interface whose broadcast address is
     * {@code broadcast}, else the first IPv4 address of an interface that is up and not loopback.
     */
    static Ipv4Port of(InetSocketAddress local, String broadcast) {
        InetAddress bound = local.getAddress();
        InterfaceAddress match = null;
        InterfaceAddress first = null;
        try {
            Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            for (NetworkInterface ni : all == null ? Collections.<NetworkInterface>emptyList() : Collections.list(all)) {
                if (!ni.isUp()) {
                    continue;
                }
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address)) {
                        continue;
                    }
                    if (ia.getAddress().equals(bound)) {
                        match = ia;
                    } else if (bound.isAnyLocalAddress() && ia.getBroadcast() != null && broadcast != null
                            && ia.getBroadcast().getHostAddress().equals(broadcast)) {
                        match = match == null ? ia : match;
                    } else if (first == null && !ni.isLoopback()) {
                        first = ia;
                    }
                }
            }
        } catch (SocketException e) {
            // the interfaces cannot be listed: the values stay unknown
        }
        InterfaceAddress use = match != null ? match : bound.isAnyLocalAddress() ? first : null;
        byte[] address = use != null ? use.getAddress().getAddress()
                : bound instanceof Inet4Address ? bound.getAddress() : new byte[4];
        byte[] mask = use != null ? mask(use.getNetworkPrefixLength()) : UNKNOWN_MASK;
        return new Ipv4Port(address, local.getPort(), mask);
    }

    private static byte[] mask(int prefix) {
        int bits = prefix <= 0 ? 0 : prefix >= 32 ? -1 : -1 << (32 - prefix);
        return new byte[] {(byte) (bits >>> 24), (byte) (bits >>> 16), (byte) (bits >>> 8), (byte) bits};
    }
}
