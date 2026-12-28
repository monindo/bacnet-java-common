package com.monindo.protocol.bacnet.type;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The properties of the Schedule and Calendar objects, through the octets of a WriteProperty request. */
class ScheduleDatatypesTest {

    private static final int ANY = BACnetValue.Date.UNSPECIFIED;
    private static final ObjectIdentifier SCHEDULE = ObjectIdentifier.of(ObjectType.SCHEDULE, 1);
    private static final ObjectIdentifier CALENDAR = ObjectIdentifier.of(ObjectType.CALENDAR, 1);
    private static final BACnetValue.Date DAY = new BACnetValue.Date(2027, 1, 15, 5);
    private static final BACnetValue.Date OPEN = new BACnetValue.Date(ANY, ANY, ANY, ANY);

    private static final List<CalendarEntry> ENTRIES = List.of(new CalendarEntry.OfDate(DAY),
            new CalendarEntry.OfDate(new BACnetValue.Date(ANY, 13, 32, ANY)),
            new CalendarEntry.OfDateRange(new DateRange(DAY, OPEN)),
            new CalendarEntry.OfDateRange(new DateRange(OPEN, DAY)),
            new CalendarEntry.OfWeekNDay(new BACnetValue.OctetString(new byte[] {14, 9, (byte) 0xFF})));

    private static TimeValue at(int hour, BACnetValue value) {
        return new TimeValue(new BACnetValue.Time(hour, 0, 0, 0), value);
    }

    /** The primitive values that a time value can have. */
    private static List<TimeValue> values() {
        return List.of(at(0, BACnetValue.Null.INSTANCE), at(1, new BACnetValue.Bool(true)),
                at(2, new BACnetValue.Unsigned(300)), at(3, new BACnetValue.Signed(-300)),
                at(4, new BACnetValue.Real(21.5f)), at(5, new BACnetValue.Enumerated(1)),
                at(6, BACnetValue.CharacterString.of("night")), at(7, new BACnetValue.ObjectId(CALENDAR)), at(8, DAY));
    }

    private static <T> T written(ObjectIdentifier object, PropertyIdentifier property, Datatype<T> type, T value)
            throws Exception {
        byte[] params = PropertyCodec.encodeWriteProperty(object, PropertyReference.of(property), type.encode(value),
                Priority.LOWEST, 1_400);
        return type.decode(PropertyCodec.decodeWriteProperty(params, DecodeLimits.DEFAULT).value());
    }

    @Test
    @Requirement("REQ-SCH-001")
    void aWeekHasSevenDays() throws Exception {
        List<DailySchedule> week = new ArrayList<>(Collections.nCopies(7, new DailySchedule(List.of())));
        assertThat(written(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE, Datatypes.listOf(DailySchedule.TYPE), week))
                .isEqualTo(week);
        week.set(0, new DailySchedule(values()));
        week.set(6, new DailySchedule(List.of(at(9, new BACnetValue.Real(1f)))));
        assertThat(written(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE, Datatypes.listOf(DailySchedule.TYPE), week))
                .isEqualTo(week);
    }

    @Test
    @Requirement("REQ-SCH-001")
    void aSpecialEventHasEveryFormOfPeriod() throws Exception {
        List<SpecialEvent> events = new ArrayList<>();
        ENTRIES.forEach(e -> events.add(new SpecialEvent(new SpecialEventPeriod.OfCalendarEntry(e), values(), 1)));
        events.add(new SpecialEvent(new SpecialEventPeriod.OfCalendarReference(CALENDAR), List.of(), 16));
        assertThat(written(SCHEDULE, PropertyIdentifier.EXCEPTION_SCHEDULE, Datatypes.listOf(SpecialEvent.TYPE),
                events)).isEqualTo(events);
    }

    @Test
    @Requirement("REQ-SCH-001")
    void aDateListHasEveryFormOfEntry() throws Exception {
        assertThat(written(CALENDAR, PropertyIdentifier.DATE_LIST, Datatypes.listOf(CalendarEntry.TYPE), ENTRIES))
                .isEqualTo(ENTRIES);
        assertThat(written(CALENDAR, PropertyIdentifier.DATE_LIST, Datatypes.listOf(CalendarEntry.TYPE), List.of()))
                .isEmpty();
    }
}
