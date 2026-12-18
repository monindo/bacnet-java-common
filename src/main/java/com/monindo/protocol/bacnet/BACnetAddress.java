package com.monindo.protocol.bacnet;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Where a BACnet device is: an address on the local network and, for a device behind a router, the number of its
 * network and its MAC address on that network.
 *
 * <table class="striped">
 *   <caption>Kinds of address</caption>
 *   <thead>
 *     <tr><th scope="col">Device</th><th scope="col">Make it with</th><th scope="col">Local part</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">On the local BACnet/IP or BACnet/IPv6 network</th>
 *         <td>{@link #ip(InetAddress, int)}, {@link #ip(InetSocketAddress)}</td>
 *         <td>{@link #socketAddress()}: an IP address and a UDP port</td></tr>
 *     <tr><th scope="row">On the local BACnet/SC network</th><td>{@link #sc(byte[])}</td>
 *         <td>{@link #vmac()}: a VMAC of 6 octets</td></tr>
 *     <tr><th scope="row">On a data link of the application</th><td>{@link #link(byte[])}</td>
 *         <td>{@link #linkMac()}: a MAC of 1 to 8 octets</td></tr>
 *     <tr><th scope="row">Behind a router</th>
 *         <td>{@link #remote(InetSocketAddress, int, byte[])}, {@link #remote(BACnetAddress, int, byte[])}</td>
 *         <td>the address of the router, as above</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>A local device has {@link #network()} 0 and no MAC: a message goes directly to its local address. A device
 * behind a router has a network number from 1 to 65534 and a MAC: a message goes to the router, with the network and
 * the MAC as its destination.
 *
 * {@snippet class=JavadocSnippetsTest region=addresses}
 *
 * <p>Instances are immutable. Two addresses are equal when all their parts are equal.
 */
public final class BACnetAddress {

    /** The default UDP port of BACnet/IP and BACnet/IPv6, 47808 (0xBAC0). */
    public static final int DEFAULT_PORT = 47808;
    /**
     * The longest MAC address in a network address, 8 octets. BACnet/IPv6 and BACnet/SC use 3 and 6 octets, LonTalk
     * uses up to 7.
     */
    public static final int MAX_MAC_LENGTH = 8;

    /** The length of a BACnet/SC VMAC, 6 octets. */
    public static final int VMAC_LENGTH = 6;

    private final InetSocketAddress socketAddress;
    private final byte[] vmac;
    private final byte[] linkMac;
    private final int network;
    private final byte[] mac;

    private BACnetAddress(InetSocketAddress socketAddress, byte[] vmac, byte[] linkMac, int network, byte[] mac) {
        if (linkMac != null) {
            if (linkMac.length == 0 || linkMac.length > MAX_MAC_LENGTH) {
                throw new IllegalArgumentException("a data-link MAC has 1.." + MAX_MAC_LENGTH + " octets");
            }
        } else if (vmac == null) {
            Objects.requireNonNull(socketAddress, "socketAddress");
            if (socketAddress.isUnresolved()) {
                throw new IllegalArgumentException("unresolved address: " + socketAddress);
            }
        } else if (vmac.length != VMAC_LENGTH) {
            throw new IllegalArgumentException("a VMAC has " + VMAC_LENGTH + " octets");
        }
        if (network < 0 || network > 0xFFFE) {
            throw new IllegalArgumentException("network number out of range 0..65534: " + network);
        }
        if (network == 0 && mac.length != 0) {
            throw new IllegalArgumentException("a local address has no MAC");
        }
        if (network != 0 && (mac.length == 0 || mac.length > MAX_MAC_LENGTH)) {
            throw new IllegalArgumentException("a remote address needs a MAC of 1.." + MAX_MAC_LENGTH + " octets");
        }
        this.socketAddress = socketAddress;
        this.vmac = vmac == null ? null : vmac.clone();
        this.linkMac = linkMac == null ? null : linkMac.clone();
        this.network = network;
        this.mac = mac.clone();
    }

    /**
     * A device on the local BACnet/IP or BACnet/IPv6 network.
     *
     * @param socketAddress the IP address and the UDP port of the device; the address must be resolved
     * @return the address
     * @throws IllegalArgumentException if {@code socketAddress} is not resolved
     */
    public static BACnetAddress ip(InetSocketAddress socketAddress) {
        return new BACnetAddress(socketAddress, null, null, 0, new byte[0]);
    }

    /**
     * A device on the local BACnet/IP or BACnet/IPv6 network.
     *
     * @param address the IP address of the device
     * @param port    the UDP port, 1 to 65535: usually {@link #DEFAULT_PORT}
     * @return the address
     * @throws IllegalArgumentException if {@code port} is out of range
     */
    public static BACnetAddress ip(InetAddress address, int port) {
        checkPort(port);
        return ip(new InetSocketAddress(address, port));
    }

    /**
     * A device on a remote network, behind a BACnet router on the local BACnet/IP or BACnet/IPv6 network.
     *
     * @param router  the IP address and the UDP port of the router
     * @param network the number of the remote network, 1 to 65534
     * @param mac     the MAC address of the device on that network, 1 to {@value #MAX_MAC_LENGTH} octets; the address
     *                keeps a copy
     * @return the address
     * @throws IllegalArgumentException if {@code network} or the length of {@code mac} is out of range, or if
     *                                  {@code router} is not resolved
     */
    public static BACnetAddress remote(InetSocketAddress router, int network, byte[] mac) {
        if (network == 0) {
            throw new IllegalArgumentException("network number 0 is not a remote network");
        }
        return new BACnetAddress(router, null, null, network, Objects.requireNonNull(mac, "mac"));
    }

    /**
     * A device on the local BACnet/SC network.
     *
     * @param vmac the VMAC of the device, {@value #VMAC_LENGTH} octets; the address keeps a copy
     * @return the address
     * @throws IllegalArgumentException if {@code vmac} does not have {@value #VMAC_LENGTH} octets
     */
    public static BACnetAddress sc(byte[] vmac) {
        return new BACnetAddress(null, Objects.requireNonNull(vmac, "vmac"), null, 0, new byte[0]);
    }

    /**
     * A device on a {@linkplain com.monindo.protocol.bacnet.link.DataLink data link of the application}.
     *
     * @param mac the MAC address of the device, 1 to {@value #MAX_MAC_LENGTH} octets; the address keeps a copy
     * @return the address
     * @throws IllegalArgumentException if the length of {@code mac} is out of range
     */
    public static BACnetAddress link(byte[] mac) {
        return new BACnetAddress(null, null, Objects.requireNonNull(mac, "mac"), 0, new byte[0]);
    }

    /**
     * A device on a remote network, behind a BACnet router that has a local address of any kind.
     *
     * @param router  the local address of the router
     * @param network the number of the remote network, 1 to 65534
     * @param mac     the MAC address of the device on that network, 1 to {@value #MAX_MAC_LENGTH} octets; the address
     *                keeps a copy
     * @return the address
     * @throws IllegalArgumentException if {@code router} is a remote address, or if {@code network} or the length of
     *                                  {@code mac} is out of range
     */
    public static BACnetAddress remote(BACnetAddress router, int network, byte[] mac) {
        Objects.requireNonNull(router, "router");
        if (router.isRemote()) {
            throw new IllegalArgumentException("the router must be a local address");
        }
        if (network == 0) {
            throw new IllegalArgumentException("network number 0 is not a remote network");
        }
        return new BACnetAddress(router.socketAddress, router.vmac, router.linkMac, network, Objects.requireNonNull(mac, "mac"));
    }

    private static void checkPort(int port) {
        if (port < 1 || port > 0xFFFF) {
            throw new IllegalArgumentException("UDP port out of range 1..65535: " + port);
        }
    }

    /**
     * The IP address and the UDP port that a message goes to: of the device, or of the router for a remote device.
     *
     * @return the IP endpoint, or {@code null} for a BACnet/SC address and for a data-link address
     */
    public InetSocketAddress socketAddress() {
        return socketAddress;
    }

    /**
     * Whether the local part of this address is a BACnet/SC VMAC.
     *
     * @return {@code true} for an address made with {@link #sc(byte[])}, or behind a router with such an address
     */
    public boolean isSecureConnect() {
        return vmac != null;
    }

    /**
     * The VMAC of a BACnet/SC address.
     *
     * @return a copy of the VMAC, or {@code null} for another kind of address
     */
    public byte[] vmac() {
        return vmac == null ? null : vmac.clone();
    }

    /**
     * The MAC address of a data-link address.
     *
     * @return a copy of the MAC, or {@code null} for a BACnet/IP or a BACnet/SC address
     */
    public byte[] linkMac() {
        return linkMac == null ? null : linkMac.clone();
    }

    /**
     * The number of the remote network.
     *
     * @return 1 to 65534 for a device behind a router, or 0 for a local device
     */
    public int network() {
        return network;
    }

    /**
     * Whether the device is behind a router.
     *
     * @return {@code true} if {@link #network()} is not 0
     */
    public boolean isRemote() {
        return network != 0;
    }

    /**
     * The MAC address of the device on its remote network.
     *
     * @return a copy of the MAC, or an empty array for a local device
     */
    public byte[] mac() {
        return mac.clone();
    }

    int macLength() {
        return mac.length;
    }

    private static String hostAndPort(InetSocketAddress a) {
        String host = a.getAddress().getHostAddress();
        return (a.getAddress().getAddress().length == 16 ? "[" + host + "]" : host) + ":" + a.getPort();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof BACnetAddress a && Objects.equals(a.socketAddress, socketAddress)
                && Arrays.equals(a.vmac, vmac) && Arrays.equals(a.linkMac, linkMac) && a.network == network && Arrays.equals(a.mac, mac);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * (31 * Objects.hash(socketAddress, network) + Arrays.hashCode(mac)) + Arrays.hashCode(vmac))
                + Arrays.hashCode(linkMac);
    }

    @Override
    public String toString() {
        String ip = vmac != null ? "sc:" + HexFormat.of().formatHex(vmac)
                : linkMac != null ? "link:" + HexFormat.of().formatHex(linkMac)
                : hostAndPort(socketAddress);
        return network == 0 ? ip : ip + "/net " + network + "/mac " + HexFormat.of().formatHex(mac);
    }
}
