package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * One data point of an EDE file: one object of one device. An empty text in an optional component is the same as no
 * value.
 *
 * @param keyName             the name of the point in the engineering data; can be empty
 * @param deviceInstance      the instance of the Device object, 0 to 4194302
 * @param objectName          the Object_Name; can be empty
 * @param object              the object identifier, with an instance from 0 to 4194302
 * @param description         the description, if any
 * @param presentValueDefault the default of the present value, if any; a finite number
 * @param minPresentValue     the smallest present value, if any; a finite number
 * @param maxPresentValue     the largest present value, if any; a finite number
 * @param commandable         whether the present value is commandable; empty if not known
 * @param supportsCov         whether the object reports changes of value; empty if not known
 * @param highLimit           the high limit of the alarm, if any; a finite number
 * @param lowLimit            the low limit of the alarm, if any; a finite number
 * @param stateTextReference  the reference to a list of state texts, as written
 * @param unitCode            the engineering units as their number, 0 to 65535
 * @param vendorAddress       the address of the point in the system of the vendor, as written
 * @param notificationClass   the notification class, 0 to 4194303; only layout version 4 holds it
 */
public record EdePoint(String keyName, int deviceInstance, String objectName, ObjectIdentifier object,
                       Optional<String> description, Optional<Double> presentValueDefault,
                       Optional<Double> minPresentValue, Optional<Double> maxPresentValue,
                       Optional<Boolean> commandable, Optional<Boolean> supportsCov, Optional<Double> highLimit,
                       Optional<Double> lowLimit, Optional<String> stateTextReference, OptionalInt unitCode,
                       Optional<String> vendorAddress, OptionalInt notificationClass) {

    /** Largest instance of a device or an object: the next one is the wildcard. */
    static final int MAX_INSTANCE = ObjectIdentifier.MAX_INSTANCE - 1;
    static final int MAX_UNIT_CODE = 0xFFFF;
    static final int MAX_NOTIFICATION_CLASS = ObjectIdentifier.MAX_INSTANCE;

    /**
     * Checks the components. An empty text becomes no value.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a number is out of range, or is not finite
     */
    public EdePoint {
        Objects.requireNonNull(keyName, "keyName");
        Objects.requireNonNull(objectName, "objectName");
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(commandable, "commandable");
        Objects.requireNonNull(supportsCov, "supportsCov");
        check(deviceInstance, MAX_INSTANCE, "device instance");
        check(object.instance(), MAX_INSTANCE, "object instance");
        description = text(description);
        stateTextReference = text(stateTextReference);
        vendorAddress = text(vendorAddress);
        finite(presentValueDefault);
        finite(minPresentValue);
        finite(maxPresentValue);
        finite(highLimit);
        finite(lowLimit);
        unitCode.ifPresent(v -> check(v, MAX_UNIT_CODE, "unit code"));
        notificationClass.ifPresent(v -> check(v, MAX_NOTIFICATION_CLASS, "notification class"));
    }

    private static void check(int value, int max, String name) {
        if (value < 0 || value > max) {
            throw new IllegalArgumentException(name + " out of range 0.." + max + ": " + value);
        }
    }

    private static Optional<String> text(Optional<String> value) {
        return value.filter(s -> !s.isEmpty());
    }

    private static void finite(Optional<Double> value) {
        if (value.isPresent() && !Double.isFinite(value.get())) {
            throw new IllegalArgumentException("number is not finite");
        }
    }
}
