package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException.FailedWrite;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.ValueCodec;

/** Error PDU parameters. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class ErrorCodec {

    private ErrorCodec() {
    }

    /**
     * Error PDU contents. {@code firstFailedWrite}: WritePropertyMultiple-Error; {@code firstFailedElement}:
     * the first-failed-element-number of a CreateObject or list-element error,
     * -1 when absent.
     */
    public record ErrorInfo(BACnetError error, FailedWrite firstFailedWrite, long firstFailedElement) {
        public ErrorInfo(BACnetError error, FailedWrite firstFailedWrite) {
            this(error, firstFailedWrite, -1);
        }
    }

    /**
     * Decodes Error PDU parameters: the plain form (two application ENUMERATED) or a complex error ({@code [0]}
     * error type, then service-specific data; WritePropertyMultiple-Error gives the first failed write).
     */
    public static ErrorInfo decodeError(int serviceChoice, byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        if (!p.nextIsOpening(0)) {
            BACnetError error = readErrorPair(p);
            p.expectEnd();
            return new ErrorInfo(error, null);
        }
        p.opening(0, "error-type");
        BACnetError error = readErrorPair(p);
        p.closing(0, "error-type");
        FailedWrite failed = null;
        if (serviceChoice == ServiceChoice.WRITE_PROPERTY_MULTIPLE) {
            p.opening(1, "first-failed-write-attempt");
            ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
            PropertyIdentifier property = ApduParams.property(p.contextEnumerated(1, "property-identifier"));
            PropertyReference ref = ApduParams.reference(property, p.optionalContextUnsigned(2, "property-array-index"));
            p.closing(1, "first-failed-write-attempt");
            p.expectEnd();
            failed = new FailedWrite(object, ref);
        } else if (serviceChoice == ServiceChoice.CREATE_OBJECT || serviceChoice == ServiceChoice.ADD_LIST_ELEMENT
                || serviceChoice == ServiceChoice.REMOVE_LIST_ELEMENT) {
            long element = p.contextUnsigned(1, "first-failed-element-number");
            p.expectEnd();
            if (element < 0 || element > 0xFFFF_FFFFL) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "first-failed-element-number");
            }
            return new ErrorInfo(error, null, element);
        }
        // Other complex errors carry service-specific data the client does not use; class and code are kept.
        return new ErrorInfo(error, failed);
    }

    static BACnetError readErrorPair(ParamReader p) throws DecodeException {
        return new BACnetError(
                ErrorClass.of(ApduParams.bounded(p.applicationEnumerated("error-class"), ErrorClass.MAX_VALUE)),
                ErrorCode.of(ApduParams.bounded(p.applicationEnumerated("error-code"), ErrorCode.MAX_VALUE)));
    }

    /** Error PDU parameters: two application ENUMERATED (class, code). */
    public static byte[] encodeError(BACnetError error) {
        ByteWriter w = new ByteWriter(16);
        writeErrorPair(w, error);
        return w.toByteArray();
    }

    static void writeErrorPair(ByteWriter w, BACnetError error) {
        ValueCodec.writeUnsigned(w, 9, false, error.errorClass().value());
        ValueCodec.writeUnsigned(w, 9, false, error.errorCode().value());
    }
}
