package com.monindo.protocol.bacnet;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Objects;

/**
 * One entry of a Broadcast Distribution Table: a BBMD, and how its peers send a broadcast to it. A BBMD (BACnet
 * Broadcast Management Device) sends the broadcasts of its IP subnet to the BBMDs of the other subnets.
 *
 * @param address the BBMD: a resolved IPv4 or IPv6 address and a UDP port
 * @param mask    the distribution mask. With all ones (255.255.255.255, or 128 bits on IPv6), the peers send to the
 *                address of the BBMD: see {@link #unicast(InetSocketAddress)}. With another mask, on IPv4 only, the
 *                peers send to the directed broadcast address of its subnet, and the routers between them must forward
 *                it.
 */
public record BroadcastDistributionEntry(InetSocketAddress address, InetAddress mask) {

    /**
     * Checks the components, and copies the mask.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if the address is not resolved or has no port, if the mask is of another
     *                                  address family, or if an IPv6 mask is not all ones
     */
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

    /**
     * The distribution mask.
     *
     * @return a copy of the mask
     */
    @Override
    public InetAddress mask() {
        return copy(mask.getAddress());
    }

    /**
     * A BBMD that its peers reach at its address: the usual case.
     *
     * @param address the BBMD: a resolved address and a UDP port
     * @return the entry, with a mask of all ones
     * @throws IllegalArgumentException if the address is not resolved or has no port
     */
    public static BroadcastDistributionEntry unicast(InetSocketAddress address) {
        byte[] ones = new byte[address.getAddress() instanceof Inet6Address ? 16 : 4];
        Arrays.fill(ones, (byte) -1);
        return new BroadcastDistributionEntry(address, copy(ones));
    }

    /**
     * Whether the peers reach this BBMD at its address.
     *
     * @return {@code true} if the mask is all ones
     */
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

    /**
     * Where a peer sends a broadcast for this BBMD.
     *
     * @return the address of the BBMD, or the directed broadcast address of its subnet
     */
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
