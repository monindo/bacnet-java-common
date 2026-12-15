package com.monindo.protocol.bacnet.type;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Every datatype writes and reads back every alternative, through the octets on the wire. */
class DatatypeRoundTripTest {

    @Test
    void theTimeStampDatatypeIsPublic() throws Exception {
        for (TimeStamp stamp : List.of(new TimeStamp.OfTime(new BACnetValue.Time(1, 2, 3, 4)),
                new TimeStamp.OfSequenceNumber(300),
                new TimeStamp.OfDateTime(new BACnetValue.Date(2026, 12, 13, 7), new BACnetValue.Time(1, 2, 3, 4)))) {
            assertThat(Datatypes.TIME_STAMP.decode(overTheWire(Datatypes.TIME_STAMP.encode(stamp)))).isEqualTo(stamp);
        }
    }

    /** A context-tagged BIT STRING is primitive: no opening and closing tags. */
    @Test
    void namedBitStringsUnderAContextTagArePrimitive() throws Exception {
        LogRecord record = new LogRecord(
                new DateTime(new BACnetValue.Date(2026, 12, 13, 7), new BACnetValue.Time(1, 2, 3, 4)),
                new LogDatum.OfLogStatus(new LogStatus(false, true, false)),
                Optional.of(new StatusFlags(true, false, false, true)));
        BACnetValue encoded = LogRecord.TYPE.encode(record);
        List<BACnetValue> fields = ((BACnetValue.ValueList) encoded).values();
        assertThat(fields.get(1)).isEqualTo(new BACnetValue.Constructed(1,
                List.of(new BACnetValue.Context(0, new byte[] {5, 0x40}))));
        assertThat(fields.get(2)).isEqualTo(new BACnetValue.Context(2, new byte[] {4, (byte) 0x90}));
        assertThat(LogRecord.TYPE.decode(overTheWire(encoded))).isEqualTo(record);
    }

    @TestFactory
    Stream<DynamicTest> everyDatatype() {
        List<DynamicTest> tests = new ArrayList<>();
        List<Field> fields = new ArrayList<>(List.of(Codecs.class.getDeclaredFields()));
        fields.addAll(List.of(Handwritten.class.getDeclaredFields()));
        for (Field field : fields) {
            if (!(field.getGenericType() instanceof ParameterizedType type)) {
                continue;
            }
            Class<?> java = (Class<?>) type.getActualTypeArguments()[0];
            tests.add(DynamicTest.dynamicTest(java.getSimpleName(), () -> {
                field.setAccessible(true);
                @SuppressWarnings("unchecked")
                Datatype<Object> datatype = (Datatype<Object>) field.get(null);
                List<Object> samples = samples(java);
                for (Object sample : samples) {
                    assertThat(datatype.decode(overTheWire(datatype.encode(sample)))).isEqualTo(sample);
                }
                // A value of no octets, or an untagged list with nothing around it, has no boundary in a list.
                List<Object> delimited = java == ComplexEventTypeNotification.class ? List.of() : samples.stream()
                        .filter(v -> !Fields.elements(datatype.encode(v)).isEmpty()).toList();
                Datatype<List<Object>> list = Datatypes.listOf(datatype);
                assertThat(list.decode(overTheWire(list.encode(delimited)))).isEqualTo(delimited);
                assertThat(list.decode(overTheWire(list.encode(List.of())))).isEmpty();
            }));
        }
        assertThat(tests).hasSizeGreaterThan(150);
        return tests.stream();
    }

    /**
     * Each decoder gets every encoding of every datatype, whole, cut and rotated, and values of no datatype: it reads
     * them or fails with a protocol error, never with another exception.
     */
    @Test
    void aDecoderOnlyFailsWithAProtocolError() throws Exception {
        List<Datatype<Object>> datatypes = new ArrayList<>();
        List<BACnetValue> inputs = new ArrayList<>();
        for (Field field : codecFields()) {
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Datatype<Object> datatype = (Datatype<Object>) field.get(null);
            datatypes.add(datatype);
            Class<?> java = (Class<?>) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0];
            for (Object sample : samples(java)) {
                List<BACnetValue> elements = Fields.elements(datatype.encode(sample));
                inputs.add(Fields.value(elements));
                for (int n = 0; n < Math.min(elements.size(), 8); n++) {
                    inputs.add(new BACnetValue.ValueList(elements.subList(0, n)));
                    List<BACnetValue> rotated = new ArrayList<>(elements.subList(n, elements.size()));
                    rotated.addAll(elements.subList(0, n));
                    inputs.add(Fields.value(rotated));
                }
            }
        }
        for (int tag : new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 99}) {
            inputs.add(new BACnetValue.Context(tag, new byte[0]));
            inputs.add(new BACnetValue.Context(tag, new byte[] {1, 2, 3, 4, 5}));
            inputs.add(new BACnetValue.Constructed(tag, List.of()));
            inputs.add(new BACnetValue.Constructed(tag, List.of(new BACnetValue.Unsigned(1))));
        }
        inputs.add(BACnetValue.Null.INSTANCE);
        inputs.add(new BACnetValue.Unsigned(Long.MAX_VALUE));
        int accepted = 0;
        for (Datatype<Object> datatype : datatypes) {
            Codec<?> codec = datatype instanceof Codec<?> c ? c : null;
            for (BACnetValue input : inputs) {
                if (codec != null) {
                    codec.starts(input);
                }
                try {
                    datatype.decode(input);
                    accepted++;
                } catch (BACnetProtocolException e) {
                    assertThat(e.getMessage()).isNotBlank();
                }
            }
        }
        assertThat(accepted).isPositive();
    }

    static List<Field> codecFields() {
        List<Field> fields = new ArrayList<>(List.of(Codecs.class.getDeclaredFields()));
        fields.addAll(List.of(Handwritten.class.getDeclaredFields()));
        fields.removeIf(f -> !(f.getGenericType() instanceof ParameterizedType));
        return fields;
    }

    @Test
    void theGenericValueOfAWrongFormIsRefused() {
        assertThatThrownBy(() -> DateTime.TYPE.decode(new BACnetValue.Unsigned(1)))
                .isInstanceOf(BACnetProtocolException.class);
        assertThatThrownBy(() -> DateRange.TYPE.decode(new BACnetValue.Date(2026, 1, 1, 4)))
                .isInstanceOf(BACnetProtocolException.class);
    }

    @Test
    void anUnknownAlternativeKeepsWhatWasReceived() throws Exception {
        BACnetValue received = new BACnetValue.Context(99, new byte[] {1, 2});
        Recipient recipient = Recipient.TYPE.decode(received);
        assertThat(recipient).isEqualTo(new Recipient.Unknown(received));
        assertThat(Recipient.TYPE.encode(recipient)).isEqualTo(received);
    }

    @Test
    void thePropertyTableFollowsTheObjectTypeAndTheArrayIndex() {
        assertThat(PropertyDatatypes.of(ObjectType.ANALOG_INPUT, PropertyIdentifier.PRESENT_VALUE).orElseThrow())
                .isSameAs(Datatypes.REAL);
        assertThat(PropertyDatatypes.of(ObjectType.SCHEDULE, PropertyIdentifier.PRESENT_VALUE).orElseThrow())
                .isSameAs(Datatypes.ANY);
        assertThat(PropertyDatatypes.of(ObjectType.DEVICE, PropertyIdentifier.OBJECT_LIST, OptionalLong.of(0))
                .orElseThrow()).isSameAs(Datatypes.UNSIGNED);
        assertThat(PropertyDatatypes.of(ObjectType.DEVICE, PropertyIdentifier.OBJECT_LIST, OptionalLong.of(3))
                .orElseThrow()).isSameAs(Datatypes.OBJECT_IDENTIFIER);
        assertThat(PropertyDatatypes.of(ObjectType.DEVICE, PropertyIdentifier.OBJECT_NAME, OptionalLong.of(1)))
                .isEmpty();
        assertThat(PropertyDatatypes.of(ObjectType.DEVICE, PropertyIdentifier.of(4_000_000))).isEmpty();
        for (PropertyIdentifier property : PropertyIdentifier.known()) {
            PropertyDatatypes.of(ObjectType.DEVICE, property).ifPresent(d -> assertThat(d.name()).isNotBlank());
        }
    }

    private static BACnetValue overTheWire(BACnetValue value) throws DecodeException {
        ByteWriter w = new ByteWriter(65_536);
        ValueCodec.encode(w, value);
        return Fields.value(ValueCodec.decodeAll(new ByteReader(w.toByteArray()), DecodeLimits.DEFAULT));
    }

    // ---- samples ------------------------------------------------------------------------------------------------

    /** Every alternative of a choice; for a record, one with every optional field and one without any. */
    static List<Object> samples(Class<?> type) throws Exception {
        if (type == PropertyReference.class) {
            return List.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                    PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 3));
        }
        if (type.isSealed()) {
            List<Object> all = new ArrayList<>();
            for (Class<?> alternative : type.getPermittedSubclasses()) {
                if (!alternative.getSimpleName().equals("Unknown")) {
                    all.addAll(samples(alternative));
                }
            }
            return all;
        }
        if (type.isRecord()) {
            return List.of(sample(type, true), sample(type, false));
        }
        return List.of(sample(type, true));
    }

    private static Object sample(Type type, boolean full) throws Exception {
        if (type instanceof ParameterizedType p) {
            Type element = p.getActualTypeArguments()[0];
            if (p.getRawType() == Optional.class) {
                return full ? Optional.of(sample(element, full)) : Optional.empty();
            }
            if (p.getRawType() == java.util.Set.class) {
                // the unnamed bits of a bit string of a fixed size: a vendor's bit
                return full ? java.util.Set.of(40) : java.util.Set.of();
            }
            return List.of(sample(element, full), sample(element, false));
        }
        Class<?> c = (Class<?>) type;
        ObjectIdentifier object = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 7);
        if (c == boolean.class || c == Boolean.class) {
            return true;
        }
        if (c == int.class) {
            return 5;
        }
        if (c == long.class || c == Long.class) {
            return 5L;
        }
        if (c == float.class || c == Float.class) {
            return 1.5f;
        }
        if (c == double.class || c == Double.class) {
            return 2.5;
        }
        if (c == BACnetValue.class) {
            return new BACnetValue.Unsigned(9);
        }
        if (c == BACnetValue.Null.class) {
            return BACnetValue.Null.INSTANCE;
        }
        if (c == BACnetValue.OctetString.class) {
            return new BACnetValue.OctetString(new byte[] {1, 2, 3});
        }
        if (c == BACnetValue.CharacterString.class) {
            return BACnetValue.CharacterString.of("x");
        }
        if (c == BACnetValue.BitString.class) {
            return new BACnetValue.BitString(true, false, true);
        }
        if (c == BACnetValue.Date.class) {
            return new BACnetValue.Date(2026, 12, 13, 7);
        }
        if (c == BACnetValue.Time.class) {
            return new BACnetValue.Time(10, 30, 0, 0);
        }
        if (c == ObjectIdentifier.class) {
            return object;
        }
        if (c == ObjectType.class) {
            return ObjectType.DEVICE;
        }
        if (c == PropertyIdentifier.class) {
            return PropertyIdentifier.PRESENT_VALUE;
        }
        if (c == EventState.class) {
            return EventState.OFFNORMAL;
        }
        if (c == EventType.class) {
            return EventType.OUT_OF_RANGE;
        }
        if (c == NotifyType.class) {
            return NotifyType.EVENT;
        }
        if (c == Segmentation.class) {
            return Segmentation.BOTH;
        }
        if (c == BACnetError.class) {
            return new BACnetError(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY);
        }
        if (c == EventTransitions.class) {
            return EventTransitions.ALL;
        }
        if (c == TimeStamp.class) {
            return new TimeStamp.OfSequenceNumber(4);
        }
        if (c == PropertyReference.class) {
            return PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
        }
        if (c == PropertyValue.class) {
            return PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                    new BACnetValue.Real(1));
        }
        if (c == ReadAccessSpecification.class) {
            return ReadAccessSpecification.of(object, PropertyIdentifier.PRESENT_VALUE);
        }
        if (c == WriteAccessSpecification.class) {
            return WriteAccessSpecification.of(object, (PropertyValue) sample(PropertyValue.class, full));
        }
        if (c.isSealed()) {
            List<Object> all = samples(c);
            return all.get(full ? 0 : all.size() - 1);
        }
        RecordComponent[] components = c.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] args = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            args[i] = sample(components[i].getGenericType(), full);
        }
        var constructor = c.getDeclaredConstructor(types);
        constructor.setAccessible(true);
        return constructor.newInstance(args);
    }
}
