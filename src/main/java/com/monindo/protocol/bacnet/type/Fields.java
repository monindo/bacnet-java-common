package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import java.util.List;

/** A cursor over the values of one constructed datatype. The values are already decoded, so it is bounded. */
final class Fields {

    private final List<BACnetValue> values;
    private int position;

    Fields(List<BACnetValue> values) {
        this.values = values;
    }

    /** The values that a generic value stands for. */
    static List<BACnetValue> elements(BACnetValue value) {
        return value instanceof BACnetValue.ValueList list ? list.values() : List.of(value);
    }

    /** The generic value of a list of values, as a decoder builds it: one value stands for itself. */
    static BACnetValue value(List<BACnetValue> values) {
        return values.size() == 1 ? values.get(0) : new BACnetValue.ValueList(values);
    }

    static boolean hasTag(BACnetValue value, int tag) {
        return value instanceof BACnetValue.Context c && c.tagNumber() == tag
                || value instanceof BACnetValue.Constructed s && s.tagNumber() == tag;
    }

    boolean hasNext() {
        return position < values.size();
    }

    boolean isTag(int tag) {
        return hasNext() && hasTag(values.get(position), tag);
    }

    BACnetValue peek() {
        return values.get(position);
    }

    BACnetValue next(String what) throws BACnetProtocolException {
        if (!hasNext()) {
            throw new BACnetProtocolException(what + ": value missing");
        }
        return values.get(position++);
    }

    List<BACnetValue> constructed(int tag, String what) throws BACnetProtocolException {
        if (next(what) instanceof BACnetValue.Constructed c && c.tagNumber() == tag) {
            return c.values();
        }
        throw new BACnetProtocolException(what + ": expected opening tag " + tag);
    }

    void end(String what) throws BACnetProtocolException {
        if (hasNext()) {
            throw new BACnetProtocolException(what + ": " + (values.size() - position) + " values too many");
        }
    }
}
