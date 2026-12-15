package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.type.Datatype;
import java.util.List;

/**
 * Service parameters whose production is a constructed datatype: the parameters of the service are the elements of
 * the sequence, without enclosing tags. Decoding is bounded by the {@link DecodeLimits}.
 */
public final class ServiceCodec {

    private ServiceCodec() {
    }

    /** The parameters of a request or an answer. {@code capacity} bounds them: beyond it, an EncodeException. */
    public static <T> byte[] encode(Datatype<T> type, T parameters, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.encode(w, type.encode(parameters));
        return w.toByteArray();
    }

    public static <T> T decode(Datatype<T> type, byte[] parameters, DecodeLimits limits) throws DecodeException {
        List<BACnetValue> values = ValueCodec.decodeAll(new ByteReader(parameters), limits);
        try {
            return type.decode(values.size() == 1 ? values.get(0) : new BACnetValue.ValueList(values));
        } catch (BACnetProtocolException e) {
            throw new DecodeException(RejectReason.INVALID_TAG, e.getMessage());
        }
    }
}
