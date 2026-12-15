package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.support.LibraryDatatype;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * A datatype of this package: it reads from a cursor, so that it can also be a field or a list element of another
 * one. An untagged constructed value is the sequence of its fields; with a context tag it is enclosed in that tag.
 */
class Codec<T> implements Datatype<T>, LibraryDatatype {

    interface Reader<T> {
        T read(Fields fields) throws BACnetProtocolException;
    }

    private final String name;
    private final Predicate<BACnetValue> starts;
    private final Reader<T> reader;
    private final BiConsumer<T, List<BACnetValue>> writer;

    Codec(String name, Predicate<BACnetValue> starts, Reader<T> reader, BiConsumer<T, List<BACnetValue>> writer) {
        this.name = name;
        this.starts = starts;
        this.reader = reader;
        this.writer = writer;
    }

    @Override
    public final String name() {
        return name;
    }

    @Override
    public final T decode(BACnetValue value) throws BACnetProtocolException {
        Fields fields = new Fields(Fields.elements(value));
        T result = read(fields);
        fields.end(name);
        return result;
    }

    @Override
    public final BACnetValue encode(T value) {
        List<BACnetValue> out = new ArrayList<>();
        write(value, out);
        return Fields.value(out);
    }

    /** Whether an untagged value of this type can begin with {@code value}. */
    final boolean starts(BACnetValue value) {
        return starts.test(value);
    }

    T read(Fields fields) throws BACnetProtocolException {
        try {
            return reader.read(fields);
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new BACnetProtocolException(name + ": " + e.getMessage());
        }
    }

    void write(T value, List<BACnetValue> out) {
        writer.accept(value, out);
    }

    T readTagged(Fields fields, int tag) throws BACnetProtocolException {
        Fields inner = new Fields(fields.constructed(tag, name));
        T result = read(inner);
        inner.end(name);
        return result;
    }

    void writeTagged(T value, int tag, List<BACnetValue> out) {
        List<BACnetValue> inner = new ArrayList<>();
        write(value, inner);
        out.add(new BACnetValue.Constructed(tag, inner));
    }

    /** A SEQUENCE OF this type between an opening and a closing tag. */
    final List<T> readList(Fields fields, int tag) throws BACnetProtocolException {
        Fields inner = new Fields(fields.constructed(tag, name));
        List<T> result = new ArrayList<>();
        while (inner.hasNext()) {
            result.add(read(inner));
        }
        return result;
    }

    final void writeList(List<T> values, int tag, List<BACnetValue> out) {
        List<BACnetValue> inner = new ArrayList<>();
        values.forEach(v -> write(v, inner));
        out.add(new BACnetValue.Constructed(tag, inner));
    }
}
