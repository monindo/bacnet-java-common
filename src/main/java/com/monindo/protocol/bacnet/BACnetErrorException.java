package com.monindo.protocol.bacnet;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * The device answered with an Error PDU: it understood the request and did not do it. {@link #error()} gives the
 * error class and the error code.
 *
 * <p>Two services give more data:
 * <ul>
 *   <li>WritePropertyMultiple: {@link #firstFailedWrite()} names the write that failed. The writes before it stay
 *       done.</li>
 *   <li>CreateObject: {@link #firstFailedElement()} gives the position, from 1, of the initial value that the device
 *       refused, or 0 if the error is not about an initial value.</li>
 * </ul>
 */
public final class BACnetErrorException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient BACnetError error;
    /** The confirmed service choice of the request that failed. */
    private final int serviceChoice;
    private final transient FailedWrite firstFailedWrite;
    /** The first initial value that failed, from 1; 0 if not about an initial value; -1 if not known. */
    private final long firstFailedElement;

    /**
     * The write that a WritePropertyMultiple error names: the first write that failed.
     *
     * @param object   the object of the write
     * @param property the property of the write, with its array index if any
     */
    public record FailedWrite(ObjectIdentifier object, PropertyReference property) {
    }

    /**
     * Makes the failure of a service other than CreateObject.
     *
     * @param error            the error class and error code
     * @param serviceChoice    the confirmed service choice of the request that failed
     * @param firstFailedWrite the first write that failed, for WritePropertyMultiple; otherwise {@code null}
     */
    public BACnetErrorException(BACnetError error, int serviceChoice, FailedWrite firstFailedWrite) {
        this(error, serviceChoice, firstFailedWrite, -1);
    }

    /**
     * Makes the failure.
     *
     * @param error              the error class and error code
     * @param serviceChoice      the confirmed service choice of the request that failed
     * @param firstFailedWrite   the first write that failed, for WritePropertyMultiple; otherwise {@code null}
     * @param firstFailedElement the first initial value that failed, for CreateObject: 1 or more, or 0 if the error
     *                           is not about an initial value; -1 if the error holds no such number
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

    /**
     * The error class and the error code that the device sent.
     *
     * @return the error
     */
    public BACnetError error() {
        return error;
    }

    /**
     * The service of the request that failed.
     *
     * @return the confirmed service choice: for example 12 for ReadProperty, 15 for WriteProperty
     */
    public int serviceChoice() {
        return serviceChoice;
    }

    /**
     * The first write that failed, for WritePropertyMultiple.
     *
     * @return the write, or empty for another service
     */
    public Optional<FailedWrite> firstFailedWrite() {
        return Optional.ofNullable(firstFailedWrite);
    }

    /**
     * The first initial value that the device refused, for CreateObject.
     *
     * @return the position of the value, from 1, or 0 if the error is not about an initial value; empty for another
     *         service
     */
    public OptionalLong firstFailedElement() {
        return firstFailedElement >= 0 ? OptionalLong.of(firstFailedElement) : OptionalLong.empty();
    }
}
