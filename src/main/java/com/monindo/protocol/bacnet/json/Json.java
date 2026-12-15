package com.monindo.protocol.bacnet.json;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A parsed or built JSON value. {@code offset} is the place in the document that was read; 0 when built. */
sealed interface Json {

    int offset();

    /** Members keep the order of the document. */
    record Obj(Map<String, Json> members, int offset) implements Json {
        public Obj {
            members = Collections.unmodifiableMap(new LinkedHashMap<>(members));
        }
    }

    record Arr(List<Json> elements, int offset) implements Json {
        public Arr {
            elements = List.copyOf(elements);
        }
    }

    record Str(String value, int offset) implements Json {
    }

    /** The number as written, so that no precision is lost before the target type is known. */
    record Num(String literal, int offset) implements Json {
    }

    record Bool(boolean value, int offset) implements Json {
    }

    record Nul(int offset) implements Json {
    }
}
