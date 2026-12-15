package com.monindo.protocol.bacnet.transport.sc;

import java.util.List;
import java.util.Objects;

/**
 * One BVLC-SC message (Annex AB.2): function, message ID, optional originating and destination VMAC, header options
 * and the payload. The payload is the function's raw payload (the NPDU for Encapsulated-NPDU). Immutable.
 */
public final class ScMessage {

    public static final int BVLC_RESULT = 0x00;
    public static final int ENCAPSULATED_NPDU = 0x01;
    public static final int ADDRESS_RESOLUTION = 0x02;
    public static final int ADDRESS_RESOLUTION_ACK = 0x03;
    public static final int ADVERTISEMENT = 0x04;
    public static final int ADVERTISEMENT_SOLICITATION = 0x05;
    public static final int CONNECT_REQUEST = 0x06;
    public static final int CONNECT_ACCEPT = 0x07;
    public static final int DISCONNECT_REQUEST = 0x08;
    public static final int DISCONNECT_ACK = 0x09;
    public static final int HEARTBEAT_REQUEST = 0x0A;
    public static final int HEARTBEAT_ACK = 0x0B;
    public static final int PROPRIETARY_MESSAGE = 0x0C;

    /** The broadcast VMAC. */
    static final byte[] BROADCAST = {-1, -1, -1, -1, -1, -1};

    /** The broadcast VMAC {@code ffffffffffff} (a fresh copy). */
    public static byte[] broadcastVmac() {
        return BROADCAST.clone();
    }

    private final int function;
    private final int messageId;
    private final byte[] originating;
    private final byte[] destination;
    private final List<HeaderOption> destinationOptions;
    private final List<HeaderOption> dataOptions;
    private final byte[] payload;

    public ScMessage(int function, int messageId, byte[] originating, byte[] destination,
                     List<HeaderOption> destinationOptions, List<HeaderOption> dataOptions, byte[] payload) {
        if (function < 0 || function > 0xFF) {
            throw new IllegalArgumentException("function out of range: " + function);
        }
        if (messageId < 0 || messageId > 0xFFFF) {
            throw new IllegalArgumentException("message id out of range: " + messageId);
        }
        if ((originating != null && originating.length != 6) || (destination != null && destination.length != 6)) {
            throw new IllegalArgumentException("a VMAC has 6 octets");
        }
        this.function = function;
        this.messageId = messageId;
        this.originating = originating == null ? null : originating.clone();
        this.destination = destination == null ? null : destination.clone();
        this.destinationOptions = List.copyOf(Objects.requireNonNull(destinationOptions, "destinationOptions"));
        this.dataOptions = List.copyOf(Objects.requireNonNull(dataOptions, "dataOptions"));
        this.payload = Objects.requireNonNull(payload, "payload").clone();
    }

    /** A message with no options. */
    public static ScMessage of(int function, int messageId, byte[] originating, byte[] destination, byte[] payload) {
        return new ScMessage(function, messageId, originating, destination, List.of(), List.of(), payload);
    }

    public int function() {
        return function;
    }

    public int messageId() {
        return messageId;
    }

    /** The originating VMAC (a copy), or {@code null} when absent. */
    public byte[] originating() {
        return originating == null ? null : originating.clone();
    }

    /** The destination VMAC (a copy), or {@code null} when absent. */
    public byte[] destination() {
        return destination == null ? null : destination.clone();
    }

    public List<HeaderOption> destinationOptions() {
        return destinationOptions;
    }

    public List<HeaderOption> dataOptions() {
        return dataOptions;
    }

    /** The payload (a copy). */
    public byte[] payload() {
        return payload.clone();
    }

    int payloadLength() {
        return payload.length;
    }

    boolean hasOriginating() {
        return originating != null;
    }

    boolean hasDestination() {
        return destination != null;
    }

    byte[] originatingRef() {
        return originating;
    }

    byte[] destinationRef() {
        return destination;
    }

    byte[] payloadRef() {
        return payload;
    }

    /** {@code true} when the destination is the broadcast VMAC. */
    public boolean isBroadcast() {
        return destination != null && java.util.Arrays.equals(destination, BROADCAST);
    }

    @Override
    public String toString() {
        return "bvlc-sc(function " + function + ", id " + messageId + ", " + payload.length + " payload octets)";
    }
}
