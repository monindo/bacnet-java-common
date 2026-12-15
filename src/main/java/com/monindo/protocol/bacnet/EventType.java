package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Event algorithm of an event enrollment (BACnetEventType).
 *
 * <p>Open enumeration: {@link #of(long)} accepts every value in 0..65535; values not listed below are
 * kept as they are. Proprietary range: 64..65535. Written by hand from BACnetEventType
 * in the standard; not one of the generated enumerations.
 */
public final class EventType extends OpenEnumeration {

    /** Largest value this type accepts. */
    public static final long MAX_VALUE = 65535L;
    /** First value of the proprietary range. */
    public static final long PROPRIETARY_MIN = 64L;

    /** {@code change-of-bitstring} (0). */
    public static final EventType CHANGE_OF_BITSTRING = new EventType(0L, "change-of-bitstring");

    /** {@code change-of-state} (1). */
    public static final EventType CHANGE_OF_STATE = new EventType(1L, "change-of-state");

    /** {@code change-of-value} (2). */
    public static final EventType CHANGE_OF_VALUE = new EventType(2L, "change-of-value");

    /** {@code command-failure} (3). */
    public static final EventType COMMAND_FAILURE = new EventType(3L, "command-failure");

    /** {@code floating-limit} (4). */
    public static final EventType FLOATING_LIMIT = new EventType(4L, "floating-limit");

    /** {@code out-of-range} (5). */
    public static final EventType OUT_OF_RANGE = new EventType(5L, "out-of-range");

    /** {@code complex-event-type} (6). */
    public static final EventType COMPLEX_EVENT_TYPE = new EventType(6L, "complex-event-type");

    /** {@code change-of-life-safety} (8). */
    public static final EventType CHANGE_OF_LIFE_SAFETY = new EventType(8L, "change-of-life-safety");

    /** {@code extended} (9). */
    public static final EventType EXTENDED = new EventType(9L, "extended");

    /** {@code buffer-ready} (10). */
    public static final EventType BUFFER_READY = new EventType(10L, "buffer-ready");

    /** {@code unsigned-range} (11). */
    public static final EventType UNSIGNED_RANGE = new EventType(11L, "unsigned-range");

    /** {@code access-event} (13). */
    public static final EventType ACCESS_EVENT = new EventType(13L, "access-event");

    /** {@code double-out-of-range} (14). */
    public static final EventType DOUBLE_OUT_OF_RANGE = new EventType(14L, "double-out-of-range");

    /** {@code signed-out-of-range} (15). */
    public static final EventType SIGNED_OUT_OF_RANGE = new EventType(15L, "signed-out-of-range");

    /** {@code unsigned-out-of-range} (16). */
    public static final EventType UNSIGNED_OUT_OF_RANGE = new EventType(16L, "unsigned-out-of-range");

    /** {@code change-of-characterstring} (17). */
    public static final EventType CHANGE_OF_CHARACTERSTRING = new EventType(17L, "change-of-characterstring");

    /** {@code change-of-status-flags} (18). */
    public static final EventType CHANGE_OF_STATUS_FLAGS = new EventType(18L, "change-of-status-flags");

    /** {@code change-of-reliability} (19). */
    public static final EventType CHANGE_OF_RELIABILITY = new EventType(19L, "change-of-reliability");

    /** {@code none} (20). */
    public static final EventType NONE = new EventType(20L, "none");

    /** {@code change-of-discrete-value} (21). */
    public static final EventType CHANGE_OF_DISCRETE_VALUE = new EventType(21L, "change-of-discrete-value");

    /** {@code change-of-timer} (22). */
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
     * The constant for {@code value}, or a new instance for a value this type does not list.
     *
     * @throws IllegalArgumentException if {@code value} is outside 0..{@link #MAX_VALUE}
     */
    public static EventType of(long value) {
        checkRange(value, MAX_VALUE, "EventType");
        EventType known = BY_VALUE.get(value);
        return known != null ? known : new EventType(value, null);
    }

    /** The constant listed under {@code name}. */
    public static Optional<EventType> byName(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    /** Every listed value, in ascending order. */
    public static List<EventType> known() {
        return KNOWN;
    }

    @Override
    public boolean isProprietary() {
        return value() >= PROPRIETARY_MIN;
    }
}
