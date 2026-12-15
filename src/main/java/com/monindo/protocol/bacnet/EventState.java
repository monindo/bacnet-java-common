package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * State of an event-initiating object (BACnetEventState): alarm states, fault and normal.
 *
 * <p>Open enumeration: {@link #of(long)} accepts every value in 0..65535; values not listed below are
 * kept as they are. Proprietary range: 64..65535. Written by hand from BACnetEventState
 * in the standard; not one of the generated enumerations.
 */
public final class EventState extends OpenEnumeration {

    /** Largest value this type accepts. */
    public static final long MAX_VALUE = 65535L;
    /** First value of the proprietary range. */
    public static final long PROPRIETARY_MIN = 64L;

    /** {@code normal} (0). */
    public static final EventState NORMAL = new EventState(0L, "normal");

    /** {@code fault} (1). */
    public static final EventState FAULT = new EventState(1L, "fault");

    /** {@code offnormal} (2). */
    public static final EventState OFFNORMAL = new EventState(2L, "offnormal");

    /** {@code high-limit} (3). */
    public static final EventState HIGH_LIMIT = new EventState(3L, "high-limit");

    /** {@code low-limit} (4). */
    public static final EventState LOW_LIMIT = new EventState(4L, "low-limit");

    /** {@code life-safety-alarm} (5). */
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
     * The constant for {@code value}, or a new instance for a value this type does not list.
     *
     * @throws IllegalArgumentException if {@code value} is outside 0..{@link #MAX_VALUE}
     */
    public static EventState of(long value) {
        checkRange(value, MAX_VALUE, "EventState");
        EventState known = BY_VALUE.get(value);
        return known != null ? known : new EventState(value, null);
    }

    /** The constant listed under {@code name}. */
    public static Optional<EventState> byName(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    /** Every listed value, in ascending order. */
    public static List<EventState> known() {
        return KNOWN;
    }

    @Override
    public boolean isProprietary() {
        return value() >= PROPRIETARY_MIN;
    }
}
