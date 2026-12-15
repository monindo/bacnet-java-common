package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.FileRecordResult;
import com.monindo.protocol.bacnet.FileStreamResult;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.Tag;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.ArrayList;
import java.util.List;

/** AtomicReadFile and AtomicWriteFile. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class FileCodec {

    private FileCodec() {
    }

    /** An AtomicReadFile request: stream access (octets) or record access (records). */
    public sealed interface FileReadRequest {

        ObjectIdentifier file();

        /** {@code [0] stream-access}: {@code count} octets from {@code startPosition} (signed, range unchecked). */
        record Stream(ObjectIdentifier file, long startPosition, long count) implements FileReadRequest {
        }

        /** {@code [1] record-access}: {@code count} records from {@code startRecord} (signed, range unchecked). */
        record Records(ObjectIdentifier file, long startRecord, long count) implements FileReadRequest {
        }
    }

    /** An AtomicWriteFile request: stream access (octets) or record access (records). A start of -1 appends. */
    public sealed interface FileWriteRequest {

        ObjectIdentifier file();

        /** {@code [0] stream-access}. */
        record Stream(ObjectIdentifier file, long startPosition, BACnetValue.OctetString data)
                implements FileWriteRequest {
        }

        /** {@code [1] record-access}; the declared record count has been checked against the records sent. */
        record Records(ObjectIdentifier file, long startRecord, List<BACnetValue.OctetString> records)
                implements FileWriteRequest {
            public Records {
                records = List.copyOf(records);
            }
        }
    }

    /** Stream access: {@code count} octets from {@code startPosition}. */
    public static byte[] encodeAtomicReadFileStream(ObjectIdentifier file, long startPosition, long count,
                                                    int capacity) {
        return encodeAtomicReadFile(file, 0, startPosition, count, capacity);
    }

    /** Record access: {@code count} records from {@code startRecord}. */
    public static byte[] encodeAtomicReadFileRecords(ObjectIdentifier file, long startRecord, long count,
                                                     int capacity) {
        return encodeAtomicReadFile(file, 1, startRecord, count, capacity);
    }

    private static byte[] encodeAtomicReadFile(ObjectIdentifier file, int access, long start, long count,
                                               int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ApduParams.writeApplicationObjectId(w, file);
        TagCodec.writeOpening(w, access);
        ValueCodec.writeSigned(w, Tag.SIGNED, false, start);
        ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, count);
        TagCodec.writeClosing(w, access);
        return w.toByteArray();
    }

    /**
     * Decodes an AtomicReadFile request. The start is a signed integer and the count an unsigned32; the responder
     * checks the start against the file.
     */
    public static FileReadRequest decodeAtomicReadFile(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier file = p.applicationObjectId("file-identifier");
        boolean stream = p.nextIsOpening(0);
        if (!stream && !p.nextIsOpening(1)) {
            if (p.atEnd()) {
                throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "missing access method");
            }
            throw new DecodeException(RejectReason.INVALID_TAG, "expected stream-access or record-access");
        }
        int tag = stream ? 0 : 1;
        p.opening(tag, stream ? "stream-access" : "record-access");
        long start = p.applicationSigned(stream ? "file-start-position" : "file-start-record");
        long count = ApduParams.unsigned32(p.applicationUnsigned(stream ? "requested-octet-count" : "requested-record-count"),
                "requested count");
        p.closing(tag, stream ? "stream-access" : "record-access");
        p.expectEnd();
        return stream ? new FileReadRequest.Stream(file, start, count) : new FileReadRequest.Records(file, start, count);
    }

    /** An AtomicReadFile-ACK that must use stream access (the access a stream request asked for). */
    public static FileStreamResult decodeAtomicReadFileStreamAck(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        boolean eof = p.applicationBoolean("end-of-file");
        p.opening(0, "stream-access");
        long start = p.applicationSigned("file-start-position");
        BACnetValue.OctetString data = (BACnetValue.OctetString) p.application(Tag.OCTET_STRING, "file-data");
        p.closing(0, "stream-access");
        p.expectEnd();
        return new FileStreamResult(eof, start, data);
    }

    /** An AtomicReadFile-ACK that must use record access; the returned record count must match the records. */
    public static FileRecordResult decodeAtomicReadFileRecordAck(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        boolean eof = p.applicationBoolean("end-of-file");
        p.opening(1, "record-access");
        long start = p.applicationSigned("file-start-record");
        long declared = p.applicationUnsigned("returned-record-count");
        List<BACnetValue.OctetString> records = new ArrayList<>();
        while (!p.nextIsClosing(1)) {
            records.add((BACnetValue.OctetString) p.application(Tag.OCTET_STRING, "file-record-data"));
            ApduParams.checkCount(records.size(), limits, "records");
        }
        p.closing(1, "record-access");
        p.expectEnd();
        if (declared != records.size()) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE,
                    "returned-record-count does not match the records");
        }
        return new FileRecordResult(eof, start, records);
    }

    public static byte[] encodeAtomicReadFileStreamAck(FileStreamResult r, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.encode(w, new BACnetValue.Bool(r.endOfFile()));
        TagCodec.writeOpening(w, 0);
        ValueCodec.writeSigned(w, Tag.SIGNED, false, r.startPosition());
        ValueCodec.encode(w, r.data());
        TagCodec.writeClosing(w, 0);
        return w.toByteArray();
    }

    public static byte[] encodeAtomicReadFileRecordAck(FileRecordResult r, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.encode(w, new BACnetValue.Bool(r.endOfFile()));
        TagCodec.writeOpening(w, 1);
        ValueCodec.writeSigned(w, Tag.SIGNED, false, r.startRecord());
        ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, r.records().size());
        for (BACnetValue.OctetString record : r.records()) {
            ValueCodec.encode(w, record);
        }
        TagCodec.writeClosing(w, 1);
        return w.toByteArray();
    }

    /** Stream access: {@code data} at {@code startPosition} (-1 appends). */
    public static byte[] encodeAtomicWriteFileStream(ObjectIdentifier file, long startPosition,
                                                     BACnetValue.OctetString data, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ApduParams.writeApplicationObjectId(w, file);
        TagCodec.writeOpening(w, 0);
        ValueCodec.writeSigned(w, Tag.SIGNED, false, startPosition);
        ValueCodec.encode(w, data);
        TagCodec.writeClosing(w, 0);
        return w.toByteArray();
    }

    /** Record access: {@code records} from {@code startRecord} (-1 appends). */
    public static byte[] encodeAtomicWriteFileRecords(ObjectIdentifier file, long startRecord,
                                                      List<BACnetValue.OctetString> records, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ApduParams.writeApplicationObjectId(w, file);
        TagCodec.writeOpening(w, 1);
        ValueCodec.writeSigned(w, Tag.SIGNED, false, startRecord);
        ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, records.size());
        for (BACnetValue.OctetString record : records) {
            ValueCodec.encode(w, record);
        }
        TagCodec.writeClosing(w, 1);
        return w.toByteArray();
    }

    /**
     * Decodes an AtomicWriteFile request. In record access the declared record count must equal the number of
     * records sent, and the records are capped by {@link DecodeLimits#maxValues()}.
     */
    public static FileWriteRequest decodeAtomicWriteFile(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier file = p.applicationObjectId("file-identifier");
        FileWriteRequest request;
        if (p.nextIsOpening(0)) {
            p.opening(0, "stream-access");
            long start = p.applicationSigned("file-start-position");
            BACnetValue.OctetString data = (BACnetValue.OctetString) p.application(Tag.OCTET_STRING, "file-data");
            p.closing(0, "stream-access");
            request = new FileWriteRequest.Stream(file, start, data);
        } else if (p.nextIsOpening(1)) {
            p.opening(1, "record-access");
            long start = p.applicationSigned("file-start-record");
            long declared = p.applicationUnsigned("record-count");
            List<BACnetValue.OctetString> records = new ArrayList<>();
            while (!p.nextIsClosing(1)) {
                records.add((BACnetValue.OctetString) p.application(Tag.OCTET_STRING, "file-record-data"));
                ApduParams.checkCount(records.size(), limits, "records");
            }
            p.closing(1, "record-access");
            if (declared != records.size()) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE,
                        "record-count does not match the records");
            }
            request = new FileWriteRequest.Records(file, start, records);
        } else if (p.atEnd()) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "missing access method");
        } else {
            throw new DecodeException(RejectReason.INVALID_TAG, "expected stream-access or record-access");
        }
        p.expectEnd();
        return request;
    }

    /**
     * An AtomicWriteFile-ACK: the position ({@code stream}) or record where the data was written. The access method
     * must be the one requested.
     */
    public static long decodeAtomicWriteFileAck(byte[] params, boolean stream, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        int tag = stream ? 0 : 1;
        long start = ((BACnetValue.Signed) p.contextValue(tag,
                Tag.SIGNED, stream ? "file-start-position" : "file-start-record")).value();
        p.expectEnd();
        return start;
    }

    public static byte[] encodeAtomicWriteFileAck(boolean stream, long start) {
        ByteWriter w = new ByteWriter(16);
        ValueCodec.writeSigned(w, stream ? 0 : 1, true, start);
        return w.toByteArray();
    }
}
