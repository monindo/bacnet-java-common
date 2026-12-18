package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.codec.Tag;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The datatypes of the primitive values, and of lists of any datatype. Each constructed datatype has its own
 * {@code TYPE} constant, such as {@link DateTime#TYPE}. {@link PropertyDatatypes} gives the datatype of a standard
 * property.
 */
public final class Datatypes {

    /** NULL, as {@link BACnetValue.Null}. */
    public static final Datatype<BACnetValue.Null> NULL = new Primitive<>("Null", Tag.NULL,
            BACnetValue.Null.class, v -> v, v -> v);
    /** BOOLEAN. */
    public static final Datatype<Boolean> BOOLEAN = new Primitive<>("Boolean", Tag.BOOLEAN, BACnetValue.Bool.class,
            BACnetValue.Bool::value, BACnetValue.Bool::new);
    /** Unsigned; a negative {@code long} stands for a value of 2^63 or more. */
    public static final Datatype<Long> UNSIGNED = new Primitive<>("Unsigned", Tag.UNSIGNED,
            BACnetValue.Unsigned.class, BACnetValue.Unsigned::value, BACnetValue.Unsigned::new);
    /** INTEGER. */
    public static final Datatype<Long> INTEGER = new Primitive<>("Integer", Tag.SIGNED, BACnetValue.Signed.class,
            BACnetValue.Signed::value, BACnetValue.Signed::new);
    /** REAL. */
    public static final Datatype<Float> REAL = new Primitive<>("Real", Tag.REAL, BACnetValue.Real.class,
            BACnetValue.Real::value, BACnetValue.Real::new);
    /** Double. */
    public static final Datatype<Double> DOUBLE = new Primitive<>("Double", Tag.DOUBLE, BACnetValue.DoubleValue.class,
            BACnetValue.DoubleValue::value, BACnetValue.DoubleValue::new);
    /** OCTET STRING. */
    public static final Datatype<BACnetValue.OctetString> OCTET_STRING = new Primitive<>("OctetString",
            Tag.OCTET_STRING, BACnetValue.OctetString.class, v -> v, v -> v);
    /** CharacterString, with its character set. */
    public static final Datatype<BACnetValue.CharacterString> CHARACTER_STRING = new Primitive<>("CharacterString",
            Tag.CHARACTER_STRING, BACnetValue.CharacterString.class, v -> v, v -> v);
    /** BIT STRING. */
    public static final Datatype<BACnetValue.BitString> BIT_STRING = new Primitive<>("BitString", Tag.BIT_STRING,
            BACnetValue.BitString.class, v -> v, v -> v);
    /** ENUMERATED, as its number. */
    public static final Datatype<Long> ENUMERATED = new Primitive<>("Enumerated", Tag.ENUMERATED,
            BACnetValue.Enumerated.class, BACnetValue.Enumerated::value, BACnetValue.Enumerated::new);
    /** Date, with its unspecified and pattern fields. */
    public static final Datatype<BACnetValue.Date> DATE = new Primitive<>("Date", Tag.DATE, BACnetValue.Date.class,
            v -> v, v -> v);
    /** Time, with its unspecified fields. */
    public static final Datatype<BACnetValue.Time> TIME = new Primitive<>("Time", Tag.TIME, BACnetValue.Time.class,
            v -> v, v -> v);
    /** BACnetObjectIdentifier. */
    public static final Datatype<ObjectIdentifier> OBJECT_IDENTIFIER = new Primitive<>("ObjectIdentifier",
            Tag.OBJECT_IDENTIFIER, BACnetValue.ObjectId.class, BACnetValue.ObjectId::value, BACnetValue.ObjectId::new);
    /** BACnetObjectType. */
    public static final Datatype<ObjectType> OBJECT_TYPE = enumeration("ObjectType", ObjectType::of,
            ObjectType::value);
    /** BACnetPropertyIdentifier. */
    public static final Datatype<PropertyIdentifier> PROPERTY_IDENTIFIER = enumeration("PropertyIdentifier",
            PropertyIdentifier::of, PropertyIdentifier::value);
    /** BACnetEventState. */
    public static final Datatype<EventState> EVENT_STATE = enumeration("EventState", EventState::of,
            EventState::value);
    /** BACnetEventType. */
    public static final Datatype<EventType> EVENT_TYPE = enumeration("EventType", EventType::of, EventType::value);
    /** BACnetNotifyType. */
    public static final Datatype<NotifyType> NOTIFY_TYPE = enumeration("NotifyType", NotifyType::of,
            NotifyType::value);
    /** BACnetSegmentation. */
    public static final Datatype<Segmentation> SEGMENTATION = enumeration("Segmentation", v -> {
        if (v < 0 || v > 3) {
            throw new IllegalArgumentException("segmentation out of range 0..3: " + v);
        }
        return Segmentation.fromValue(v);
    }, Segmentation::ordinal);

    /** Any one value, or the sequence of values that stands where one is expected. */
    public static final Datatype<BACnetValue> ANY = new Codec<>("Any",
            v -> !(v instanceof BACnetValue.Context || v instanceof BACnetValue.Constructed),
            fields -> fields.next("Any"), (v, out) -> out.addAll(Fields.elements(v))) {
        @Override
        BACnetValue readTagged(Fields fields, int tag) throws BACnetProtocolException {
            return Fields.value(fields.constructed(tag, "Any"));
        }
    };

    /** BACnetTimeStamp, a CHOICE of a time, a sequence number and a date and time. */
    public static final Datatype<TimeStamp> TIME_STAMP = Handwritten.TIME_STAMP;

    private Datatypes() {
    }

    private interface LongFunction<T> {
        T apply(long value);
    }

    private static <T> Datatype<T> enumeration(String name, LongFunction<T> from,
                                               java.util.function.ToLongFunction<T> to) {
        return new Primitive<>(name, Tag.ENUMERATED, BACnetValue.Enumerated.class, v -> from.apply(v.value()),
                v -> new BACnetValue.Enumerated(to.applyAsLong(v)));
    }

    /**
     * The datatype of a BACnetLIST or a BACnetARRAY. For a datatype that the application implements, each element is
     * one value.
     *
     * @param <T>     the Java type of an element
     * @param element the datatype of an element
     * @return the datatype of the list; it decodes to an unmodifiable list
     */
    public static <T> Datatype<List<T>> listOf(Datatype<T> element) {
        Objects.requireNonNull(element, "element");
        return new Codec<>("list of " + element.name(), v -> true, fields -> {
            List<T> result = new ArrayList<>();
            while (fields.hasNext()) {
                if (element instanceof Codec<T> codec) {
                    result.add(codec.read(fields));
                } else {
                    result.add(element.decode(fields.next(element.name())));
                }
            }
            return List.copyOf(result);
        }, (values, out) -> values.forEach(v -> out.addAll(Fields.elements(element.encode(v))))) {
            @Override
            public Datatype<?> element() {
                return element;
            }
        };
    }

    /** The codec of a datatype of this package. */
    static <T> Codec<T> codec(Datatype<T> datatype) {
        return (Codec<T>) datatype;
    }
}
