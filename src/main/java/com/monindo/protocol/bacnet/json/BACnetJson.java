package com.monindo.protocol.bacnet.json;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.support.LibraryDatatype;
import com.monindo.protocol.bacnet.type.Datatype;
import java.util.List;
import java.util.Objects;

/**
 * The JSON form of BACnet values, for storage and for exchange with other programs. It is the form of this library,
 * not the JSON format of BACnet web services.
 *
 * <p>The reader accepts only what the writer produces (member order and white space are free) and treats its input as
 * untrusted: it is bounded by {@link JsonLimits} and fails only with {@link JsonFormatException}.
 *
 * <p>The output holds every part of the value. For datatypes such as {@code SessionKey} and {@code SecurityKeySet}
 * that includes key material: protect the output as you protect the keys.
 */
public final class BACnetJson {

    private BACnetJson() {
    }

    /**
     * The generic, tagged form of {@code value}.
     *
     * @throws IllegalArgumentException when the value nests too deep to be read back with the default limits
     */
    public static String write(BACnetValue value) {
        return JsonPrinter.print(JsonForms.ANY.write(Objects.requireNonNull(value, "value")));
    }

    /** The value of a generic form. */
    public static BACnetValue readValue(String json, JsonLimits limits) throws JsonFormatException {
        return JsonForms.ANY.read(JsonParser.parse(json, limits), new JsonReading());
    }

    /**
     * The form of a typed value: records become objects with the names of their components. For a datatype that the
     * application implements, this is the generic form of {@code type.encode(value)}.
     */
    public static <T> String write(Datatype<T> type, T value) {
        Objects.requireNonNull(value, "value");
        return JsonPrinter.print(form(type).write(value));
    }

    /** The typed value of a form written for {@code type}. */
    public static <T> T read(Datatype<T> type, String json, JsonLimits limits) throws JsonFormatException {
        return form(type).read(JsonParser.parse(json, limits), new JsonReading());
    }

    @SuppressWarnings("unchecked")
    private static <T> JsonForm<T> form(Datatype<T> type) {
        Objects.requireNonNull(type, "type");
        if (type instanceof LibraryDatatype library) {
            if (library.element() != null) {
                return (JsonForm<T>) listForm(form(library.element()));
            }
            // The name of a datatype of the library is unique and fixes its Java type.
            JsonForm<?> form = JsonCodecs.FORMS.get(type.name());
            if (form != null) {
                return (JsonForm<T>) form;
            }
        }
        return generic(type);
    }

    private static <E> JsonForm<List<E>> listForm(JsonForm<E> element) {
        return new JsonForm<>("list", v -> JsonForms.array(v, element), (j, r) -> JsonReading.list(j, element, r));
    }

    private static <T> JsonForm<T> generic(Datatype<T> type) {
        return new JsonForm<>("the datatype", v -> JsonForms.ANY.write(type.encode(v)), (j, r) -> {
            try {
                return type.decode(JsonForms.ANY.read(j, r));
            } catch (BACnetProtocolException e) {
                throw new JsonFormatException("value refused by the datatype", j.offset());
            }
        });
    }
}
