package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * One data point of an EDE file: one object of one device. An empty text in an optional member is the same as no
 * value.
 *
 * @param keyName             name of the point in the engineering data, may be empty
 * @param deviceInstance      instance of the Device object, 0..4194302
 * @param objectName          Object_Name, may be empty
 * @param object              object identifier, instance 0..4194302
 * @param description         description
 * @param presentValueDefault default of the present value, finite
 * @param minPresentValue     smallest present value, finite
 * @param maxPresentValue     largest present value, finite
 * @param commandable         whether the present value is commandable; empty when unknown
 * @param supportsCov         whether the object reports changes of value; empty when unknown
 * @param highLimit           high alarm limit, finite
 * @param lowLimit            low alarm limit, finite
 * @param stateTextReference  reference to a list of state texts, kept as written
 * @param unitCode            engineering units as their number, 0..65535
 * @param vendorAddress       address of the point in the vendor's system, kept as written
 * @param notificationClass   notification class, 0..4194303; only layout version 4 holds it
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
