package com.monindo.protocol.bacnet.apdu;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The service-choice table matches {@code registries/services.json}. */
class ServiceChoiceTest {

    @Test
    void namesAndNumbersMatchTheRegistry() {
        List<Map<String, Object>> services = Kb.array(Kb.object("registries/services.json"), "services").stream()
                .map(MiniJson::object).toList();
        int confirmed = 0;
        int unconfirmed = 0;
        for (Map<String, Object> s : services) {
            int id = (int) MiniJson.asLong(s.get("id"));
            String name = (String) s.get("name");
            if (s.get("kind").equals("confirmed")) {
                confirmed++;
                assertThat(ServiceChoice.confirmedName(id)).as("confirmed %d", id).isEqualTo(name);
            } else {
                unconfirmed++;
                assertThat(ServiceChoice.unconfirmedName(id)).as("unconfirmed %d", id).isEqualTo(name);
            }
        }
        assertThat(ServiceChoice.confirmedCount()).isEqualTo(confirmed);
        assertThat(ServiceChoice.unconfirmedCount()).isEqualTo(unconfirmed);
        assertThat(ServiceChoice.confirmedName(ServiceChoice.READ_PROPERTY)).isEqualTo("read-property");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.SUBSCRIBE_COV_PROPERTY)).isEqualTo("subscribe-cov-property");
        assertThat(ServiceChoice.unconfirmedName(ServiceChoice.WHO_IS)).isEqualTo("who-is");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.DEVICE_COMMUNICATION_CONTROL))
                .isEqualTo("device-communication-control");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.REINITIALIZE_DEVICE)).isEqualTo("reinitialize-device");
        assertThat(ServiceChoice.unconfirmedName(ServiceChoice.TIME_SYNCHRONIZATION))
                .isEqualTo("time-synchronization");
        assertThat(ServiceChoice.unconfirmedName(ServiceChoice.UTC_TIME_SYNCHRONIZATION))
                .isEqualTo("utc-time-synchronization");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.ACKNOWLEDGE_ALARM)).isEqualTo("acknowledge-alarm");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.GET_ALARM_SUMMARY)).isEqualTo("get-alarm-summary");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.GET_ENROLLMENT_SUMMARY))
                .isEqualTo("get-enrollment-summary");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.ATOMIC_READ_FILE)).isEqualTo("atomic-read-file");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.ATOMIC_WRITE_FILE)).isEqualTo("atomic-write-file");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.CREATE_OBJECT)).isEqualTo("create-object");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.DELETE_OBJECT)).isEqualTo("delete-object");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.READ_RANGE)).isEqualTo("read-range");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.GET_EVENT_INFORMATION))
                .isEqualTo("get-event-information");
        assertThat(ServiceChoice.confirmedName(ServiceChoice.CONFIRMED_EVENT_NOTIFICATION))
                .isEqualTo("confirmed-event-notification");
        assertThat(ServiceChoice.unconfirmedName(ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION))
                .isEqualTo("unconfirmed-event-notification");
    }

    @Test
    void unknownChoicesAreNamedNotThrown() {
        assertThat(ServiceChoice.confirmedName(200)).contains("200");
        assertThat(ServiceChoice.unconfirmedName(-1)).contains("-1");
    }
}
