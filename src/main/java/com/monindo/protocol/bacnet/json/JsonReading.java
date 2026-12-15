package com.monindo.protocol.bacnet.json;

import com.monindo.protocol.bacnet.codec.DecodeLimits;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The state of one read: the generic values of the whole document are bounded like the values of one APDU
 * ({@link DecodeLimits#DEFAULT}).
 */
final class JsonReading {

    private static final DecodeLimits LIMITS = DecodeLimits.DEFAULT;

    private int values;
    private int depth;

    void countValue(Json at) throws JsonFormatException {
        if (++values > LIMITS.maxValues()) {
            throw new JsonFormatException("more than " + LIMITS.maxValues() + " BACnet values", at.offset());
        }
    }

    void enterConstructed(Json at) throws JsonFormatException {
        if (++depth > LIMITS.maxDepth()) {
            throw new JsonFormatException("constructed values nested deeper than " + LIMITS.maxDepth(), at.offset());
        }
    }

    void leaveConstructed() {
        depth--;
    }

    static <T extends Json> T expect(Json json, Class<T> kind, String what) throws JsonFormatException {
        if (!kind.isInstance(json)) {
            throw new JsonFormatException(what + " expected", json.offset());
        }
        return kind.cast(json);
    }

    static <T> List<T> list(Json json, JsonForm<T> element, JsonReading reading) throws JsonFormatException {
        List<T> result = new ArrayList<>();
        for (Json e : expect(json, Json.Arr.class, "array").elements()) {
            result.add(element.read(e, reading));
        }
        return List.copyOf(result);
    }

    /** The members of an object, each to be taken once; {@link #end()} refuses the ones that were not taken. */
    final class Members {

        private final Map<String, Json> rest;
        private final int offset;

        Members(Json json) throws JsonFormatException {
            Json.Obj object = expect(json, Json.Obj.class, "object");
            this.rest = new LinkedHashMap<>(object.members());
            this.offset = object.offset();
        }

        boolean has(String name) {
            return rest.containsKey(name);
        }

        Json take(String name) throws JsonFormatException {
            Json value = rest.remove(name);
            if (value == null) {
                throw new JsonFormatException("member '" + name + "' missing", offset);
            }
            return value;
        }

        <T> T required(String name, JsonForm<T> form) throws JsonFormatException {
            return form.read(take(name), JsonReading.this);
        }

        <T> Optional<T> optional(String name, JsonForm<T> form) throws JsonFormatException {
            return has(name) ? Optional.of(required(name, form)) : Optional.empty();
        }

        <T> List<T> list(String name, JsonForm<T> element) throws JsonFormatException {
            return JsonReading.list(take(name), element, JsonReading.this);
        }

        <T> Optional<List<T>> optionalList(String name, JsonForm<T> element) throws JsonFormatException {
            return has(name) ? Optional.of(list(name, element)) : Optional.empty();
        }

        <T> Set<T> set(String name, JsonForm<T> element) throws JsonFormatException {
            List<T> elements = list(name, element);
            Set<T> set = new HashSet<>(elements);
            if (set.size() != elements.size()) {
                throw new JsonFormatException("repeated element in a set", offset);
            }
            return set;
        }

        void end() throws JsonFormatException {
            if (!rest.isEmpty()) {
                throw new JsonFormatException("unknown member", rest.values().iterator().next().offset());
            }
        }
    }

    Members members(Json json) throws JsonFormatException {
        return new Members(json);
    }

    /** The only member of a choice. */
    static Map.Entry<String, Json> choice(Json json) throws JsonFormatException {
        Map<String, Json> members = expect(json, Json.Obj.class, "object").members();
        if (members.size() != 1) {
            throw new JsonFormatException("one member expected", json.offset());
        }
        return members.entrySet().iterator().next();
    }
}
