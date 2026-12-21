package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * One data point of an EDE file: one object of one device, one row of the file. The record is immutable. An empty
 * text in an optional component is the same as no value. {@link #builder(int, ObjectIdentifier)} makes a point
 * without naming every component.
 *
 * <p>The two flags keep an empty field apart from {@code Y}. An empty field has a meaning of its own: an empty
 * settable field means that a client may set the present value, an empty supports-COV field that the object supports
 * COV. {@link #isSettable()} and {@link #isCovSupported()} apply that meaning.
 *
 * @param keyName             the name of the point in the user interface of the client, unique in the system; can
 *                            be empty
 * @param deviceInstance      the instance of the Device object that holds the object, 0 to 4194302
 * @param objectName          the Object_Name; can be empty
 * @param object              the object identifier, with an instance from 0 to 4194302
 * @param description         the description, if any
 * @param presentValueDefault the default of the present value, if any: the Relinquish_Default of a commandable
 *                            object; a finite number
 * @param minPresentValue     the smallest present value, if any; a finite number
 * @param maxPresentValue     the largest present value, if any; a finite number
 * @param settable            {@code true} for {@code Y}: a client may set the present value; {@code false} for
 *                            {@code N}: a process of the device sets it; empty for an empty field
 * @param supportsCov         {@code true} for {@code Y}, {@code false} for {@code N}, empty for an empty field
 * @param highLimit           the upper alarm limit, if any; a finite number
 * @param lowLimit            the lower alarm limit, if any; a finite number
 * @param stateTextReference  the reference number of a row of the state-text file, 0 or more; binary and
 *                            multi-state objects only
 * @param unitCode            the engineering units as their number, 0 to 65535
 * @param vendorAddress       an address in the system of the vendor, as text, if any
 * @param notificationClass   the instance of the Notification Class object, 0 to 4194303; only layout 2.3 has
 *                            this column
 */
public record EdePoint(String keyName, int deviceInstance, String objectName, ObjectIdentifier object,
                       Optional<String> description, Optional<Double> presentValueDefault,
                       Optional<Double> minPresentValue, Optional<Double> maxPresentValue,
                       Optional<Boolean> settable, Optional<Boolean> supportsCov, Optional<Double> highLimit,
                       Optional<Double> lowLimit, OptionalInt stateTextReference, OptionalInt unitCode,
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
        Objects.requireNonNull(settable, "settable");
        Objects.requireNonNull(supportsCov, "supportsCov");
        Objects.requireNonNull(stateTextReference, "stateTextReference");
        Objects.requireNonNull(unitCode, "unitCode");
        Objects.requireNonNull(notificationClass, "notificationClass");
        check(deviceInstance, MAX_INSTANCE, "device instance");
        check(object.instance(), MAX_INSTANCE, "object instance");
        description = text(description);
        vendorAddress = text(vendorAddress);
        presentValueDefault = finite(presentValueDefault);
        minPresentValue = finite(minPresentValue);
        maxPresentValue = finite(maxPresentValue);
        highLimit = finite(highLimit);
        lowLimit = finite(lowLimit);
        stateTextReference.ifPresent(v -> check(v, Integer.MAX_VALUE, "state-text reference"));
        unitCode.ifPresent(v -> check(v, MAX_UNIT_CODE, "unit code"));
        notificationClass.ifPresent(v -> check(v, MAX_NOTIFICATION_CLASS, "notification class"));
    }

    /**
     * A builder of a point of this device and object. Every other component starts empty.
     *
     * @param deviceInstance the instance of the Device object, 0 to 4194302
     * @param object         the object identifier, with an instance from 0 to 4194302
     * @return a new builder; {@link Builder#build()} checks the values
     * @throws NullPointerException if {@code object} is {@code null}
     */
    public static Builder builder(int deviceInstance, ObjectIdentifier object) {
        return new Builder(deviceInstance, Objects.requireNonNull(object, "object"));
    }

    /**
     * A builder that starts with the components of this point.
     *
     * @return a new builder
     */
    public Builder toBuilder() {
        Builder b = new Builder(deviceInstance, object);
        b.keyName = keyName;
        b.objectName = objectName;
        b.description = description;
        b.presentValueDefault = presentValueDefault;
        b.minPresentValue = minPresentValue;
        b.maxPresentValue = maxPresentValue;
        b.settable = settable;
        b.supportsCov = supportsCov;
        b.highLimit = highLimit;
        b.lowLimit = lowLimit;
        b.stateTextReference = stateTextReference;
        b.unitCode = unitCode;
        b.vendorAddress = vendorAddress;
        b.notificationClass = notificationClass;
        return b;
    }

    /**
     * Whether a client may set the present value, as the file says it.
     *
     * @return {@code true} for {@code Y} and for an empty field; {@code false} for {@code N}
     */
    public boolean isSettable() {
        return settable.orElse(true);
    }

    /**
     * Whether the object supports COV, as the file says it.
     *
     * @return {@code true} for {@code Y} and for an empty field; {@code false} for {@code N}
     */
    public boolean isCovSupported() {
        return supportsCov.orElse(true);
    }

    private static void check(int value, int max, String name) {
        if (value < 0 || value > max) {
            throw new IllegalArgumentException(name + " out of range 0.." + max + ": " + value);
        }
    }

    private static Optional<String> text(Optional<String> value) {
        return Objects.requireNonNull(value, "text").filter(s -> !s.isEmpty());
    }

    private static Optional<Double> finite(Optional<Double> value) {
        if (Objects.requireNonNull(value, "number").isPresent() && !Double.isFinite(value.get())) {
            throw new IllegalArgumentException("number is not finite");
        }
        return value;
    }

    /**
     * Collects the components of a point. Not thread-safe: use one builder in one thread. A setter replaces the
     * value set before; {@link #build()} checks them all.
     */
    public static final class Builder {
        private final int deviceInstance;
        private final ObjectIdentifier object;
        private String keyName = "";
        private String objectName = "";
        private Optional<String> description = Optional.empty();
        private Optional<Double> presentValueDefault = Optional.empty();
        private Optional<Double> minPresentValue = Optional.empty();
        private Optional<Double> maxPresentValue = Optional.empty();
        private Optional<Boolean> settable = Optional.empty();
        private Optional<Boolean> supportsCov = Optional.empty();
        private Optional<Double> highLimit = Optional.empty();
        private Optional<Double> lowLimit = Optional.empty();
        private OptionalInt stateTextReference = OptionalInt.empty();
        private OptionalInt unitCode = OptionalInt.empty();
        private Optional<String> vendorAddress = Optional.empty();
        private OptionalInt notificationClass = OptionalInt.empty();

        private Builder(int deviceInstance, ObjectIdentifier object) {
            this.deviceInstance = deviceInstance;
            this.object = object;
        }

        /**
         * Sets the keyname. Default: empty.
         *
         * @param value the keyname
         * @return this builder
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Builder keyName(String value) {
            keyName = Objects.requireNonNull(value, "value");
            return this;
        }

        /**
         * Sets the Object_Name. Default: empty.
         *
         * @param value the name
         * @return this builder
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Builder objectName(String value) {
            objectName = Objects.requireNonNull(value, "value");
            return this;
        }

        /**
         * Sets the description. An empty text is no description.
         *
         * @param value the description
         * @return this builder
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Builder description(String value) {
            description = Optional.of(value);
            return this;
        }

        /**
         * Sets the default of the present value.
         *
         * @param value a finite number
         * @return this builder
         */
        public Builder presentValueDefault(double value) {
            presentValueDefault = Optional.of(value);
            return this;
        }

        /**
         * Sets the smallest present value.
         *
         * @param value a finite number
         * @return this builder
         */
        public Builder minPresentValue(double value) {
            minPresentValue = Optional.of(value);
            return this;
        }

        /**
         * Sets the largest present value.
         *
         * @param value a finite number
         * @return this builder
         */
        public Builder maxPresentValue(double value) {
            maxPresentValue = Optional.of(value);
            return this;
        }

        /**
         * Sets the settable flag. Default: empty, which means that a client may set the present value.
         *
         * @param value {@code true} for {@code Y}, {@code false} for {@code N}
         * @return this builder
         */
        public Builder settable(boolean value) {
            settable = Optional.of(value);
            return this;
        }

        /**
         * Sets the supports-COV flag. Default: empty, which means that the object supports COV.
         *
         * @param value {@code true} for {@code Y}, {@code false} for {@code N}
         * @return this builder
         */
        public Builder supportsCov(boolean value) {
            supportsCov = Optional.of(value);
            return this;
        }

        /**
         * Sets the upper alarm limit.
         *
         * @param value a finite number
         * @return this builder
         */
        public Builder highLimit(double value) {
            highLimit = Optional.of(value);
            return this;
        }

        /**
         * Sets the lower alarm limit.
         *
         * @param value a finite number
         * @return this builder
         */
        public Builder lowLimit(double value) {
            lowLimit = Optional.of(value);
            return this;
        }

        /**
         * Sets the reference to a row of the state-text file.
         *
         * @param value the reference number, 0 or more
         * @return this builder
         */
        public Builder stateTextReference(int value) {
            stateTextReference = OptionalInt.of(value);
            return this;
        }

        /**
         * Sets the engineering units.
         *
         * @param value the BACnetEngineeringUnits number, 0 to 65535
         * @return this builder
         */
        public Builder unitCode(int value) {
            unitCode = OptionalInt.of(value);
            return this;
        }

        /**
         * Sets the address of the point in the system of the vendor. An empty text is no address.
         *
         * @param value the address, as text
         * @return this builder
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Builder vendorAddress(String value) {
            vendorAddress = Optional.of(value);
            return this;
        }

        /**
         * Sets the notification class.
         *
         * @param value the instance of the Notification Class object, 0 to 4194303
         * @return this builder
         */
        public Builder notificationClass(int value) {
            notificationClass = OptionalInt.of(value);
            return this;
        }

        /**
         * Makes the point.
         *
         * @return the point
         * @throws IllegalArgumentException if a value is out of range, or a number is not finite
         */
        public EdePoint build() {
            return new EdePoint(keyName, deviceInstance, objectName, object, description, presentValueDefault,
                    minPresentValue, maxPresentValue, settable, supportsCov, highLimit, lowLimit,
                    stateTextReference, unitCode, vendorAddress, notificationClass);
        }
    }
}
