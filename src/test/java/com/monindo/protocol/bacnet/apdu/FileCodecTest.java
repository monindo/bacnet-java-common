package com.monindo.protocol.bacnet.apdu;

import static com.monindo.protocol.bacnet.apdu.DecodeChecks.onlyDecodeExceptions;
import static com.monindo.protocol.bacnet.apdu.DecodeChecks.reason;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.FileRecordResult;
import com.monindo.protocol.bacnet.FileStreamResult;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Hex;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AtomicReadFile and AtomicWriteFile codecs: corpus and hand-built encodings, round trips, decoder strictness.
 */
class FileCodecTest {

    private static final DecodeLimits LIMITS = new DecodeLimits(32, 10_000);
    private static final ObjectIdentifier FILE1 = ObjectIdentifier.of(ObjectType.FILE, 1);
    private static final DecodeLimits ONE_VALUE = new DecodeLimits(32, 1);

    @Test
    void atomicReadFileMatchesTheCorpus() throws DecodeException {
        // packet-corpus/OM-004 (bacnet-stack): stream access, start 0, 32 octets; answer: end of file, no data.
        assertThat(Hex.hex(FileCodec.encodeAtomicReadFileStream(FILE1, 0, 32, 1476)))
                .isEqualTo("c4028000010e310021200f");
        byte[] ack = Hex.bytes("110e3100600f");
        FileStreamResult r = FileCodec.decodeAtomicReadFileStreamAck(ack, LIMITS);
        assertThat(r.endOfFile()).isTrue();
        assertThat(r.startPosition()).isZero();
        assertThat(r.data().length()).isZero();
        assertThat(FileCodec.encodeAtomicReadFileStreamAck(r, 64)).isEqualTo(ack);
        // A record-access answer to a stream request is refused.
        assertThat(reason(b -> FileCodec.decodeAtomicReadFileRecordAck(b, LIMITS), ack))
                .isEqualTo(RejectReason.INVALID_TAG);
        onlyDecodeExceptions(ack, b -> FileCodec.decodeAtomicReadFileStreamAck(b, LIMITS));
    }

    @Test
    void fileWriteRequests() throws DecodeException {
        assertThat(Hex.hex(FileCodec.encodeAtomicWriteFileStream(FILE1, -1,
                new BACnetValue.OctetString(Hex.bytes("626e6c6162")), 64)))
                .isEqualTo("c4028000010e31ff6505626e6c61620f"); // length 5 takes the extended form
        assertThat(Hex.hex(FileCodec.encodeAtomicWriteFileRecords(FILE1, 2,
                List.of(new BACnetValue.OctetString(Hex.bytes("01")), new BACnetValue.OctetString(new byte[0])), 64)))
                .isEqualTo("c4028000011e31022102610160" + "1f");
        assertThat(Hex.hex(FileCodec.encodeAtomicReadFileRecords(FILE1, 0, 4, 64)))
                .isEqualTo("c4028000011e310021041f");
        assertThat(FileCodec.decodeAtomicWriteFileAck(FileCodec.encodeAtomicWriteFileAck(true, 512),
                true, LIMITS)).isEqualTo(512);
        assertThat(FileCodec.decodeAtomicWriteFileAck(Hex.bytes("1907"), false, LIMITS)).isEqualTo(7);
        // The access method of the answer must be the one requested.
        assertThat(reason(b -> FileCodec.decodeAtomicWriteFileAck(b, true, LIMITS), Hex.bytes("1907")))
                .isEqualTo(RejectReason.INVALID_TAG);
        onlyDecodeExceptions(Hex.bytes("090200"), b -> FileCodec.decodeAtomicWriteFileAck(b, true, LIMITS));
    }

    @Test
    void fileRecordRoundTripAndCountCheck() throws DecodeException {
        FileRecordResult r = new FileRecordResult(false, 3, List.of(new BACnetValue.OctetString(Hex.bytes("0102")),
                new BACnetValue.OctetString(new byte[0])));
        byte[] ack = FileCodec.encodeAtomicReadFileRecordAck(r, 64);
        assertThat(Hex.hex(ack)).isEqualTo("101e3103210262010260" + "1f");
        assertThat(FileCodec.decodeAtomicReadFileRecordAck(ack, LIMITS)).isEqualTo(r);
        // returned-record-count 3 with two records.
        assertThat(reason(b -> FileCodec.decodeAtomicReadFileRecordAck(b, LIMITS),
                Hex.bytes("101e3103210362010260" + "1f"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> FileCodec.decodeAtomicReadFileRecordAck(b, new DecodeLimits(32, 1)), ack))
                .isEqualTo(RejectReason.BUFFER_OVERFLOW);
        onlyDecodeExceptions(ack, b -> FileCodec.decodeAtomicReadFileRecordAck(b, LIMITS));
    }

    @Test
    void atomicReadFileDecodesTheCorpusAndRecordAccess() throws DecodeException {
        // packet-corpus/OM-004 (bacnet-stack): stream access, start 0, 32 octets.
        byte[] corpus = Hex.bytes("c4028000010e310021200f");
        assertThat(FileCodec.decodeAtomicReadFile(corpus, LIMITS))
                .isEqualTo(new FileCodec.FileReadRequest.Stream(FILE1, 0, 32));
        byte[] records = FileCodec.encodeAtomicReadFileRecords(FILE1, -1, 4_294_967_295L, 64);
        assertThat(FileCodec.decodeAtomicReadFile(records, LIMITS))
                .isEqualTo(new FileCodec.FileReadRequest.Records(FILE1, -1, 4_294_967_295L));
        onlyDecodeExceptions(corpus, b -> FileCodec.decodeAtomicReadFile(b, LIMITS));
        onlyDecodeExceptions(records, b -> FileCodec.decodeAtomicReadFile(b, LIMITS));
    }

    @Test
    void atomicReadFileRefusesBadRequests() {
        assertThat(reason(b -> FileCodec.decodeAtomicReadFile(b, LIMITS), Hex.bytes("c402800001")))
                .isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
        assertThat(reason(b -> FileCodec.decodeAtomicReadFile(b, LIMITS), Hex.bytes("c4028000012e2f")))
                .isEqualTo(RejectReason.INVALID_TAG);
        // A count above unsigned32.
        assertThat(reason(b -> FileCodec.decodeAtomicReadFile(b, LIMITS),
                Hex.bytes("c4028000010e3100250501000000000f"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> FileCodec.decodeAtomicReadFile(b, LIMITS),
                Hex.bytes("c4028000010e310021200f00"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
    }

    @Test
    void atomicWriteFileRoundTripsAndChecksTheRecordCount() throws DecodeException {
        BACnetValue.OctetString data = new BACnetValue.OctetString(Hex.bytes("626e6c6162"));
        byte[] stream = Hex.bytes("c4028000010e31ff6505626e6c61620f");
        assertThat(FileCodec.decodeAtomicWriteFile(stream, LIMITS))
                .isEqualTo(new FileCodec.FileWriteRequest.Stream(FILE1, -1, data));
        List<BACnetValue.OctetString> list = List.of(new BACnetValue.OctetString(Hex.bytes("01")),
                new BACnetValue.OctetString(new byte[0]));
        byte[] records = FileCodec.encodeAtomicWriteFileRecords(FILE1, 2, list, 64);
        assertThat(FileCodec.decodeAtomicWriteFile(records, LIMITS))
                .isEqualTo(new FileCodec.FileWriteRequest.Records(FILE1, 2, list));
        // record-count 3 with two records; the records are capped.
        assertThat(reason(b -> FileCodec.decodeAtomicWriteFile(b, LIMITS),
                Hex.bytes("c4028000011e31022103610160" + "1f"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> FileCodec.decodeAtomicWriteFile(b, ONE_VALUE), records))
                .isEqualTo(RejectReason.BUFFER_OVERFLOW);
        assertThat(reason(b -> FileCodec.decodeAtomicWriteFile(b, LIMITS), Hex.bytes("c402800001")))
                .isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
        assertThat(reason(b -> FileCodec.decodeAtomicWriteFile(b, LIMITS), Hex.bytes("c4028000012e2f")))
                .isEqualTo(RejectReason.INVALID_TAG);
        onlyDecodeExceptions(stream, b -> FileCodec.decodeAtomicWriteFile(b, LIMITS));
        onlyDecodeExceptions(records, b -> FileCodec.decodeAtomicWriteFile(b, LIMITS));
    }
}
