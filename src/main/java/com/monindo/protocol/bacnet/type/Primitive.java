package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.Tag;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.List;
import java.util.function.Function;

/** A primitive datatype: application tagged on its own, or with a context tag as a field. */
final class Primitive<T> extends Codec<T> {

    /** Bound of one encoded primitive: far above any APDU. */
    private static final int MAX_OCTETS = 1 << 24;

    private final int applicationTag;
    private final Class<? extends BACnetValue> kind;
    private final Function<BACnetValue, T> from;
    private final Function<T, BACnetValue> to;

    <V extends BACnetValue> Primitive(String name, int applicationTag, Class<V> kind, Function<V, T> from,
                                      Function<T, BACnetValue> to) {
        super(name, kind::isInstance, null, null);
        this.applicationTag = applicationTag;
        this.kind = kind;
        this.from = v -> from.apply(kind.cast(v));
        this.to = to;
    }

    @Override
    T read(Fields fields) throws BACnetProtocolException {
        return convert(fields.next(name()));
    }

    @Override
    void write(T value, List<BACnetValue> out) {
        out.add(to.apply(value));
    }

    @Override
    T readTagged(Fields fields, int tag) throws BACnetProtocolException {
        if (!(fields.next(name()) instanceof BACnetValue.Context c && c.tagNumber() == tag)) {
            throw new BACnetProtocolException(name() + ": expected context tag " + tag);
        }
        return convert(application(c.content()));
    }

    @Override
    void writeTagged(T value, int tag, List<BACnetValue> out) {
        BACnetValue application = to.apply(value);
        if (application instanceof BACnetValue.Bool b) {
            out.add(new BACnetValue.Context(tag, new byte[] {(byte) (b.value() ? 1 : 0)}));
            return;
        }
        ByteWriter w = new ByteWriter(MAX_OCTETS);
        ValueCodec.encode(w, application);
        ByteReader r = new ByteReader(w.toByteArray());
        try {
            out.add(new BACnetValue.Context(tag, r.bytes(TagCodec.read(r).length())));
        } catch (DecodeException e) {
            throw new IllegalStateException("cannot read back an encoded " + name(), e);
        }
    }

    private T convert(BACnetValue value) throws BACnetProtocolException {
        if (!kind.isInstance(value)) {
            throw new BACnetProtocolException(name() + ": unexpected " + value.getClass().getSimpleName());
        }
        try {
            return from.apply(value);
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new BACnetProtocolException(name() + ": " + e.getMessage());
        }
    }

    /** The application value that the content octets of a context-tagged primitive stand for. */
    private BACnetValue application(byte[] content) throws BACnetProtocolException {
        if (applicationTag == Tag.BOOLEAN) {
            if (content.length != 1) {
                throw new BACnetProtocolException(name() + ": boolean of " + content.length + " octets");
            }
            return new BACnetValue.Bool(content[0] != 0);
        }
        ByteWriter w = new ByteWriter(MAX_OCTETS);
        TagCodec.write(w, applicationTag, false, content.length);
        w.bytes(content);
        try {
            return ValueCodec.decodeAll(new ByteReader(w.toByteArray()), DecodeLimits.DEFAULT).get(0);
        } catch (DecodeException e) {
            throw new BACnetProtocolException(name() + ": " + e.getMessage());
        }
    }
}
