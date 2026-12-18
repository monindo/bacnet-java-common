package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The event algorithm of an object that detects events: the enumeration {@code BACnetEventType}. An event
 * enrollment and an event notification hold one.
 *
 * <p>The enumeration is open. {@link #of(long)} accepts each value from 0 to 65535, also a value without a constant
 * here: a proprietary value, or a value of a later revision of the standard. The library keeps such a value as it
 * is. The proprietary range is 64 to 65535.
 *
 * <p>Two instances are equal when their numbers are equal: compare them with {@code equals}, not with {@code ==}.
 */
public final class EventType extends OpenEnumeration {

    /** The largest value that this type accepts. */
    public static final long MAX_VALUE = 65535L;
    /** The first value of the proprietary range. */
    public static final long PROPRIETARY_MIN = 64L;

    /** The event type {@code change-of-bitstring} (0). */
    public static final EventType CHANGE_OF_BITSTRING = new EventType(0L, "change-of-bitstring");

    /** The event type {@code change-of-state} (1). */
    public static final EventType CHANGE_OF_STATE = new EventType(1L, "change-of-state");

    /** The event type {@code change-of-value} (2). */
    public static final EventType CHANGE_OF_VALUE = new EventType(2L, "change-of-value");

    /** The event type {@code command-failure} (3). */
    public static final EventType COMMAND_FAILURE = new EventType(3L, "command-failure");

    /** The event type {@code floating-limit} (4). */
    public static final EventType FLOATING_LIMIT = new EventType(4L, "floating-limit");

    /** The event type {@code out-of-range} (5). */
    public static final EventType OUT_OF_RANGE = new EventType(5L, "out-of-range");

    /** The event type {@code complex-event-type} (6). */
    public static final EventType COMPLEX_EVENT_TYPE = new EventType(6L, "complex-event-type");

    /** The event type {@code change-of-life-safety} (8). */
    public static final EventType CHANGE_OF_LIFE_SAFETY = new EventType(8L, "change-of-life-safety");

    /** The event type {@code extended} (9). */
    public static final EventType EXTENDED = new EventType(9L, "extended");

    /** The event type {@code buffer-ready} (10). */
    public static final EventType BUFFER_READY = new EventType(10L, "buffer-ready");

    /** The event type {@code unsigned-range} (11). */
    public static final EventType UNSIGNED_RANGE = new EventType(11L, "unsigned-range");

    /** The event type {@code access-event} (13). */
    public static final EventType ACCESS_EVENT = new EventType(13L, "access-event");

    /** The event type {@code double-out-of-range} (14). */
    public static final EventType DOUBLE_OUT_OF_RANGE = new EventType(14L, "double-out-of-range");

    /** The event type {@code signed-out-of-range} (15). */
    public static final EventType SIGNED_OUT_OF_RANGE = new EventType(15L, "signed-out-of-range");

    /** The event type {@code unsigned-out-of-range} (16). */
    public static final EventType UNSIGNED_OUT_OF_RANGE = new EventType(16L, "unsigned-out-of-range");

    /** The event type {@code change-of-characterstring} (17). */
    public static final EventType CHANGE_OF_CHARACTERSTRING = new EventType(17L, "change-of-characterstring");

    /** The event type {@code change-of-status-flags} (18). */
    public static final EventType CHANGE_OF_STATUS_FLAGS = new EventType(18L, "change-of-status-flags");

    /** The event type {@code change-of-reliability} (19). */
    public static final EventType CHANGE_OF_RELIABILITY = new EventType(19L, "change-of-reliability");

    /** The event type {@code none} (20). */
    public static final EventType NONE = new EventType(20L, "none");

    /** The event type {@code change-of-discrete-value} (21). */
    public static final EventType CHANGE_OF_DISCRETE_VALUE = new EventType(21L, "change-of-discrete-value");

    /** The event type {@code change-of-timer} (22). */
    public static final EventType CHANGE_OF_TIMER = new EventType(22L, "change-of-timer");

    private static final List<EventType> KNOWN = List.of(
            CHANGE_OF_BITSTRING,
            CHANGE_OF_STATE,
            CHANGE_OF_VALUE,
            COMMAND_FAILURE,
            FLOATING_LIMIT,
            OUT_OF_RANGE,
            COMPLEX_EVENT_TYPE,
            CHANGE_OF_LIFE_SAFETY,
            EXTENDED,
            BUFFER_READY,
            UNSIGNED_RANGE,
            ACCESS_EVENT,
            DOUBLE_OUT_OF_RANGE,
            SIGNED_OUT_OF_RANGE,
            UNSIGNED_OUT_OF_RANGE,
            CHANGE_OF_CHARACTERSTRING,
            CHANGE_OF_STATUS_FLAGS,
            CHANGE_OF_RELIABILITY,
            NONE,
            CHANGE_OF_DISCRETE_VALUE,
            CHANGE_OF_TIMER);

    private static final Map<Long, EventType> BY_VALUE = KNOWN.stream()
            .collect(Collectors.toUnmodifiableMap(EventType::value, Function.identity()));

    private static final Map<String, EventType> BY_NAME = KNOWN.stream()
            .collect(Collectors.toUnmodifiableMap(EventType::name, Function.identity()));

    private EventType(long value, String name) {
        super(value, name);
    }

    /**
     * The event type of this number: its constant, or a new instance for a number without a constant.
     *
     * @param value the number, 0 to {@value #MAX_VALUE}
     * @return the event type
     * @throws IllegalArgumentException if {@code value} is outside 0 to {@value #MAX_VALUE}
     */
    public static EventType of(long value) {
        checkRange(value, MAX_VALUE, "EventType");
        EventType known = BY_VALUE.get(value);
        return known != null ? known : new EventType(value, null);
    }

    /**
     * The constant of this name, as the standard writes it: for example {@code change-of-bitstring}.
     *
     * @param name the name, in lower case with hyphens
     * @return the constant, or empty if no constant has this name
     */
    public static Optional<EventType> byName(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    /**
     * Every event type that has a constant, in ascending order of number.
     *
     * @return an unmodifiable list
     */
    public static List<EventType> known() {
        return KNOWN;
    }

    @Override
    public boolean isProprietary() {
        return value() >= PROPRIETARY_MIN;
    }
}
