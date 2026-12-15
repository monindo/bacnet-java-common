package com.monindo.protocol.bacnet;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * The device answered with an Error PDU: the request was understood but not executed. For WritePropertyMultiple,
 * {@link #firstFailedWrite()} names the write that failed; the writes before it stay applied. For
 * CreateObject, {@link #firstFailedElement()} is the position (1-based) of the initial value that was refused, or 0
 * when the failure is not about an initial value.
 */
public final class BACnetErrorException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient BACnetError error;
    private final int serviceChoice;
    private final transient FailedWrite firstFailedWrite;
    private final long firstFailedElement;

    /** The write a WritePropertyMultiple-Error designates. */
    public record FailedWrite(ObjectIdentifier object, PropertyReference property) {
    }

    public BACnetErrorException(BACnetError error, int serviceChoice, FailedWrite firstFailedWrite) {
        this(error, serviceChoice, firstFailedWrite, -1);
    }

    /**
     * @param firstFailedElement CreateObject-Error first-failed-element-number, or -1 when the error carries none
     */
    public BACnetErrorException(BACnetError error, int serviceChoice, FailedWrite firstFailedWrite,
                                long firstFailedElement) {
        super("BACnet error " + error + " (service " + serviceChoice + ")"
                + (firstFailedWrite != null ? " at " + firstFailedWrite.object() + " " + firstFailedWrite.property() : "")
                + (firstFailedElement >= 0 ? " at element " + firstFailedElement : ""));
        this.error = error;
        this.serviceChoice = serviceChoice;
        this.firstFailedWrite = firstFailedWrite;
        this.firstFailedElement = firstFailedElement;
    }

    public BACnetError error() {
        return error;
    }

    /** Confirmed service choice of the failed request. */
    public int serviceChoice() {
        return serviceChoice;
    }

    public Optional<FailedWrite> firstFailedWrite() {
        return Optional.ofNullable(firstFailedWrite);
    }

    /** CreateObject-Error: the first initial value refused (1-based), 0 when not about an initial value. */
    public OptionalLong firstFailedElement() {
        return firstFailedElement >= 0 ? OptionalLong.of(firstFailedElement) : OptionalLong.empty();
    }
}
