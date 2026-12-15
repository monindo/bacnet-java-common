package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.type.ChannelValue;
import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * WriteGroup parameters in the standard layout and in the other {@link WriteGroupLayout layouts} peers use. The
 * other layouts are rewritten to the standard one before they are decoded, so bounds and types are the same.
 */
public final class WriteGroupCodec {

    private static final int CHANGE_LIST = 2;

    private WriteGroupCodec() {
    }

    /** A decoded request and the layout it arrived in. */
    public record Decoded(WriteGroupRequest request, WriteGroupLayout layout) {
    }

    public static byte[] encode(WriteGroupRequest request, WriteGroupLayout layout, int capacity) {
        BACnetValue standard = WriteGroupRequest.TYPE.encode(request);
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.encode(w, layout == WriteGroupLayout.STANDARD ? standard : rewrite(standard, layout));
        return w.toByteArray();
    }

    /**
     * Decodes the parameters.
     *
     * @param acceptNonStandard whether a request in another layout is accepted
     * @throws DecodeException when the request is malformed, or uses another layout that is not accepted; the message
     *                         then names the layout
     */
    public static Decoded decode(byte[] parameters, boolean acceptNonStandard, DecodeLimits limits)
            throws DecodeException {
        List<BACnetValue> values = ValueCodec.decodeAll(new ByteReader(parameters), limits);
        Optional<WriteGroupRequest> standard = typed(values);
        if (standard.isPresent() && known(standard.get())) {
            return new Decoded(standard.get(), WriteGroupLayout.STANDARD);
        }
        Optional<Decoded> other = otherLayout(values);
        if (other.isPresent()) {
            if (acceptNonStandard) {
                return other.get();
            }
            throw new DecodeException(RejectReason.INVALID_TAG, "non-standard layout: "
                    + other.get().layout().description()
                    + "; dropped (acceptNonStandardWriteGroup(true) accepts it)");
        }
        if (standard.isPresent()) {
            // a proprietary channel value in the standard layout
            return new Decoded(standard.get(), WriteGroupLayout.STANDARD);
        }
        throw new DecodeException(RejectReason.INVALID_TAG, "not a WriteGroup request");
    }

    private static Optional<WriteGroupRequest> typed(List<BACnetValue> values) {
        try {
            return Optional.of(WriteGroupRequest.TYPE.decode(new BACnetValue.ValueList(values)));
        } catch (BACnetProtocolException e) {
            return Optional.empty();
        }
    }

    private static boolean known(WriteGroupRequest request) {
        return request.changeList().stream().noneMatch(entry -> entry.value() instanceof ChannelValue.Unknown);
    }

    /** The request with its change list read in one of the other layouts, if that makes sense of it. */
    private static Optional<Decoded> otherLayout(List<BACnetValue> values) {
        List<BACnetValue> out = new ArrayList<>(values.size());
        WriteGroupLayout found = null;
        for (BACnetValue value : values) {
            if (!(value instanceof BACnetValue.Constructed list) || list.tagNumber() != CHANGE_LIST) {
                out.add(value);
                continue;
            }
            List<BACnetValue> in = list.values();
            List<BACnetValue> entries = new ArrayList<>(in.size());
            int i = 0;
            while (i < in.size()) {
                BACnetValue channel = in.get(i++);
                Optional<BACnetValue.Context> priority = Optional.empty();
                if (i < in.size() && in.get(i) instanceof BACnetValue.Context c && c.tagNumber() == 1) {
                    priority = Optional.of(c);
                    i++;
                }
                if (i >= in.size()) {
                    return Optional.empty();
                }
                BACnetValue next = in.get(i++);
                WriteGroupLayout layout = WriteGroupLayout.PRIORITY_FIRST_UNTAGGED_VALUE;
                if (next instanceof BACnetValue.Constructed c && c.tagNumber() == 2 && c.values().size() == 1) {
                    layout = WriteGroupLayout.PRIORITY_FIRST_TAGGED_VALUE;
                    next = c.values().get(0);
                }
                found = found == null ? layout : found;
                entries.add(channel);
                entries.add(new BACnetValue.Constructed(1, List.of(next)));
                priority.ifPresent(p -> entries.add(new BACnetValue.Context(2, p.content())));
            }
            out.add(new BACnetValue.Constructed(CHANGE_LIST, entries));
        }
        WriteGroupLayout layout = found;
        return layout == null ? Optional.empty()
                : typed(out).filter(WriteGroupCodec::known).map(request -> new Decoded(request, layout));
    }

    /** The standard tree with each entry of the change list laid out as {@code layout}. */
    private static BACnetValue rewrite(BACnetValue standard, WriteGroupLayout layout) {
        List<BACnetValue> out = new ArrayList<>();
        for (BACnetValue value : ((BACnetValue.ValueList) standard).values()) {
            if (!(value instanceof BACnetValue.Constructed list) || list.tagNumber() != CHANGE_LIST) {
                out.add(value);
                continue;
            }
            List<BACnetValue> in = list.values();
            List<BACnetValue> entries = new ArrayList<>(in.size());
            int i = 0;
            while (i < in.size()) {
                entries.add(in.get(i++));
                BACnetValue.Constructed wrapped = (BACnetValue.Constructed) in.get(i++);
                if (i < in.size() && in.get(i) instanceof BACnetValue.Context c && c.tagNumber() == 2) {
                    entries.add(new BACnetValue.Context(1, c.content()));
                    i++;
                }
                if (layout == WriteGroupLayout.PRIORITY_FIRST_TAGGED_VALUE) {
                    entries.add(new BACnetValue.Constructed(2, wrapped.values()));
                } else {
                    entries.addAll(wrapped.values());
                }
            }
            out.add(new BACnetValue.Constructed(CHANGE_LIST, entries));
        }
        return new BACnetValue.ValueList(out);
    }
}
