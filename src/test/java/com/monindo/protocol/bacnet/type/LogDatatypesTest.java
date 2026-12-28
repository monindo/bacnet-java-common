package com.monindo.protocol.bacnet.type;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The record of a Trend Log Multiple: one entry for each member, in the order of the members. */
class LogDatatypesTest {

    private static final DateTime AT = new DateTime(new BACnetValue.Date(2027, 1, 15, 5),
            new BACnetValue.Time(9, 0, 0, 0));

    private static LogMultipleRecord decode(String hex) throws Exception {
        return LogMultipleRecord.TYPE.decode(PropertyCodec.decodeWriteProperty(HexFormat.of().parseHex(hex),
                DecodeLimits.DEFAULT).value());
    }

    @Test
    @Requirement({"REQ-OBJ-TL-004", "REQ-OBJ-TL-005"})
    void aRecordHoldsTheEntryOfEachMember() throws Exception {
        LogMultipleRecord record = decode(
                "0c06c0000119833e0ea47f010f05b4090000000f1e1e1c413000007e9101911f7f1f1f3f");
        assertThat(record).isEqualTo(new LogMultipleRecord(AT, new LogData.OfLogData(List.of(
                new LogMultipleDatum.OfRealValue(11f),
                new LogMultipleDatum.OfFailure(new BACnetError(ErrorClass.OBJECT, ErrorCode.UNKNOWN_OBJECT))))));
        assertThat(LogMultipleRecord.TYPE.decode(LogMultipleRecord.TYPE.encode(record))).isEqualTo(record);
    }

    @Test
    @Requirement("REQ-OBJ-TL-004")
    void everyKindOfEntryAndOfRecordKeepsItsValue() throws Exception {
        List<LogData> all = List.of(new LogData.OfLogStatus(new LogStatus(false, true, false)),
                new LogData.OfTimeChange(-3600f), new LogData.OfLogData(List.of()),
                new LogData.OfLogData(List.of(new LogMultipleDatum.OfBooleanValue(true),
                        new LogMultipleDatum.OfEnumeratedValue(1), new LogMultipleDatum.OfUnsignedValue(7),
                        new LogMultipleDatum.OfIntegerValue(-7), new LogMultipleDatum.OfNullValue(),
                        new LogMultipleDatum.OfBitstringValue(new BACnetValue.BitString(true, false)),
                        new LogMultipleDatum.OfAnyValue(BACnetValue.CharacterString.of("x")))));
        for (LogData data : all) {
            LogMultipleRecord record = new LogMultipleRecord(AT, data);
            assertThat(LogMultipleRecord.TYPE.decode(LogMultipleRecord.TYPE.encode(record))).isEqualTo(record);
            String json = BACnetJson.write(LogMultipleRecord.TYPE, record);
            assertThat(BACnetJson.read(LogMultipleRecord.TYPE, json, JsonLimits.DEFAULT)).isEqualTo(record);
        }
    }

    @Test
    void theEntriesAreACopyWithoutNull() {
        LogMultipleDatum[] entries = {new LogMultipleDatum.OfRealValue(1f)};
        LogData.OfLogData data = new LogData.OfLogData(Arrays.asList(entries));
        entries[0] = null;
        assertThat(data.values()).containsExactly(new LogMultipleDatum.OfRealValue(1f));
        assertThatThrownBy(() -> new LogData.OfLogData(Arrays.asList(entries)))
                .isInstanceOf(NullPointerException.class);
    }
}
