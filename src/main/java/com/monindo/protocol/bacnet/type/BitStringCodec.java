package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * A BIT STRING with named bits. It is a primitive: under a context tag, the tag replaces the application tag, with no
 * opening and closing tags around it.
 */
final class BitStringCodec<T> extends Codec<T> {

    BitStringCodec(String name, Reader<T> reader, BiConsumer<T, List<BACnetValue>> writer) {
        super(name, v -> v instanceof BACnetValue.BitString, reader, writer);
    }

    @Override
    T readTagged(Fields fields, int tag) throws BACnetProtocolException {
        BACnetValue.BitString bits = Datatypes.codec(Datatypes.BIT_STRING).readTagged(fields, tag);
        return read(new Fields(List.of(bits)));
    }

    @Override
    void writeTagged(T value, int tag, List<BACnetValue> out) {
        List<BACnetValue> bits = new ArrayList<>(1);
        write(value, bits);
        Datatypes.codec(Datatypes.BIT_STRING).writeTagged((BACnetValue.BitString) bits.get(0), tag, out);
    }
}
