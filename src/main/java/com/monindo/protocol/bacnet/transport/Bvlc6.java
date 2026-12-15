package com.monindo.protocol.bacnet.transport;

import java.net.InetSocketAddress;

/**
 * One BACnet/IPv6 virtual link message (Annex U). {@code destination} is the destination or target virtual MAC, -1
 * when the function has none; {@code address} is the B/IPv6 address carried in the message; {@code value} is the
 * result code or the time-to-live, -1 when there is none; {@code npduOffset} is -1 when the message carries no NPDU.
 */
public record Bvlc6(int function, int source, int destination, InetSocketAddress address, int value, int npduOffset,
                    int npduLength) {

    public static final int TYPE = 0x82;

    public static final int RESULT = 0x00;
    public static final int ORIGINAL_UNICAST_NPDU = 0x01;
    public static final int ORIGINAL_BROADCAST_NPDU = 0x02;
    public static final int ADDRESS_RESOLUTION = 0x03;
    public static final int FORWARDED_ADDRESS_RESOLUTION = 0x04;
    public static final int ADDRESS_RESOLUTION_ACK = 0x05;
    public static final int VIRTUAL_ADDRESS_RESOLUTION = 0x06;
    public static final int VIRTUAL_ADDRESS_RESOLUTION_ACK = 0x07;
    public static final int FORWARDED_NPDU = 0x08;
    public static final int REGISTER_FOREIGN_DEVICE = 0x09;
    public static final int DELETE_FDT_ENTRY = 0x0A;
    public static final int SECURE_BVLL = 0x0B;
    public static final int DISTRIBUTE_BROADCAST_TO_NETWORK = 0x0C;

    public static final int NAK_REGISTER_FOREIGN_DEVICE = 0x0090;
    public static final int NAK_DELETE_FDT_ENTRY = 0x00A0;
    public static final int NAK_DISTRIBUTE_BROADCAST = 0x00C0;

    /** The largest datagram: a Forwarded-NPDU around a 1497-octet NPDU. */
    public static final int MAX_DATAGRAM = 1497 + 4 + 3 + 18;

    public boolean carriesNpdu() {
        return npduOffset >= 0;
    }
}
