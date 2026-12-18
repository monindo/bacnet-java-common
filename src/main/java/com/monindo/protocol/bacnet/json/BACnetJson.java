package com.monindo.protocol.bacnet.json;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.support.LibraryDatatype;
import com.monindo.protocol.bacnet.type.Datatype;
import java.util.List;
import java.util.Objects;

/**
 * Writes BACnet values as JSON, and reads them back: for storage, and for exchange with other programs. The form is
 * the form of this library, not the JSON format of BACnet web services.
 *
 * <p>There are two forms:
 * <ul>
 *   <li>The generic form of a {@link BACnetValue}: {@link #write(BACnetValue)} and
 *       {@link #readValue(String, JsonLimits)}. It keeps the tags, so it holds each value.</li>
 *   <li>The typed form of a value of a {@link Datatype}: {@link #write(Datatype, Object)} and
 *       {@link #read(Datatype, String, JsonLimits)}. A record becomes an object with the names of its
 *       components.</li>
 * </ul>
 *
 * {@snippet class=JavadocSnippetsTest region=json}
 *
 * <p>The reader accepts only what the writer makes; the order of the members and the white space are free. The
 * reader does not trust its input: {@link JsonLimits} bounds it, and it fails only with a
 * {@link JsonFormatException}.
 *
 * <p>The output holds each part of the value. For datatypes such as {@code SessionKey} and {@code SecurityKeySet},
 * that includes keys: protect the output as you protect the keys.
 */
public final class BACnetJson {

    private BACnetJson() {
    }

    /**
     * Writes the generic form of a value, with its tags.
     *
     * @param value the value
     * @return the JSON text
     * @throws IllegalArgumentException if the value is nested too deep to be read back with
     *                                  {@link JsonLimits#DEFAULT}
     */
    public static String write(BACnetValue value) {
        return JsonPrinter.print(JsonForms.ANY.write(Objects.requireNonNull(value, "value")));
    }

    /**
     * Reads the generic form of a value.
     *
     * @param json   the JSON text that {@link #write(BACnetValue)} made
     * @param limits the limits of the reader, such as {@link JsonLimits#DEFAULT}
     * @return the value
     * @throws JsonFormatException if the text is not valid JSON, is not a generic form, or exceeds a limit
     */
    public static BACnetValue readValue(String json, JsonLimits limits) throws JsonFormatException {
        return JsonForms.ANY.read(JsonParser.parse(json, limits), new JsonReading());
    }

    /**
     * Writes the typed form of a value: a record becomes an object with the names of its components. For a datatype
     * that the application implements, the method writes the generic form of {@code type.encode(value)}.
     *
     * @param <T>   the Java type of the value
     * @param type  the datatype, such as {@link com.monindo.protocol.bacnet.type.DateTime#TYPE}
     * @param value the value
     * @return the JSON text
     */
    public static <T> String write(Datatype<T> type, T value) {
        Objects.requireNonNull(value, "value");
        return JsonPrinter.print(form(type).write(value));
    }

    /**
     * Reads the typed form of a value.
     *
     * @param <T>    the Java type of the value
     * @param type   the datatype that the text was written for
     * @param json   the JSON text that {@link #write(Datatype, Object)} made
     * @param limits the limits of the reader, such as {@link JsonLimits#DEFAULT}
     * @return the value
     * @throws JsonFormatException if the text is not valid JSON, does not have the form of the datatype, or exceeds a
     *                             limit
     */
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
