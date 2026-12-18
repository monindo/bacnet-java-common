package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The event state of an object that detects events: the enumeration {@code BACnetEventState}. The normal state, the
 * fault state, and the off-normal states such as {@link #HIGH_LIMIT}.
 *
 * <p>The enumeration is open. {@link #of(long)} accepts each value from 0 to 65535, also a value without a constant
 * here: a proprietary value, or a value of a later revision of the standard. The library keeps such a value as it
 * is. The proprietary range is 64 to 65535.
 *
 * <p>Two instances are equal when their numbers are equal: compare them with {@code equals}, not with {@code ==}.
 */
public final class EventState extends OpenEnumeration {

    /** The largest value that this type accepts. */
    public static final long MAX_VALUE = 65535L;
    /** The first value of the proprietary range. */
    public static final long PROPRIETARY_MIN = 64L;

    /** The event state {@code normal} (0). */
    public static final EventState NORMAL = new EventState(0L, "normal");

    /** The event state {@code fault} (1). */
    public static final EventState FAULT = new EventState(1L, "fault");

    /** The event state {@code offnormal} (2). */
    public static final EventState OFFNORMAL = new EventState(2L, "offnormal");

    /** The event state {@code high-limit} (3). */
    public static final EventState HIGH_LIMIT = new EventState(3L, "high-limit");

    /** The event state {@code low-limit} (4). */
    public static final EventState LOW_LIMIT = new EventState(4L, "low-limit");

    /** The event state {@code life-safety-alarm} (5). */
    public static final EventState LIFE_SAFETY_ALARM = new EventState(5L, "life-safety-alarm");

    private static final List<EventState> KNOWN = List.of(
            NORMAL,
            FAULT,
            OFFNORMAL,
            HIGH_LIMIT,
            LOW_LIMIT,
            LIFE_SAFETY_ALARM);

    private static final Map<Long, EventState> BY_VALUE = KNOWN.stream()
            .collect(Collectors.toUnmodifiableMap(EventState::value, Function.identity()));

    private static final Map<String, EventState> BY_NAME = KNOWN.stream()
            .collect(Collectors.toUnmodifiableMap(EventState::name, Function.identity()));

    private EventState(long value, String name) {
        super(value, name);
    }

    /**
     * The event state of this number: its constant, or a new instance for a number without a constant.
     *
     * @param value the number, 0 to {@value #MAX_VALUE}
     * @return the event state
     * @throws IllegalArgumentException if {@code value} is outside 0 to {@value #MAX_VALUE}
     */
    public static EventState of(long value) {
        checkRange(value, MAX_VALUE, "EventState");
        EventState known = BY_VALUE.get(value);
        return known != null ? known : new EventState(value, null);
    }

    /**
     * The constant of this name, as the standard writes it: for example {@code normal}.
     *
     * @param name the name, in lower case with hyphens
     * @return the constant, or empty if no constant has this name
     */
    public static Optional<EventState> byName(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    /**
     * Every event state that has a constant, in ascending order of number.
     *
     * @return an unmodifiable list
     */
    public static List<EventState> known() {
        return KNOWN;
    }

    @Override
    public boolean isProprietary() {
        return value() >= PROPRIETARY_MIN;
    }
}
