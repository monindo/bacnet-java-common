package com.monindo.protocol.bacnet.json;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.OpenEnumeration;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.regex.Pattern;

/** The JSON forms of the primitive datatypes, of the generic value and of the hand-written types. */
final class JsonForms {

    /** Integers of a larger magnitude are written as strings: many JSON readers lose their precision. */
    private static final long EXACT = (1L << 53) - 1;

    private static final Pattern INTEGER_LITERAL = Pattern.compile("-?(0|[1-9][0-9]{0,19})");

    static final JsonForm<Boolean> BOOLEAN = new JsonForm<>("Boolean", v -> new Json.Bool(v, 0),
            (j, r) -> JsonReading.expect(j, Json.Bool.class, "boolean").value());

    static final JsonForm<Long> UNSIGNED = unsigned("Unsigned");

    static final JsonForm<Long> ENUMERATED = unsigned("Enumerated");

    static final JsonForm<Long> INTEGER = new JsonForm<>("Integer", v -> signed(v),
            (j, r) -> Long.parseLong(integer(j)));

    static final JsonForm<Integer> SMALL = new JsonForm<>("Integer", v -> signed(v),
            (j, r) -> Integer.parseInt(integer(j)));

    static final JsonForm<Float> REAL = new JsonForm<>("Real",
            v -> Float.isFinite(v) ? new Json.Num(Float.toString(v), 0) : text(Float.toString(v)),
            (j, r) -> {
                if (j instanceof Json.Num n) {
                    float value = Float.parseFloat(n.literal());
                    require(Float.isFinite(value), n, "number out of range");
                    return value;
                }
                return Float.parseFloat(special(j));
            });

    static final JsonForm<Double> DOUBLE = new JsonForm<>("Double",
            v -> Double.isFinite(v) ? new Json.Num(Double.toString(v), 0) : text(Double.toString(v)),
            (j, r) -> {
                if (j instanceof Json.Num n) {
                    double value = Double.parseDouble(n.literal());
                    require(Double.isFinite(value), n, "number out of range");
                    return value;
                }
                return Double.parseDouble(special(j));
            });

    static final JsonForm<BACnetValue.Null> NULL = new JsonForm<>("Null", v -> new Json.Nul(0), (j, r) -> {
        JsonReading.expect(j, Json.Nul.class, "null");
        return BACnetValue.Null.INSTANCE;
    });

    static final JsonForm<BACnetValue.OctetString> OCTET_STRING = new JsonForm<>("OctetString",
            v -> hex(v.octets()), (j, r) -> new BACnetValue.OctetString(octets(j)));

    /** A string when it is UTF-8 and encodes back to the same octets; otherwise an object. */
    static final JsonForm<BACnetValue.CharacterString> CHARACTER_STRING = new JsonForm<>("CharacterString", v -> {
        if (v.charset() == BACnetValue.CharacterString.UTF_8 && exactText(v)) {
            return text(v.text());
        }
        Map<String, Json> members = new LinkedHashMap<>();
        characterString(v, members);
        return object(members);
    }, (j, r) -> {
        if (j instanceof Json.Str s) {
            return characterString(BACnetValue.CharacterString.UTF_8, s);
        }
        JsonReading.Members m = r.members(j);
        BACnetValue.CharacterString value = characterString(m);
        m.end();
        return value;
    });

    static final JsonForm<BACnetValue.BitString> BIT_STRING = new JsonForm<>("BitString", v -> {
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            sb.append(v.get(i) ? '1' : '0');
        }
        return text(sb.toString());
    }, (j, r) -> {
        String s = string(j);
        boolean[] bits = new boolean[s.length()];
        for (int i = 0; i < bits.length; i++) {
            require(s.charAt(i) == '0' || s.charAt(i) == '1', j, "string of 0 and 1 expected");
            bits[i] = s.charAt(i) == '1';
        }
        return new BACnetValue.BitString(bits);
    });

    static final JsonForm<BACnetValue.Date> DATE = new JsonForm<>("Date", v -> object(members(
            "year", field(v.year()), "month", field(v.month()), "day", field(v.day()),
            "dayOfWeek", field(v.dayOfWeek()))), (j, r) -> {
        JsonReading.Members m = r.members(j);
        BACnetValue.Date date = new BACnetValue.Date(field(m.take("year")), field(m.take("month")),
                field(m.take("day")), field(m.take("dayOfWeek")));
        m.end();
        return date;
    });

    static final JsonForm<BACnetValue.Time> TIME = new JsonForm<>("Time", v -> object(members(
            "hour", field(v.hour()), "minute", field(v.minute()), "second", field(v.second()),
            "hundredths", field(v.hundredths()))), (j, r) -> {
        JsonReading.Members m = r.members(j);
        BACnetValue.Time time = new BACnetValue.Time(field(m.take("hour")), field(m.take("minute")),
                field(m.take("second")), field(m.take("hundredths")));
        m.end();
        return time;
    });

    static final JsonForm<ObjectType> OBJECT_TYPE = open("ObjectType", ObjectType::byName, ObjectType::of);

    static final JsonForm<PropertyIdentifier> PROPERTY_IDENTIFIER = open("PropertyIdentifier",
            PropertyIdentifier::byName, PropertyIdentifier::of);

    static final JsonForm<EventState> EVENT_STATE = open("EventState", EventState::byName, EventState::of);

    static final JsonForm<EventType> EVENT_TYPE = open("EventType", EventType::byName, EventType::of);

    private static final JsonForm<ErrorClass> ERROR_CLASS = open("ErrorClass", ErrorClass::byName, ErrorClass::of);

    private static final JsonForm<ErrorCode> ERROR_CODE = open("ErrorCode", ErrorCode::byName, ErrorCode::of);

    static final JsonForm<NotifyType> NOTIFY_TYPE = constants("NotifyType", NotifyType.values());

    static final JsonForm<Segmentation> SEGMENTATION = constants("Segmentation", Segmentation.values());

    static final JsonForm<ObjectIdentifier> OBJECT_IDENTIFIER = new JsonForm<>("ObjectIdentifier",
            v -> object(members("type", OBJECT_TYPE.write(v.type()), "instance", signed(v.instance()))), (j, r) -> {
        JsonReading.Members m = r.members(j);
        ObjectIdentifier id = ObjectIdentifier.of(m.required("type", OBJECT_TYPE), m.required("instance", SMALL));
        m.end();
        return id;
    });

    /** The generic, tagged form: it keeps every value as it is. */
    static final JsonForm<BACnetValue> ANY = new JsonForm<>("Any", v -> value(v, 0), JsonForms::value);

    static final JsonForm<BACnetError> ERROR = new JsonForm<>("Error",
            v -> object(members("errorClass", ERROR_CLASS.write(v.errorClass()),
                    "errorCode", ERROR_CODE.write(v.errorCode()))), (j, r) -> {
        JsonReading.Members m = r.members(j);
        BACnetError error = new BACnetError(m.required("errorClass", ERROR_CLASS),
                m.required("errorCode", ERROR_CODE));
        m.end();
        return error;
    });

    static final JsonForm<TimeStamp> TIME_STAMP = new JsonForm<>("TimeStamp", v -> switch (v) {
        case TimeStamp.OfTime t -> object(members("ofTime", TIME.write(t.time())));
        case TimeStamp.OfSequenceNumber s -> object(members("ofSequenceNumber", signed(s.sequenceNumber())));
        case TimeStamp.OfDateTime d -> object(members("ofDateTime",
                object(members("date", DATE.write(d.date()), "time", TIME.write(d.time())))));
    }, (j, r) -> {
        Map.Entry<String, Json> member = JsonReading.choice(j);
        Json json = member.getValue();
        switch (member.getKey()) {
            case "ofTime":
                return new TimeStamp.OfTime(TIME.read(json, r));
            case "ofSequenceNumber":
                return new TimeStamp.OfSequenceNumber(SMALL.read(json, r));
            case "ofDateTime":
                JsonReading.Members m = r.members(json);
                TimeStamp stamp = new TimeStamp.OfDateTime(m.required("date", DATE), m.required("time", TIME));
                m.end();
                return stamp;
            default:
                throw new JsonFormatException("unknown alternative of TimeStamp", json.offset());
        }
    });

    static final JsonForm<PropertyReference> PROPERTY_REFERENCE = new JsonForm<>("PropertyReference", v -> {
        Map<String, Json> members = members("property", PROPERTY_IDENTIFIER.write(v.property()));
        v.arrayIndex().ifPresent(i -> members.put("arrayIndex", UNSIGNED.write(i)));
        return object(members);
    }, (j, r) -> {
        JsonReading.Members m = r.members(j);
        PropertyIdentifier property = m.required("property", PROPERTY_IDENTIFIER);
        Optional<Long> index = m.optional("arrayIndex", UNSIGNED);
        m.end();
        return index.isPresent() ? PropertyReference.of(property, index.get()) : PropertyReference.of(property);
    });

    static final JsonForm<PropertyValue> PROPERTY_VALUE = new JsonForm<>("PropertyValue", v -> {
        Map<String, Json> members = members("reference", PROPERTY_REFERENCE.write(v.reference()),
                "value", ANY.write(v.value()));
        v.optionalPriority().ifPresent(p -> members.put("priority", signed(p.level())));
        return object(members);
    }, (j, r) -> {
        JsonReading.Members m = r.members(j);
        PropertyReference reference = m.required("reference", PROPERTY_REFERENCE);
        BACnetValue value = m.required("value", ANY);
        Priority priority = m.has("priority") ? Priority.of(m.required("priority", SMALL)) : null;
        m.end();
        return new PropertyValue(reference, value, priority);
    });

    static final JsonForm<ReadAccessSpecification> READ_ACCESS_SPECIFICATION = new JsonForm<>(
            "ReadAccessSpecification", v -> object(members("object", OBJECT_IDENTIFIER.write(v.object()),
                    "properties", array(v.properties(), PROPERTY_REFERENCE))), (j, r) -> {
        JsonReading.Members m = r.members(j);
        ReadAccessSpecification specification = new ReadAccessSpecification(
                m.required("object", OBJECT_IDENTIFIER), m.list("properties", PROPERTY_REFERENCE));
        m.end();
        return specification;
    });

    static final JsonForm<WriteAccessSpecification> WRITE_ACCESS_SPECIFICATION = new JsonForm<>(
            "WriteAccessSpecification", v -> object(members("object", OBJECT_IDENTIFIER.write(v.object()),
                    "values", array(v.values(), PROPERTY_VALUE))), (j, r) -> {
        JsonReading.Members m = r.members(j);
        WriteAccessSpecification specification = new WriteAccessSpecification(
                m.required("object", OBJECT_IDENTIFIER), m.list("values", PROPERTY_VALUE));
        m.end();
        return specification;
    });

    static final JsonForm<EventTransitions> EVENT_TRANSITION_BITS = new JsonForm<>("EventTransitionBits",
            v -> object(members("toOffnormal", BOOLEAN.write(v.toOffnormal()), "toFault",
                    BOOLEAN.write(v.toFault()), "toNormal", BOOLEAN.write(v.toNormal()))), (j, r) -> {
        JsonReading.Members m = r.members(j);
        EventTransitions transitions = new EventTransitions(m.required("toOffnormal", BOOLEAN),
                m.required("toFault", BOOLEAN), m.required("toNormal", BOOLEAN));
        m.end();
        return transitions;
    });

    private JsonForms() {
    }

    /** Adds the forms of this class under the names of their datatypes. */
    static void register(Map<String, JsonForm<?>> forms) {
        forms.put("Null", NULL);
        forms.put("Boolean", BOOLEAN);
        forms.put("Unsigned", UNSIGNED);
        forms.put("Integer", INTEGER);
        forms.put("Real", REAL);
        forms.put("Double", DOUBLE);
        forms.put("OctetString", OCTET_STRING);
        forms.put("CharacterString", CHARACTER_STRING);
        forms.put("BitString", BIT_STRING);
        forms.put("Enumerated", ENUMERATED);
        forms.put("Date", DATE);
        forms.put("Time", TIME);
        forms.put("ObjectIdentifier", OBJECT_IDENTIFIER);
        forms.put("ObjectType", OBJECT_TYPE);
        forms.put("PropertyIdentifier", PROPERTY_IDENTIFIER);
        forms.put("EventState", EVENT_STATE);
        forms.put("EventType", EVENT_TYPE);
        forms.put("NotifyType", NOTIFY_TYPE);
        forms.put("Segmentation", SEGMENTATION);
        forms.put("Any", ANY);
        forms.put("Error", ERROR);
        forms.put("TimeStamp", TIME_STAMP);
        forms.put("PropertyReference", PROPERTY_REFERENCE);
        forms.put("PropertyValue", PROPERTY_VALUE);
        forms.put("ReadAccessSpecification", READ_ACCESS_SPECIFICATION);
        forms.put("WriteAccessSpecification", WRITE_ACCESS_SPECIFICATION);
        forms.put("EventTransitionBits", EVENT_TRANSITION_BITS);
    }

    // ---- building -----------------------------------------------------------------------------------------------

    static Json object(Map<String, Json> members) {
        return new Json.Obj(members, 0);
    }

    static Map<String, Json> members(String name, Json value) {
        Map<String, Json> members = new LinkedHashMap<>();
        members.put(name, value);
        return members;
    }

    private static Map<String, Json> members(String n1, Json v1, String n2, Json v2) {
        Map<String, Json> members = members(n1, v1);
        members.put(n2, v2);
        return members;
    }

    private static Map<String, Json> members(String n1, Json v1, String n2, Json v2, String n3, Json v3) {
        Map<String, Json> members = members(n1, v1, n2, v2);
        members.put(n3, v3);
        return members;
    }

    private static Map<String, Json> members(String n1, Json v1, String n2, Json v2, String n3, Json v3, String n4,
                                             Json v4) {
        Map<String, Json> members = members(n1, v1, n2, v2, n3, v3);
        members.put(n4, v4);
        return members;
    }

    static <T> Json array(List<T> values, JsonForm<T> element) {
        List<Json> elements = new ArrayList<>(values.size());
        values.forEach(v -> elements.add(element.write(v)));
        return new Json.Arr(elements, 0);
    }

    private static Json text(String value) {
        return new Json.Str(value, 0);
    }

    private static Json signed(long value) {
        return value >= -EXACT && value <= EXACT ? new Json.Num(Long.toString(value), 0) : text(Long.toString(value));
    }

    private static Json unsignedNumber(long value) {
        String digits = Long.toUnsignedString(value);
        return value >= 0 && value <= EXACT ? new Json.Num(digits, 0) : text(digits);
    }

    private static Json hex(byte[] octets) {
        return text(HexFormat.of().formatHex(octets));
    }

    private static Json field(int value) {
        return value == BACnetValue.Date.UNSPECIFIED ? new Json.Nul(0) : signed(value);
    }

    // ---- reading ------------------------------------------------------------------------------------------------

    private static void require(boolean condition, Json at, String reason) throws JsonFormatException {
        if (!condition) {
            throw new JsonFormatException(reason, at.offset());
        }
    }

    private static String string(Json j) throws JsonFormatException {
        return JsonReading.expect(j, Json.Str.class, "string").value();
    }

    /** The digits of an integer, written as a number or as a string. */
    private static String integer(Json j) throws JsonFormatException {
        String digits = j instanceof Json.Num n ? n.literal() : string(j);
        require(INTEGER_LITERAL.matcher(digits).matches(), j, "integer expected");
        return digits;
    }

    private static int field(Json j) throws JsonFormatException {
        if (j instanceof Json.Nul) {
            return BACnetValue.Date.UNSPECIFIED;
        }
        int value = Integer.parseInt(integer(j));
        require(value >= 0, j, "negative field");
        return value;
    }

    private static String special(Json j) throws JsonFormatException {
        String s = string(j);
        require("NaN".equals(s) || "Infinity".equals(s) || "-Infinity".equals(s), j, "number expected");
        return s;
    }

    private static byte[] octets(Json j) throws JsonFormatException {
        return HexFormat.of().parseHex(string(j));
    }

    private static boolean exactText(BACnetValue.CharacterString v) {
        return v.text() != null && JsonParser.wellFormed(v.text())
                && BACnetValue.CharacterString.of(v.charset(), v.text()).equals(v);
    }

    /** The members of a character string: its text, or its octets when the text does not give them back. */
    private static void characterString(BACnetValue.CharacterString v, Map<String, Json> members) {
        if (exactText(v)) {
            members.put("value", text(v.text()));
            if (v.charset() != BACnetValue.CharacterString.UTF_8) {
                members.put("charset", signed(v.charset()));
            }
        } else {
            members.put("charset", signed(v.charset()));
            members.put("octets", hex(v.encoded()));
        }
    }

    private static BACnetValue.CharacterString characterString(JsonReading.Members m) throws JsonFormatException {
        if (m.has("octets")) {
            return BACnetValue.CharacterString.fromEncoded(m.required("charset", SMALL),
                    octets(m.take("octets")));
        }
        int charset = m.has("charset") ? m.required("charset", SMALL) : BACnetValue.CharacterString.UTF_8;
        return characterString(charset, m.take("value"));
    }

    private static BACnetValue.CharacterString characterString(int charset, Json j) throws JsonFormatException {
        String s = string(j);
        BACnetValue.CharacterString value = BACnetValue.CharacterString.of(charset, s);
        require(s.equals(BACnetValue.CharacterString.fromEncoded(charset, value.encoded()).text()), j,
                "text that the character set cannot hold");
        return value;
    }

    private static <E extends OpenEnumeration> JsonForm<E> open(String name, Function<String, Optional<E>> byName,
                                                                LongFunction<E> of) {
        return new JsonForm<>(name, v -> byName.apply(v.name()).filter(v::equals).isPresent()
                ? text(v.name()) : unsignedNumber(v.value()), (j, r) -> {
            if (j instanceof Json.Str s) {
                Optional<E> known = byName.apply(s.value());
                require(known.isPresent(), j, "unknown " + name + " name");
                return known.get();
            }
            require(j instanceof Json.Num, j, name + " name or number expected");
            return of.apply(Long.parseLong(integer(j)));
        });
    }

    /** A closed enumeration, by the names of its constants in lower case with hyphens. */
    private static <E extends Enum<E>> JsonForm<E> constants(String name, E[] values) {
        Map<String, E> byName = new LinkedHashMap<>();
        for (E value : values) {
            byName.put(hyphenated(value), value);
        }
        return new JsonForm<>(name, v -> text(hyphenated(v)), (j, r) -> {
            E value = byName.get(string(j));
            require(value != null, j, "unknown " + name + " name");
            return value;
        });
    }

    private static String hyphenated(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static JsonForm<Long> unsigned(String name) {
        return new JsonForm<>(name, v -> unsignedNumber(v), (j, r) -> Long.parseUnsignedLong(integer(j)));
    }

    // ---- the generic value --------------------------------------------------------------------------------------

    /** {@code depth} counts the JSON levels above this value, so that the recursion is bounded. */
    private static Json value(BACnetValue value, int depth) {
        if (depth >= JsonLimits.DEFAULT.maxDepth()) {
            throw JsonPrinter.tooDeep();
        }
        Map<String, Json> m = new LinkedHashMap<>();
        switch (value) {
            case BACnetValue.Null v -> m.put("type", text("null"));
            case BACnetValue.Bool v -> tagged(m, "boolean", BOOLEAN.write(v.value()));
            case BACnetValue.Unsigned v -> tagged(m, "unsigned", unsignedNumber(v.value()));
            case BACnetValue.Signed v -> tagged(m, "signed", signed(v.value()));
            case BACnetValue.Real v -> tagged(m, "real", REAL.write(v.value()));
            case BACnetValue.DoubleValue v -> tagged(m, "double", DOUBLE.write(v.value()));
            case BACnetValue.OctetString v -> tagged(m, "octet-string", hex(v.octets()));
            case BACnetValue.CharacterString v -> {
                m.put("type", text("character-string"));
                characterString(v, m);
            }
            case BACnetValue.BitString v -> tagged(m, "bit-string", BIT_STRING.write(v));
            case BACnetValue.Enumerated v -> tagged(m, "enumerated", unsignedNumber(v.value()));
            case BACnetValue.Date v -> tagged(m, "date", DATE.write(v));
            case BACnetValue.Time v -> tagged(m, "time", TIME.write(v));
            case BACnetValue.ObjectId v -> tagged(m, "object-identifier", OBJECT_IDENTIFIER.write(v.value()));
            case BACnetValue.Context v -> {
                m.put("type", text("context"));
                m.put("tag", signed(v.tagNumber()));
                m.put("value", hex(v.content()));
            }
            case BACnetValue.Constructed v -> {
                m.put("type", text("constructed"));
                m.put("tag", signed(v.tagNumber()));
                m.put("value", values(v.values(), depth));
            }
            case BACnetValue.ValueList v -> tagged(m, "list", values(v.values(), depth));
        }
        return object(m);
    }

    private static void tagged(Map<String, Json> members, String type, Json value) {
        members.put("type", text(type));
        members.put("value", value);
    }

    private static Json values(List<BACnetValue> values, int depth) {
        List<Json> elements = new ArrayList<>(values.size());
        values.forEach(v -> elements.add(value(v, depth + 2)));
        return new Json.Arr(elements, 0);
    }

    private static BACnetValue value(Json j, JsonReading r) throws JsonFormatException {
        JsonReading.Members m = r.members(j);
        String type = string(m.take("type"));
        if (!"list".equals(type)) {
            r.countValue(j);
        }
        BACnetValue value = switch (type) {
            case "null" -> BACnetValue.Null.INSTANCE;
            case "boolean" -> new BACnetValue.Bool(m.required("value", BOOLEAN));
            case "unsigned" -> new BACnetValue.Unsigned(m.required("value", UNSIGNED));
            case "signed" -> new BACnetValue.Signed(m.required("value", INTEGER));
            case "real" -> new BACnetValue.Real(m.required("value", REAL));
            case "double" -> new BACnetValue.DoubleValue(m.required("value", DOUBLE));
            case "octet-string" -> m.required("value", OCTET_STRING);
            case "character-string" -> characterString(m);
            case "bit-string" -> m.required("value", BIT_STRING);
            case "enumerated" -> new BACnetValue.Enumerated(m.required("value", ENUMERATED));
            case "date" -> m.required("value", DATE);
            case "time" -> m.required("value", TIME);
            case "object-identifier" -> new BACnetValue.ObjectId(m.required("value", OBJECT_IDENTIFIER));
            case "context" -> new BACnetValue.Context(m.required("tag", SMALL), octets(m.take("value")));
            case "constructed" -> {
                int tag = m.required("tag", SMALL);
                r.enterConstructed(j);
                List<BACnetValue> values = JsonReading.list(m.take("value"), ANY, r);
                r.leaveConstructed();
                yield new BACnetValue.Constructed(tag, values);
            }
            case "list" -> new BACnetValue.ValueList(JsonReading.list(m.take("value"), ANY, r));
            default -> throw new JsonFormatException("unknown value type", j.offset());
        };
        m.end();
        return value;
    }
}
