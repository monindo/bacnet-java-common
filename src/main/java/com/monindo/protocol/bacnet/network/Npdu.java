package com.monindo.protocol.bacnet.network;

/**
 * A decoded NPDU header (clause 6.2). {@code payloadOffset}/{@code payloadLength} locate the APDU or the network
 * message payload in the datagram.
 *
 * @param expectingReply  control bit 2
 * @param priority        network priority 0..3
 * @param destinationNet  DNET, or -1 when absent (0xFFFF = global broadcast)
 * @param destinationMac  DADR (empty for a broadcast on DNET), or {@code null} when absent
 * @param sourceNet       SNET, or -1 when absent
 * @param sourceMac       SADR, or {@code null} when absent
 * @param hopCount        hop count, or -1 when absent
 * @param messageType     network message type, or -1 for an APDU
 * @param vendorId        vendor of a proprietary network message, or -1
 * @param payloadOffset   offset of the APDU or message payload in the datagram
 * @param payloadLength   its length
 */
public record Npdu(boolean expectingReply, int priority, int destinationNet, byte[] destinationMac, int sourceNet,
                   byte[] sourceMac, int hopCount, int messageType, int vendorId, int payloadOffset,
                   int payloadLength) {

    /** Global broadcast network number. */
    public static final int GLOBAL_BROADCAST = 0xFFFF;

    /** Network message type: Who-Is-Router-To-Network. */
    public static final int WHO_IS_ROUTER_TO_NETWORK = 0x00;
    /** Network message type: I-Am-Router-To-Network. */
    public static final int I_AM_ROUTER_TO_NETWORK = 0x01;
    /** Network message type: Reject-Message-To-Network. */
    public static final int REJECT_MESSAGE_TO_NETWORK = 0x03;
    /** Network message type: What-Is-Network-Number. */
    public static final int WHAT_IS_NETWORK_NUMBER = 0x12;
    /** Network message type: Network-Number-Is. */
    public static final int NETWORK_NUMBER_IS = 0x13;

    public boolean isNetworkMessage() {
        return messageType >= 0;
    }

    public boolean hasSource() {
        return sourceNet >= 0;
    }

    public boolean hasDestination() {
        return destinationNet >= 0;
    }
}
