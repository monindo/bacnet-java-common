package com.monindo.protocol.bacnet.transport;

import java.net.InetSocketAddress;

/**
 * A decoded BVLC header (Annex J).
 *
 * @param function     BVLC function code
 * @param originator   for Forwarded-NPDU, the originating B/IP address; otherwise {@code null}
 * @param resultCode   for BVLC-Result, the result code; otherwise -1
 * @param npduOffset   offset of the NPDU in the datagram, or -1 when the function carries none
 * @param npduLength   NPDU length
 */
public record Bvlc(int function, InetSocketAddress originator, int resultCode, int npduOffset, int npduLength) {

    public static final int TYPE_BIP = 0x81;

    public static final int RESULT = 0x00;
    public static final int WRITE_BDT = 0x01;
    public static final int READ_BDT = 0x02;
    public static final int READ_BDT_ACK = 0x03;
    public static final int FORWARDED_NPDU = 0x04;
    public static final int REGISTER_FOREIGN_DEVICE = 0x05;
    public static final int READ_FDT = 0x06;
    public static final int READ_FDT_ACK = 0x07;
    public static final int DELETE_FDT_ENTRY = 0x08;
    public static final int DISTRIBUTE_BROADCAST_TO_NETWORK = 0x09;
    public static final int ORIGINAL_UNICAST_NPDU = 0x0A;
    public static final int ORIGINAL_BROADCAST_NPDU = 0x0B;
    public static final int SECURE_BVLL = 0x0C;

    /** Result code: Register-Foreign-Device refused. */
    public static final int NAK_REGISTER_FOREIGN_DEVICE = 0x0030;
    /** Result code: Distribute-Broadcast-To-Network refused. */
    public static final int NAK_DISTRIBUTE_BROADCAST = 0x0060;

    /** Header length of Original-Unicast/Broadcast-NPDU. */
    public static final int HEADER_LENGTH = 4;

    public boolean carriesNpdu() {
        return npduOffset >= 0;
    }

    /** The NAK a node that is not a BBMD answers to a BBMD-only function, or -1. */
    public int nakForNonBbmd() {
        return switch (function) {
            case WRITE_BDT -> 0x0010;
            case READ_BDT -> 0x0020;
            case REGISTER_FOREIGN_DEVICE -> NAK_REGISTER_FOREIGN_DEVICE;
            case READ_FDT -> 0x0040;
            case DELETE_FDT_ENTRY -> 0x0050;
            case DISTRIBUTE_BROADCAST_TO_NETWORK -> NAK_DISTRIBUTE_BROADCAST;
            default -> -1;
        };
    }
}
