package com.monindo.protocol.bacnet;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Objects;

/**
 * One entry of a Broadcast Distribution Table: a BBMD and how its peers send it a broadcast.
 *
 * @param address the BBMD: a resolved IPv4 or IPv6 address and UDP port
 * @param mask    all ones (255.255.255.255, or 128 bits on IPv6): peers send to that address. Any other mask, on IPv4
 *                only: peers send to the directed broadcast address of its subnet, which the routers between them must
 *                forward
 */
public record BroadcastDistributionEntry(InetSocketAddress address, InetAddress mask) {

    public BroadcastDistributionEntry {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(mask, "mask");
        if (address.isUnresolved() || address.getPort() == 0) {
            throw new IllegalArgumentException("a BBMD needs a resolved address and a port: " + address);
        }
        if (mask.getAddress().length != address.getAddress().getAddress().length) {
            throw new IllegalArgumentException("the distribution mask is of the family of the address: " + mask);
        }
        if (mask.getAddress().length == 16 && !allOnes(mask)) {
            throw new IllegalArgumentException("BACnet/IPv6 has no distribution mask: " + mask);
        }
        mask = copy(mask.getAddress()); // the record keeps its own instance
    }

    @Override
    public InetAddress mask() {
        return copy(mask.getAddress());
    }

    /** A BBMD that its peers reach by unicast: the usual case. */
    public static BroadcastDistributionEntry unicast(InetSocketAddress address) {
        byte[] ones = new byte[address.getAddress() instanceof Inet6Address ? 16 : 4];
        Arrays.fill(ones, (byte) -1);
        return new BroadcastDistributionEntry(address, copy(ones));
    }

    /** Whether peers reach this BBMD by unicast. */
    public boolean isUnicast() {
        return allOnes(mask);
    }

    private static boolean allOnes(InetAddress mask) {
        for (byte b : mask.getAddress()) {
            if (b != -1) {
                return false;
            }
        }
        return true;
    }

    /** Where a peer sends a broadcast for this BBMD: its address, or the directed broadcast of its subnet. */
    public InetSocketAddress forwardTarget() {
        if (isUnicast()) {
            return address;
        }
        byte[] ip = address.getAddress().getAddress();
        byte[] m = mask.getAddress();
        for (int i = 0; i < ip.length; i++) {
            ip[i] |= (byte) ~m[i];
        }
        return new InetSocketAddress(copy(ip), address.getPort());
    }

    private static InetAddress copy(byte[] octets) {
        try {
            return InetAddress.getByAddress(octets);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
