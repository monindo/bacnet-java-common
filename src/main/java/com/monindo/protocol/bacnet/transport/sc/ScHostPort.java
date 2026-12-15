package com.monindo.protocol.bacnet.transport.sc;

import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.util.Arrays;

/**
 * The address of a peer node, the live source of {@code BACnetHostNPort}: an IPv4 address (4 octets), or a host name
 * (an IPv6 peer is reported by its address literal, as the standard's ip-address alternative holds 4 octets only).
 *
 * @param name the host name or literal, {@code null} when {@code ip} is set
 * @param ip   the 4 IPv4 octets (a copy), {@code null} when {@code name} is set
 * @param port the TCP port
 */
public record ScHostPort(String name, byte[] ip, int port) {

    public ScHostPort {
        if ((name == null) == (ip == null)) {
            throw new IllegalArgumentException("exactly one of name and ip");
        }
        if (ip != null && ip.length != 4) {
            throw new IllegalArgumentException("an IPv4 address has 4 octets");
        }
        if (port < 0 || port > 0xFFFF) {
            throw new IllegalArgumentException("port " + port);
        }
        ip = ip == null ? null : ip.clone();
    }

    @Override
    public byte[] ip() {
        return ip == null ? null : ip.clone();
    }

    public static ScHostPort of(InetSocketAddress a) {
        if (a.getAddress() instanceof Inet4Address v4) {
            return new ScHostPort(null, v4.getAddress(), a.getPort());
        }
        return new ScHostPort(ScErrors.bounded(a.getHostString()), null, a.getPort());
    }

    /** The key under which a failed-request list keeps one entry per peer IP address. */
    String ipKey() {
        return ip != null ? Arrays.toString(ip) : name;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ScHostPort h && port == h.port && java.util.Objects.equals(name, h.name)
                && Arrays.equals(ip, h.ip);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * port + java.util.Objects.hashCode(name)) + Arrays.hashCode(ip);
    }

    @Override
    public String toString() {
        return (ip != null ? (ip[0] & 0xFF) + "." + (ip[1] & 0xFF) + "." + (ip[2] & 0xFF) + "." + (ip[3] & 0xFF)
                : name) + ":" + port;
    }
}
