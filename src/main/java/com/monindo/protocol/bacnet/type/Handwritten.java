package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.codec.Tag;
import java.util.List;

/** The datatypes of the productions that the library already models. */
final class Handwritten {

    static final Codec<BACnetError> ERROR = new Codec<>("Error", v -> v instanceof BACnetValue.Enumerated, f -> {
        long errorClass = read(f, Datatypes.ENUMERATED);
        long errorCode = read(f, Datatypes.ENUMERATED);
        return new BACnetError(ErrorClass.of(errorClass), ErrorCode.of(errorCode));
    }, (v, out) -> {
        out.add(new BACnetValue.Enumerated(v.errorClass().value()));
        out.add(new BACnetValue.Enumerated(v.errorCode().value()));
    });

    static final Codec<TimeStamp> TIME_STAMP = new Codec<>("TimeStamp",
            v -> Fields.hasTag(v, 0) || Fields.hasTag(v, 1) || Fields.hasTag(v, 2), f -> {
        if (f.isTag(0)) {
            return new TimeStamp.OfTime(tagged(f, Datatypes.TIME, 0));
        }
        if (f.isTag(1)) {
            return new TimeStamp.OfSequenceNumber(Math.toIntExact(tagged(f, Datatypes.UNSIGNED, 1)));
        }
        List<BACnetValue> dateTime = f.constructed(2, "TimeStamp");
        Fields inner = new Fields(dateTime);
        BACnetValue.Date date = read(inner, Datatypes.DATE);
        BACnetValue.Time time = read(inner, Datatypes.TIME);
        inner.end("TimeStamp");
        return new TimeStamp.OfDateTime(date, time);
    }, (v, out) -> {
        switch (v) {
            case TimeStamp.OfTime t -> Datatypes.codec(Datatypes.TIME).writeTagged(t.time(), 0, out);
            case TimeStamp.OfSequenceNumber s -> Datatypes.codec(Datatypes.UNSIGNED)
                    .writeTagged((long) s.sequenceNumber(), 1, out);
            case TimeStamp.OfDateTime d -> out.add(new BACnetValue.Constructed(2, List.of(d.date(), d.time())));
        }
    });

    static final Codec<PropertyReference> PROPERTY_REFERENCE = new Codec<>("PropertyReference",
            v -> Fields.hasTag(v, 0), f -> {
        var property = tagged(f, Datatypes.PROPERTY_IDENTIFIER, 0);
        return f.isTag(1) ? PropertyReference.of(property, tagged(f, Datatypes.UNSIGNED, 1))
                : PropertyReference.of(property);
    }, (v, out) -> writeReference(v, out));

    static final Codec<PropertyValue> PROPERTY_VALUE = new Codec<>("PropertyValue", v -> Fields.hasTag(v, 0), f -> {
        PropertyReference reference = PROPERTY_REFERENCE.read(f);
        BACnetValue value = tagged(f, Datatypes.ANY, 2);
        Priority priority = f.isTag(3) ? Priority.of(Math.toIntExact(tagged(f, Datatypes.UNSIGNED, 3))) : null;
        return new PropertyValue(reference, value, priority);
    }, (v, out) -> {
        writeReference(v.reference(), out);
        Datatypes.codec(Datatypes.ANY).writeTagged(v.value(), 2, out);
        if (v.priority() != null) {
            out.add(new BACnetValue.Context(3, new byte[] {(byte) v.priority().level()}));
        }
    });

    static final Codec<ReadAccessSpecification> READ_ACCESS_SPECIFICATION = new Codec<>("ReadAccessSpecification",
            v -> Fields.hasTag(v, 0), f -> {
        ObjectIdentifier object = tagged(f, Datatypes.OBJECT_IDENTIFIER, 0);
        return new ReadAccessSpecification(object, PROPERTY_REFERENCE.readList(f, 1));
    }, (v, out) -> {
        Datatypes.codec(Datatypes.OBJECT_IDENTIFIER).writeTagged(v.object(), 0, out);
        PROPERTY_REFERENCE.writeList(v.properties(), 1, out);
    });

    static final Codec<WriteAccessSpecification> WRITE_ACCESS_SPECIFICATION = new Codec<>("WriteAccessSpecification",
            v -> Fields.hasTag(v, 0), f -> {
        ObjectIdentifier object = tagged(f, Datatypes.OBJECT_IDENTIFIER, 0);
        return new WriteAccessSpecification(object, PROPERTY_VALUE.readList(f, 1));
    }, (v, out) -> {
        Datatypes.codec(Datatypes.OBJECT_IDENTIFIER).writeTagged(v.object(), 0, out);
        PROPERTY_VALUE.writeList(v.values(), 1, out);
    });

    static final Codec<EventTransitions> EVENT_TRANSITION_BITS = new BitStringCodec<>("EventTransitionBits",
            f -> EventTransitions.of(read(f, Datatypes.BIT_STRING)), (v, out) -> out.add(v.toBitString()));

    private Handwritten() {
    }

    private static <T> T read(Fields f, Datatype<T> type) throws BACnetProtocolException {
        return Datatypes.codec(type).read(f);
    }

    private static <T> T tagged(Fields f, Datatype<T> type, int tag) throws BACnetProtocolException {
        return Datatypes.codec(type).readTagged(f, tag);
    }

    private static void writeReference(PropertyReference reference, List<BACnetValue> out) {
        Datatypes.codec(Datatypes.PROPERTY_IDENTIFIER).writeTagged(reference.property(), 0, out);
        reference.arrayIndex().ifPresent(i -> Datatypes.codec(Datatypes.UNSIGNED).writeTagged(i, 1, out));
    }
}
