package com.monindo.protocol.bacnet;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Where a BACnet device is reached: a BACnet/IP or BACnet/IPv6 endpoint (IP address and UDP port), and for a device behind a
 * router, the remote network number and the device's MAC address on that network.
 *
 * <p>A local device has {@link #network()} 0 and no MAC: datagrams go straight to {@link #socketAddress()}. A remote
 * device has a network number 1..65534 and a MAC: datagrams go to the router at {@link #socketAddress()} with the
 * network and MAC as NPDU destination. Immutable.
 *
 * <p>On BACnet/SC the endpoint is a 6-octet VMAC instead of an IP endpoint ({@link #sc(byte[])}):
 * {@link #socketAddress()} is then {@code null} and {@link #vmac()} holds the VMAC.
 *
 * <p>On an application's data link ({@link com.monindo.protocol.bacnet.link.DataLink}) the endpoint is a MAC of
 * 1..8 octets ({@link #link(byte[])}): {@link #socketAddress()} and {@link #vmac()} are then {@code null}.
 */
public final class BACnetAddress {

    /** Default BACnet/IP UDP port (0xBAC0). */
    public static final int DEFAULT_PORT = 47808;
    /** Largest MAC length accepted in an NPDU address (BACnet/IPv6 and BACnet/SC use at most 6, LonTalk 7). */
    public static final int MAX_MAC_LENGTH = 8;

    /** Length of a BACnet/SC VMAC. */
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

    /** A device on the local BACnet/IP (IPv4) or BACnet/IPv6 network. */
    public static BACnetAddress ip(InetSocketAddress socketAddress) {
        return new BACnetAddress(socketAddress, null, null, 0, new byte[0]);
    }

    /** A device on the local BACnet/IP network. */
    public static BACnetAddress ip(InetAddress address, int port) {
        checkPort(port);
        return ip(new InetSocketAddress(address, port));
    }

    /** A device on remote network {@code network}, reached through the router at {@code router}. */
    public static BACnetAddress remote(InetSocketAddress router, int network, byte[] mac) {
        if (network == 0) {
            throw new IllegalArgumentException("network number 0 is not a remote network");
        }
        return new BACnetAddress(router, null, null, network, Objects.requireNonNull(mac, "mac"));
    }

    /** A device on the local BACnet/SC network, identified by its 6-octet VMAC. */
    public static BACnetAddress sc(byte[] vmac) {
        return new BACnetAddress(null, Objects.requireNonNull(vmac, "vmac"), null, 0, new byte[0]);
    }

    /** A device on an application's data link, identified by its MAC of 1..8 octets. */
    public static BACnetAddress link(byte[] mac) {
        return new BACnetAddress(null, null, Objects.requireNonNull(mac, "mac"), 0, new byte[0]);
    }

    /** A device on remote network {@code network}, reached through {@code router} (a local address of any kind). */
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
     * The BACnet/IP endpoint datagrams are sent to: the device itself, or the router for a remote device.
     * {@code null} for a BACnet/SC address (see {@link #isSecureConnect()}) and for a data-link address.
     */
    public InetSocketAddress socketAddress() {
        return socketAddress;
    }

    /** {@code true} when this address is a BACnet/SC VMAC rather than a BACnet/IP endpoint. */
    public boolean isSecureConnect() {
        return vmac != null;
    }

    /** The VMAC (a copy) of a BACnet/SC address, or {@code null} for any other address. */
    public byte[] vmac() {
        return vmac == null ? null : vmac.clone();
    }

    /** The MAC (a copy) of a data-link address, or {@code null} for a BACnet/IP or BACnet/SC address. */
    public byte[] linkMac() {
        return linkMac == null ? null : linkMac.clone();
    }

    /** Remote network number, or 0 for a local device. */
    public int network() {
        return network;
    }

    /** {@code true} for a device behind a router. */
    public boolean isRemote() {
        return network != 0;
    }

    /** The device's MAC on its remote network (a copy), or an empty array for a local device. */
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
