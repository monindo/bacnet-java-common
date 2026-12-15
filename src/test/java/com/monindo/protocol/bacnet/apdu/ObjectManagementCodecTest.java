package com.monindo.protocol.bacnet.apdu;

import static com.monindo.protocol.bacnet.apdu.DecodeChecks.onlyDecodeExceptions;
import static com.monindo.protocol.bacnet.apdu.DecodeChecks.reason;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Hex;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * CreateObject and DeleteObject codecs, with the CreateObject error: corpus and hand-built encodings, round trips, decoder strictness.
 */
class ObjectManagementCodecTest {

    private static final DecodeLimits LIMITS = new DecodeLimits(32, 10_000);
    private static final ObjectIdentifier AV2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
    private static final ObjectIdentifier FILE1 = ObjectIdentifier.of(ObjectType.FILE, 1);
    private static final DecodeLimits ONE_VALUE = new DecodeLimits(32, 1);
    private static final ObjectIdentifier DEV = ObjectIdentifier.of(ObjectType.DEVICE, 1234);

    @Test
    void createAndDeleteObjectMatchTheCorpus() throws DecodeException {
        // packet-corpus/OM-001 (bacnet-stack): CreateObject analog-value with object-name "bnlab-av-new".
        byte[] request = ObjectManagementCodec.encodeCreateObject(ObjectType.ANALOG_VALUE,
                List.of(PropertyValue.of(PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
                        BACnetValue.CharacterString.of("bnlab-av-new"))), 1476);
        assertThat(Hex.hex(request)).isEqualTo("0e09020f1e094d2e750d00626e6c61622d61762d6e65772f1f");
        assertThat(ObjectManagementCodec.decodeCreateObjectAck(Hex.bytes("c400800002"), LIMITS)).isEqualTo(AV2);
        assertThat(Hex.hex(ObjectManagementCodec.encodeCreateObjectAck(AV2))).isEqualTo("c400800002");
        assertThat(Hex.hex(ObjectManagementCodec.encodeDeleteObject(AV2))).isEqualTo("c400800002");
    }

    @Test
    void createObjectErrorCarriesTheFirstFailedElement() throws DecodeException {
        // packet-corpus/OM-001 (bacnet4j): object / dynamic-creation-not-supported, element 0.
        byte[] corpus = Hex.bytes("0e910191040f1900");
        ErrorCodec.ErrorInfo info = ErrorCodec.decodeError(ServiceChoice.CREATE_OBJECT, corpus, LIMITS);
        assertThat(info.error()).isEqualTo(new BACnetError(ErrorClass.OBJECT, ErrorCode.DYNAMIC_CREATION_NOT_SUPPORTED));
        assertThat(info.firstFailedElement()).isZero();
        assertThat(ObjectManagementCodec.encodeCreateObjectError(info.error(), 0)).isEqualTo(corpus);
        assertThat(ErrorCodec.decodeError(ServiceChoice.CREATE_OBJECT,
                ObjectManagementCodec.encodeCreateObjectError(info.error(), 3), LIMITS).firstFailedElement()).isEqualTo(3);
        // A plain error for CreateObject has no element; another service's plain error neither.
        assertThat(ErrorCodec.decodeError(ServiceChoice.CREATE_OBJECT, Hex.bytes("91019104"), LIMITS)
                .firstFailedElement()).isEqualTo(-1);
        assertThat(reason(b -> ErrorCodec.decodeError(ServiceChoice.CREATE_OBJECT, b, LIMITS),
                Hex.bytes("0e910191040f190000"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        onlyDecodeExceptions(corpus, b -> ErrorCodec.decodeError(ServiceChoice.CREATE_OBJECT, b, LIMITS));
    }

    @Test
    void createObjectByIdentifierWithPriority() {
        byte[] b = ObjectManagementCodec.encodeCreateObject(AV2, List.of(new PropertyValue(
                PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), new BACnetValue.Real(1.5f),
                com.monindo.protocol.bacnet.Priority.of(8))), 64);
        assertThat(Hex.hex(b)).isEqualTo("0e1c008000020f1e09552e443fc000002f39081f");
        assertThat(Hex.hex(ObjectManagementCodec.encodeCreateObject(AV2, List.of(), 64))).isEqualTo("0e1c008000020f");
    }

    @Test
    void createObjectDecodesTheCorpusAndKeepsPrioritiesRaw() throws DecodeException {
        // packet-corpus/OM-001 (bacnet-stack): CreateObject analog-value with object-name "bnlab-av-new".
        byte[] corpus = Hex.bytes("0e09020f1e094d2e750d00626e6c61622d61762d6e65772f1f");
        ObjectManagementCodec.CreateObjectRequest byType = ObjectManagementCodec.decodeCreateObject(corpus, LIMITS);
        assertThat(byType.type()).isEqualTo(ObjectType.ANALOG_VALUE);
        assertThat(byType.object()).isNull();
        assertThat(byType.initialValues()).containsExactly(new ObjectManagementCodec.InitialValue(
                PropertyReference.of(PropertyIdentifier.OBJECT_NAME), BACnetValue.CharacterString.of("bnlab-av-new"),
                -1));

        byte[] byId = ObjectManagementCodec.encodeCreateObject(AV2, List.of(new PropertyValue(
                PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), new BACnetValue.Real(1.5f), Priority.of(8)),
                PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 3), BACnetValue.Null.INSTANCE)),
                64);
        ObjectManagementCodec.CreateObjectRequest r = ObjectManagementCodec.decodeCreateObject(byId, LIMITS);
        assertThat(r.type()).isNull();
        assertThat(r.object()).isEqualTo(AV2);
        assertThat(r.initialValues()).containsExactly(
                new ObjectManagementCodec.InitialValue(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                        new BACnetValue.Real(1.5f), 8),
                new ObjectManagementCodec.InitialValue(PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 3),
                        BACnetValue.Null.INSTANCE, -1));
        assertThat(ObjectManagementCodec.decodeCreateObject(Hex.bytes("0e1c008000020f"), LIMITS).initialValues()).isEmpty();
        // Priority 17 is decoded as it is: the responder answers it with a CreateObject-Error.
        assertThat(ObjectManagementCodec.decodeCreateObject(Hex.bytes("0e1c008000020f1e09552e443fc000002f39111f"), LIMITS)
                .initialValues().get(0).priority()).isEqualTo(17);
        onlyDecodeExceptions(corpus, b -> ObjectManagementCodec.decodeCreateObject(b, LIMITS));
        onlyDecodeExceptions(byId, b -> ObjectManagementCodec.decodeCreateObject(b, LIMITS));
        assertThat(reason(b -> ObjectManagementCodec.decodeCreateObject(b, ONE_VALUE), byId))
                .isEqualTo(RejectReason.BUFFER_OVERFLOW);
    }

    @Test
    void createObjectRefusesBadSpecifiers() {
        // object type 1024 (above the 10-bit range); context tag 2 in the specifier; trailing data.
        assertThat(reason(b -> ObjectManagementCodec.decodeCreateObject(b, LIMITS), Hex.bytes("0e0a04000f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> ObjectManagementCodec.decodeCreateObject(b, LIMITS), Hex.bytes("0e29020f")))
                .isEqualTo(RejectReason.INVALID_TAG);
        assertThat(reason(b -> ObjectManagementCodec.decodeCreateObject(b, LIMITS), Hex.bytes("0e1c008000020f00")))
                .isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        assertThat(reason(b -> ObjectManagementCodec.decodeCreateObject(b, LIMITS), new byte[0]))
                .isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
    }

    @Test
    void deleteObjectDecodesTheCorpus() throws DecodeException {
        // packet-corpus/OM-001: DeleteObject analog-value 2.
        byte[] corpus = Hex.bytes("c400800002");
        assertThat(ObjectManagementCodec.decodeDeleteObject(corpus, LIMITS)).isEqualTo(AV2);
        assertThat(ObjectManagementCodec.decodeDeleteObject(ObjectManagementCodec.encodeDeleteObject(DEV), LIMITS))
                .isEqualTo(DEV);
        assertThat(reason(b -> ObjectManagementCodec.decodeDeleteObject(b, LIMITS), Hex.bytes("c40080000200")))
                .isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        assertThat(reason(b -> ObjectManagementCodec.decodeDeleteObject(b, LIMITS), new byte[0]))
                .isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
        assertThat(reason(b -> ObjectManagementCodec.decodeDeleteObject(b, LIMITS), Hex.bytes("0c00800002")))
                .isEqualTo(RejectReason.INVALID_PARAMETER_DATA_TYPE);
        onlyDecodeExceptions(corpus, b -> ObjectManagementCodec.decodeDeleteObject(b, LIMITS));
    }

    @Test
    void requestCarriersKeepTheirInvariants() {
        assertThat(new ObjectManagementCodec.CreateObjectRequest(ObjectType.FILE, null, List.of()).object()).isNull();
        assertThatThrownBy(() -> new ObjectManagementCodec.CreateObjectRequest(ObjectType.FILE, FILE1, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ObjectManagementCodec.CreateObjectRequest(null, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new FileCodec.FileWriteRequest.Records(FILE1, 0, new ArrayList<>()).records())
                .isUnmodifiable();
    }
}
