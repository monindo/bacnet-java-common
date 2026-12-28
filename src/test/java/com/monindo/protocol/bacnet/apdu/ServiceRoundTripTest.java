package com.monindo.protocol.bacnet.apdu;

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
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * The client's service encoders against the server's decoders, and the server's encoders against the client's
 * decoders: both sides live in this module, so each checks the other. Every encoding is also truncated at every
 * length to check that a short input is refused with {@link DecodeException} only.
 */
class ServiceRoundTripTest {

    private static final DecodeLimits LIMITS = new DecodeLimits(32, 10_000);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final ObjectIdentifier DEV = ObjectIdentifier.of(ObjectType.DEVICE, 1234);
    private static final PropertyReference PV = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
    private static final PropertyReference LIST3 = PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 3);

    @FunctionalInterface
    interface Decoder {
        Object decode(byte[] params) throws DecodeException;
    }

    /** Every strict prefix either decodes to something else or is refused with DecodeException only. */
    private static void truncations(byte[] full, Decoder decoder) {
        for (int n = 0; n < full.length; n++) {
            byte[] prefix = Arrays.copyOf(full, n);
            try {
                decoder.decode(prefix);
            } catch (DecodeException expected) {
                // refused: fine
            }
        }
    }

    @Test
    void readProperty() throws DecodeException {
        byte[] req = PropertyCodec.encodeReadProperty(AV1, LIST3, 64);
        PropertyCodec.ReadRequest r = PropertyCodec.decodeReadProperty(req, LIMITS);
        assertThat(r.object()).isEqualTo(AV1);
        assertThat(r.reference()).isEqualTo(LIST3);
        truncations(req, b -> PropertyCodec.decodeReadProperty(b, LIMITS));

        byte[] ack = PropertyCodec.encodeReadPropertyAck(AV1, PV, new BACnetValue.Real(21.5f), 1476);
        PropertyCodec.ReadPropertyAck a = PropertyCodec.decodeReadPropertyAck(ack, LIMITS);
        assertThat(a.object()).isEqualTo(AV1);
        assertThat(a.property()).isEqualTo(PropertyIdentifier.PRESENT_VALUE);
        assertThat(a.arrayIndex()).isEmpty();
        assertThat(ApduParams.toValue(a.values())).isEqualTo(new BACnetValue.Real(21.5f));
        truncations(ack, b -> PropertyCodec.decodeReadPropertyAck(b, LIMITS));

        BACnetValue list = new BACnetValue.ValueList(List.of(new BACnetValue.Unsigned(1), BACnetValue.Null.INSTANCE));
        byte[] arrayAck = PropertyCodec.encodeReadPropertyAck(AV1, LIST3, list, 1476);
        PropertyCodec.ReadPropertyAck b = PropertyCodec.decodeReadPropertyAck(arrayAck, LIMITS);
        assertThat(b.arrayIndex()).hasValue(3);
        assertThat(ApduParams.toValue(b.values())).isEqualTo(list);
        assertThat(ApduParams.toValue(List.of())).isEqualTo(new BACnetValue.ValueList(List.of()));
    }

    @Test
    void readPropertyMultiple() throws DecodeException {
        ObjectIdentifier bi = ObjectIdentifier.of(ObjectType.BINARY_INPUT, 7);
        byte[] req = PropertyCodec.encodeReadPropertyMultiple(List.of(
                ReadAccessSpecification.of(AV1, PV, LIST3),
                ReadAccessSpecification.of(bi, PropertyIdentifier.OBJECT_NAME)), 1476);
        List<PropertyCodec.ObjectReads> reads = PropertyCodec.decodeReadPropertyMultiple(req, LIMITS);
        assertThat(reads).containsExactly(new PropertyCodec.ObjectReads(AV1, List.of(PV, LIST3)),
                new PropertyCodec.ObjectReads(bi, List.of(PropertyReference.of(PropertyIdentifier.OBJECT_NAME))));
        truncations(req, b -> PropertyCodec.decodeReadPropertyMultiple(b, LIMITS));
        assertThatThrownBy(() -> PropertyCodec.decodeReadPropertyMultiple(new byte[0], LIMITS))
                .isInstanceOf(DecodeException.class);

        List<PropertyResult> results = List.of(
                PropertyResult.success(AV1, PV, new BACnetValue.Real(1.5f)),
                PropertyResult.failure(AV1, LIST3, new BACnetError(ErrorClass.PROPERTY, ErrorCode.INVALID_ARRAY_INDEX)),
                PropertyResult.success(bi, PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
                        BACnetValue.CharacterString.of("Door")));
        byte[] ack = PropertyCodec.encodeReadPropertyMultipleAck(List.of(
                new PropertyCodec.ObjectResults(AV1, results.subList(0, 2)),
                new PropertyCodec.ObjectResults(bi, results.subList(2, 3))), 1476);
        assertThat(PropertyCodec.decodeReadPropertyMultipleAck(ack, LIMITS)).isEqualTo(results);
        truncations(ack, b -> PropertyCodec.decodeReadPropertyMultipleAck(b, LIMITS));
    }

    @Test
    void oneReadAccessResultPerSpecificationEvenForTheSameObject() throws DecodeException {
        // Found in the lab (plc4go asks for AI1 Present_Value and AI1 Units as two specifications and expects two
        // results): consecutive specifications for one object were merged into one ReadAccessResult.
        PropertyResult pv = PropertyResult.success(AV1, PV, new BACnetValue.Real(1.5f));
        PropertyResult units = PropertyResult.success(AV1, PropertyReference.of(PropertyIdentifier.UNITS),
                new BACnetValue.Enumerated(95));
        byte[] ack = PropertyCodec.encodeReadPropertyMultipleAck(List.of(
                new PropertyCodec.ObjectResults(AV1, List.of(pv)),
                new PropertyCodec.ObjectResults(AV1, List.of(units)),
                new PropertyCodec.ObjectResults(AV1, List.of())), 1476);
        ByteWriter one = new ByteWriter(8);
        ValueCodec.writeContextObjectId(one, 0, AV1);
        byte[] objectTag = one.toByteArray();
        int occurrences = 0;
        for (int i = 0; i + objectTag.length <= ack.length; i++) {
            if (java.util.Arrays.equals(ack, i, i + objectTag.length, objectTag, 0, objectTag.length)) {
                occurrences++;
            }
        }
        assertThat(occurrences).as("one object identifier per ReadAccessResult").isEqualTo(3);
        assertThat(PropertyCodec.decodeReadPropertyMultipleAck(ack, LIMITS)).containsExactly(pv, units);
    }

    @Test
    void aReadAccessResultWithoutItsListOfResultsIsRead() throws DecodeException {
        // The list of results of an object is optional: a device can answer an object with its identifier alone.
        PropertyResult pv = PropertyResult.success(AV1, PV, new BACnetValue.Real(1.5f));
        ByteWriter w = new ByteWriter(64);
        ValueCodec.writeContextObjectId(w, 0, ObjectIdentifier.of(ObjectType.BINARY_INPUT, 7));
        w.bytes(PropertyCodec.encodeReadPropertyMultipleAck(List.of(
                new PropertyCodec.ObjectResults(AV1, List.of(pv))), 1476));
        ValueCodec.writeContextObjectId(w, 0, ObjectIdentifier.of(ObjectType.BINARY_INPUT, 8));
        byte[] ack = w.toByteArray();
        assertThat(PropertyCodec.decodeReadPropertyMultipleAck(ack, LIMITS)).containsExactly(pv);
        truncations(ack, b -> PropertyCodec.decodeReadPropertyMultipleAck(b, LIMITS));
    }

    @Test
    void writePropertyAndWritePropertyMultiple() throws DecodeException {
        byte[] wp = PropertyCodec.encodeWriteProperty(AV1, PV, new BACnetValue.Real(3f), Priority.of(8), 1476);
        PropertyCodec.WriteRequest w = PropertyCodec.decodeWriteProperty(wp, LIMITS);
        assertThat(w).isEqualTo(new PropertyCodec.WriteRequest(AV1, PV, new BACnetValue.Real(3f), 8));
        truncations(wp, b -> PropertyCodec.decodeWriteProperty(b, LIMITS));
        byte[] noPriority = PropertyCodec.encodeWriteProperty(AV1, LIST3, BACnetValue.Null.INSTANCE, null, 1476);
        assertThat(PropertyCodec.decodeWriteProperty(noPriority, LIMITS).priority()).isEqualTo(-1);

        ObjectIdentifier bo = ObjectIdentifier.of(ObjectType.BINARY_OUTPUT, 2);
        byte[] wpm = PropertyCodec.encodeWritePropertyMultiple(List.of(
                WriteAccessSpecification.of(AV1, PropertyValue.of(PV, new BACnetValue.Real(4f)),
                        new PropertyValue(LIST3, new BACnetValue.Real(5f), Priority.of(3))),
                WriteAccessSpecification.of(bo, PropertyValue.of(PV, new BACnetValue.Enumerated(1)))),
                Priority.of(12), 1476);
        List<PropertyCodec.WriteRequest> writes = PropertyCodec.decodeWritePropertyMultiple(wpm, LIMITS);
        assertThat(writes).hasSize(3);
        assertThat(writes.get(0).priority()).isEqualTo(12);
        assertThat(writes.get(1).priority()).isEqualTo(3);
        assertThat(writes.get(1).reference()).isEqualTo(LIST3);
        assertThat(writes.get(2).object()).isEqualTo(bo);
        truncations(wpm, b -> PropertyCodec.decodeWritePropertyMultiple(b, LIMITS));
    }

    @Test
    void errors() throws DecodeException {
        BACnetError denied = new BACnetError(ErrorClass.PROPERTY, ErrorCode.WRITE_ACCESS_DENIED);
        byte[] plain = ErrorCodec.encodeError(denied);
        ErrorCodec.ErrorInfo info = ErrorCodec.decodeError(ServiceChoice.WRITE_PROPERTY, plain, LIMITS);
        assertThat(info.error()).isEqualTo(denied);
        assertThat(info.firstFailedWrite()).isNull();
        truncations(plain, b -> ErrorCodec.decodeError(ServiceChoice.WRITE_PROPERTY, b, LIMITS));

        byte[] wpm = PropertyCodec.encodeWritePropertyMultipleError(denied, AV1, LIST3);
        ErrorCodec.ErrorInfo multi = ErrorCodec.decodeError(ServiceChoice.WRITE_PROPERTY_MULTIPLE, wpm, LIMITS);
        assertThat(multi.error()).isEqualTo(denied);
        assertThat(multi.firstFailedWrite().object()).isEqualTo(AV1);
        assertThat(multi.firstFailedWrite().property()).isEqualTo(LIST3);
        truncations(wpm, b -> ErrorCodec.decodeError(ServiceChoice.WRITE_PROPERTY_MULTIPLE, b, LIMITS));
        // Another service with a complex error: class and code are kept, the rest ignored.
        assertThat(ErrorCodec.decodeError(ServiceChoice.READ_PROPERTY, wpm, LIMITS).error()).isEqualTo(denied);
    }

    @Test
    void subscriptions() throws DecodeException {
        byte[] cov = CovCodec.encodeSubscribeCov(77, AV1, true, 600);
        assertThat(CovCodec.decodeSubscribeCov(cov, LIMITS))
                .isEqualTo(new CovCodec.SubscribeRequest(77, AV1, true, 600, null, null));
        truncations(cov, b -> CovCodec.decodeSubscribeCov(b, LIMITS));

        byte[] covProperty = CovCodec.encodeSubscribeCovProperty(78, AV1, false, 0, LIST3, 0.5f);
        CovCodec.SubscribeRequest s = CovCodec.decodeSubscribeCovProperty(covProperty, LIMITS);
        assertThat(s).isEqualTo(new CovCodec.SubscribeRequest(78, AV1, false, 0, LIST3, 0.5f));
        assertThat(s.cancellation()).isFalse();
        truncations(covProperty, b -> CovCodec.decodeSubscribeCovProperty(b, LIMITS));
        byte[] noIncrement = CovCodec.encodeSubscribeCovProperty(79, AV1, true, 60, PV, null);
        assertThat(CovCodec.decodeSubscribeCovProperty(noIncrement, LIMITS).covIncrement()).isNull();

        // A cancellation: process id and object only.
        byte[] cancel = Arrays.copyOf(cov, cov.length - 5); // drops confirmed (2 octets) and lifetime (3)
        assertThat(CovCodec.decodeSubscribeCov(cancel, LIMITS).cancellation()).isTrue();
    }

    @Test
    void covNotifications() throws DecodeException {
        List<PropertyValue> values = List.of(PropertyValue.of(PV, new BACnetValue.Real(9f)),
                PropertyValue.of(PropertyReference.of(PropertyIdentifier.STATUS_FLAGS),
                        new BACnetValue.BitString(false, true, false, false)));
        byte[] n = CovCodec.encodeCovNotification(5, DEV, AV1, 120, values, 1476);
        CovCodec.CovNotificationData d = CovCodec.decodeCovNotification(n, LIMITS);
        assertThat(d.subscriberProcessId()).isEqualTo(5);
        assertThat(d.initiatingDevice()).isEqualTo(DEV);
        assertThat(d.monitoredObject()).isEqualTo(AV1);
        assertThat(d.timeRemaining()).isEqualTo(120);
        assertThat(d.values()).hasSize(2);
        assertThat(d.values().get(0).value()).isEqualTo(new BACnetValue.Real(9f));
        truncations(n, b -> CovCodec.decodeCovNotification(b, LIMITS));
    }

    @Test
    void discovery() throws DecodeException {
        byte[] whoIs = DiscoveryCodec.encodeWhoIs(10, 20);
        assertThat(DiscoveryCodec.decodeWhoIs(whoIs, LIMITS))
                .isEqualTo(new DiscoveryCodec.WhoIs(OptionalLong.of(10), OptionalLong.of(20)));
        assertThat(DiscoveryCodec.decodeWhoIs(DiscoveryCodec.encodeWhoIs(-1, -1), LIMITS))
                .isEqualTo(new DiscoveryCodec.WhoIs(OptionalLong.empty(), OptionalLong.empty()));
        truncations(whoIs, b -> DiscoveryCodec.decodeWhoIs(b, LIMITS));

        byte[] iAm = DiscoveryCodec.encodeIAm(DEV, 1476, 0, 999);
        assertThat(DiscoveryCodec.decodeIAm(iAm, LIMITS)).isEqualTo(new DiscoveryCodec.IAm(DEV, 1476, 0, 999));
        truncations(iAm, b -> DiscoveryCodec.decodeIAm(b, LIMITS));

        BACnetValue.CharacterString name = BACnetValue.CharacterString.of("Outside air");
        byte[] byName = DiscoveryCodec.encodeWhoHas(null, name, 1476);
        DiscoveryCodec.WhoHas wh = DiscoveryCodec.decodeWhoHas(byName, LIMITS);
        assertThat(wh.object()).isNull();
        assertThat(wh.name()).isEqualTo(name);
        assertThat(wh.low()).isEmpty();
        truncations(byName, b -> DiscoveryCodec.decodeWhoHas(b, LIMITS));
        byte[] byId = DiscoveryCodec.encodeWhoHas(AV1, null, 1476);
        assertThat(DiscoveryCodec.decodeWhoHas(byId, LIMITS).object()).isEqualTo(AV1);

        byte[] iHave = DiscoveryCodec.encodeIHave(DEV, AV1, name);
        assertThat(DiscoveryCodec.decodeIHave(iHave, LIMITS)).isEqualTo(new DiscoveryCodec.IHave(DEV, AV1, name));
        truncations(iHave, b -> DiscoveryCodec.decodeIHave(b, LIMITS));
    }

    @Test
    void trailingOctetsAreRefused() {
        byte[] rp = PropertyCodec.encodeReadProperty(AV1, PV, 64);
        byte[] longer = Arrays.copyOf(rp, rp.length + 1);
        longer[rp.length] = 0x21;
        assertThatThrownBy(() -> PropertyCodec.decodeReadProperty(longer, LIMITS))
                .isInstanceOf(DecodeException.class);
        byte[] iAm = DiscoveryCodec.encodeIAm(DEV, 1476, 0, 999);
        byte[] longIAm = Arrays.copyOf(iAm, iAm.length + 2);
        longIAm[iAm.length] = 0x21;
        assertThatThrownBy(() -> DiscoveryCodec.decodeIAm(longIAm, LIMITS)).isInstanceOf(DecodeException.class);
    }
}
