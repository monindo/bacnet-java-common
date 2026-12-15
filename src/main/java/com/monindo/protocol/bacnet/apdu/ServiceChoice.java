package com.monindo.protocol.bacnet.apdu;

/**
 * Service choice numbers (clause 21; {@code ServiceChoiceTest}
 * checks them).
 */
public final class ServiceChoice {

    // Confirmed services used by the client or the server.
    public static final int ACKNOWLEDGE_ALARM = 0;
    public static final int CONFIRMED_COV_NOTIFICATION = 1;
    public static final int CONFIRMED_EVENT_NOTIFICATION = 2;
    public static final int GET_ALARM_SUMMARY = 3;
    public static final int GET_ENROLLMENT_SUMMARY = 4;
    public static final int SUBSCRIBE_COV = 5;
    public static final int ATOMIC_READ_FILE = 6;
    public static final int ATOMIC_WRITE_FILE = 7;
    public static final int ADD_LIST_ELEMENT = 8;
    public static final int REMOVE_LIST_ELEMENT = 9;
    public static final int CREATE_OBJECT = 10;
    public static final int DELETE_OBJECT = 11;
    public static final int READ_PROPERTY = 12;
    public static final int READ_PROPERTY_MULTIPLE = 14;
    public static final int WRITE_PROPERTY = 15;
    public static final int WRITE_PROPERTY_MULTIPLE = 16;
    public static final int DEVICE_COMMUNICATION_CONTROL = 17;
    public static final int CONFIRMED_PRIVATE_TRANSFER = 18;
    public static final int CONFIRMED_TEXT_MESSAGE = 19;
    public static final int REINITIALIZE_DEVICE = 20;
    public static final int READ_RANGE = 26;
    public static final int LIFE_SAFETY_OPERATION = 27;
    public static final int SUBSCRIBE_COV_PROPERTY = 28;
    public static final int GET_EVENT_INFORMATION = 29;
    public static final int SUBSCRIBE_COV_PROPERTY_MULTIPLE = 30;
    public static final int CONFIRMED_COV_NOTIFICATION_MULTIPLE = 31;
    public static final int CONFIRMED_AUDIT_NOTIFICATION = 32;
    public static final int AUDIT_LOG_QUERY = 33;
    public static final int AUTH_REQUEST = 34;

    // Unconfirmed services used by the client or the server.
    public static final int I_AM = 0;
    public static final int I_HAVE = 1;
    public static final int UNCONFIRMED_COV_NOTIFICATION = 2;
    public static final int UNCONFIRMED_EVENT_NOTIFICATION = 3;
    public static final int UNCONFIRMED_PRIVATE_TRANSFER = 4;
    public static final int UNCONFIRMED_TEXT_MESSAGE = 5;
    public static final int TIME_SYNCHRONIZATION = 6;
    public static final int WHO_HAS = 7;
    public static final int WHO_IS = 8;
    public static final int UTC_TIME_SYNCHRONIZATION = 9;
    public static final int WRITE_GROUP = 10;
    public static final int UNCONFIRMED_COV_NOTIFICATION_MULTIPLE = 11;
    public static final int UNCONFIRMED_AUDIT_NOTIFICATION = 12;
    public static final int WHO_AM_I = 13;
    public static final int YOU_ARE = 14;

    private static final String[] CONFIRMED = {
        "acknowledge-alarm", "confirmed-cov-notification", "confirmed-event-notification", "get-alarm-summary",
        "get-enrollment-summary", "subscribe-cov", "atomic-read-file", "atomic-write-file", "add-list-element",
        "remove-list-element", "create-object", "delete-object", "read-property", "read-property-conditional",
        "read-property-multiple", "write-property", "write-property-multiple", "device-communication-control",
        "confirmed-private-transfer", "confirmed-text-message", "reinitialize-device", "vt-open", "vt-close",
        "vt-data", "authenticate", "request-key", "read-range", "life-safety-operation", "subscribe-cov-property",
        "get-event-information", "subscribe-cov-property-multiple", "confirmed-cov-notification-multiple",
        "confirmed-audit-notification", "audit-log-query", "auth-request",
    };

    private static final String[] UNCONFIRMED = {
        "i-am", "i-have", "unconfirmed-cov-notification", "unconfirmed-event-notification",
        "unconfirmed-private-transfer", "unconfirmed-text-message", "time-synchronization", "who-has", "who-is",
        "utc-time-synchronization", "write-group", "unconfirmed-cov-notification-multiple",
        "unconfirmed-audit-notification", "who-am-i", "you-are",
    };

    private ServiceChoice() {
    }

    /** Registry name of a confirmed service, or {@code confirmed-<n>} when unknown. */
    public static String confirmedName(int choice) {
        return choice >= 0 && choice < CONFIRMED.length ? CONFIRMED[choice] : "confirmed-" + choice;
    }

    /** Registry name of an unconfirmed service, or {@code unconfirmed-<n>} when unknown. */
    public static String unconfirmedName(int choice) {
        return choice >= 0 && choice < UNCONFIRMED.length ? UNCONFIRMED[choice] : "unconfirmed-" + choice;
    }

    static int confirmedCount() {
        return CONFIRMED.length;
    }

    static int unconfirmedCount() {
        return UNCONFIRMED.length;
    }
}
