package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The properties of the Device object: the same for the server's object database and for the node that answers
 * without a server. Nothing in it is writable from the network.
 */
public final class DeviceModel {

    /** Protocol_Version. */
    public static final int PROTOCOL_VERSION = 1;
    /**
     * Protocol_Revision announced. 14 is the first revision with Property_List, which is implemented; the revision a
     * conformant device of this feature set should announce is to verify (Q-01).
     */
    public static final int PROTOCOL_REVISION = 14;
    public static final int MAX_APDU = 1476;
    /** BACnetSegmentation segmented-both: segmented requests are accepted and segmented responses are sent. */
    public static final int SEGMENTED_BOTH = 0;
    /** BACnetSegmentation segmented-transmit: segmented responses are sent, segmented requests are not accepted. */
    public static final int SEGMENTED_TRANSMIT = 1;
    /** BACnetSegmentation segmented-receive. */
    public static final int SEGMENTED_RECEIVE = 2;
    /** BACnetSegmentation no-segmentation: what a node without server announces. */
    public static final int NO_SEGMENTATION = 3;
    /** Length of the services bit string: one bit per BACnetServicesSupported position in the standard (0..49). */
    public static final int SERVICES_BITS = 50;

    /**
     * BACnetServicesSupported positions of what an attached client processes: the confirmed and unconfirmed COV and
     * event notifications, I-Am and I-Have.
     */
    private static final int[] CLIENT_SERVICES = {1, 2, 26, 27, 28, 29};

    /** What differs between the devices that use this model. */
    public record Settings(DeviceIdentity identity, int segmentation, int maxSegmentsAccepted,
                           Duration segmentTimeout, Duration apduTimeout, int retries, UUID deviceUuid) {
    }

    private final Settings settings;
    private final ObjectIdentifier identifier;
    private final List<PropertyIdentifier> properties;
    private final Supplier<List<ObjectIdentifier>> objectList;
    private final Supplier<BACnetValue.BitString> services;
    private final Supplier<BACnetValue.BitString> objectTypes;
    private final LongSupplier databaseRevision;

    public DeviceModel(Settings settings, Supplier<List<ObjectIdentifier>> objectList,
                       Supplier<BACnetValue.BitString> services, Supplier<BACnetValue.BitString> objectTypes,
                       LongSupplier databaseRevision) {
        this.settings = settings;
        this.identifier = ObjectIdentifier.of(ObjectType.DEVICE, settings.identity().instance());
        this.objectList = objectList;
        this.services = services;
        this.objectTypes = objectTypes;
        this.databaseRevision = databaseRevision;
        List<PropertyIdentifier> p = new ArrayList<>(List.of(PropertyIdentifier.OBJECT_IDENTIFIER,
                PropertyIdentifier.OBJECT_NAME, PropertyIdentifier.OBJECT_TYPE, PropertyIdentifier.PROPERTY_LIST,
                PropertyIdentifier.SYSTEM_STATUS, PropertyIdentifier.VENDOR_NAME,
                PropertyIdentifier.VENDOR_IDENTIFIER, PropertyIdentifier.MODEL_NAME,
                PropertyIdentifier.FIRMWARE_REVISION, PropertyIdentifier.APPLICATION_SOFTWARE_VERSION,
                PropertyIdentifier.PROTOCOL_VERSION, PropertyIdentifier.PROTOCOL_REVISION,
                PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED, PropertyIdentifier.PROTOCOL_OBJECT_TYPES_SUPPORTED,
                PropertyIdentifier.OBJECT_LIST, PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED,
                PropertyIdentifier.SEGMENTATION_SUPPORTED, PropertyIdentifier.APDU_SEGMENT_TIMEOUT,
                PropertyIdentifier.APDU_TIMEOUT, PropertyIdentifier.NUMBER_OF_APDU_RETRIES,
                PropertyIdentifier.DEVICE_ADDRESS_BINDING, PropertyIdentifier.DATABASE_REVISION));
        if (settings.maxSegmentsAccepted() > 0) {
            p.add(PropertyIdentifier.MAX_SEGMENTS_ACCEPTED); // required of a device that receives segments
        }
        if (settings.deviceUuid() != null) {
            p.add(PropertyIdentifier.DEVICE_UUID); // 135-2016bj: required for a device with a BACnet/SC port
        }
        if (settings.identity().description() != null) {
            p.add(PropertyIdentifier.DESCRIPTION);
        }
        if (settings.identity().location() != null) {
            p.add(PropertyIdentifier.LOCATION);
        }
        this.properties = List.copyOf(p);
    }

    public ObjectIdentifier identifier() {
        return identifier;
    }

    public String name() {
        return settings.identity().name();
    }

    /** Every property, in a fixed order. */
    public List<PropertyIdentifier> properties() {
        return properties;
    }

    public static boolean isOptional(PropertyIdentifier p) {
        return p.equals(PropertyIdentifier.DESCRIPTION) || p.equals(PropertyIdentifier.LOCATION);
    }

    public static boolean isArray(PropertyIdentifier p) {
        return p.equals(PropertyIdentifier.PROPERTY_LIST) || p.equals(PropertyIdentifier.OBJECT_LIST);
    }

    /** The services bit string: {@code executed} positions, and what a client processes when one is attached. */
    public static BACnetValue.BitString services(boolean client, int[]... executed) {
        boolean[] bits = new boolean[SERVICES_BITS];
        for (int[] group : executed) {
            for (int b : group) {
                bits[b] = true;
            }
        }
        if (client) {
            for (int b : CLIENT_SERVICES) {
                bits[b] = true;
            }
        }
        return new BACnetValue.BitString(bits);
    }

    /** Property_List: every property except Object_Identifier, Object_Name, Object_Type and Property_List itself. */
    private BACnetValue propertyList() {
        List<BACnetValue> out = new ArrayList<>();
        for (PropertyIdentifier p : properties) {
            if (!p.equals(PropertyIdentifier.OBJECT_IDENTIFIER) && !p.equals(PropertyIdentifier.OBJECT_NAME)
                    && !p.equals(PropertyIdentifier.OBJECT_TYPE) && !p.equals(PropertyIdentifier.PROPERTY_LIST)) {
                out.add(new BACnetValue.Enumerated(p.value()));
            }
        }
        return new BACnetValue.ValueList(out);
    }

    /** The whole value of a property listed by {@link #properties()} (an array as a {@link BACnetValue.ValueList}). */
    public BACnetValue read(PropertyIdentifier p) {
        DeviceIdentity id = settings.identity();
        if (p.equals(PropertyIdentifier.OBJECT_IDENTIFIER)) {
            return new BACnetValue.ObjectId(identifier);
        } else if (p.equals(PropertyIdentifier.OBJECT_NAME)) {
            return BACnetValue.CharacterString.of(id.name());
        } else if (p.equals(PropertyIdentifier.OBJECT_TYPE)) {
            return new BACnetValue.Enumerated(ObjectType.DEVICE.value());
        } else if (p.equals(PropertyIdentifier.PROPERTY_LIST)) {
            return propertyList();
        } else if (p.equals(PropertyIdentifier.SYSTEM_STATUS)) {
            return new BACnetValue.Enumerated(0); // operational
        } else if (p.equals(PropertyIdentifier.VENDOR_NAME)) {
            return BACnetValue.CharacterString.of(id.vendorName());
        } else if (p.equals(PropertyIdentifier.VENDOR_IDENTIFIER)) {
            return new BACnetValue.Unsigned(id.vendorId());
        } else if (p.equals(PropertyIdentifier.MODEL_NAME)) {
            return BACnetValue.CharacterString.of(id.modelName());
        } else if (p.equals(PropertyIdentifier.FIRMWARE_REVISION)) {
            return BACnetValue.CharacterString.of(id.firmwareRevision());
        } else if (p.equals(PropertyIdentifier.APPLICATION_SOFTWARE_VERSION)) {
            return BACnetValue.CharacterString.of(id.applicationSoftwareVersion());
        } else if (p.equals(PropertyIdentifier.PROTOCOL_VERSION)) {
            return new BACnetValue.Unsigned(PROTOCOL_VERSION);
        } else if (p.equals(PropertyIdentifier.PROTOCOL_REVISION)) {
            return new BACnetValue.Unsigned(PROTOCOL_REVISION);
        } else if (p.equals(PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED)) {
            return services.get();
        } else if (p.equals(PropertyIdentifier.PROTOCOL_OBJECT_TYPES_SUPPORTED)) {
            return objectTypes.get();
        } else if (p.equals(PropertyIdentifier.OBJECT_LIST)) {
            List<BACnetValue> ids = new ArrayList<>();
            for (ObjectIdentifier o : objectList.get()) {
                ids.add(new BACnetValue.ObjectId(o));
            }
            return new BACnetValue.ValueList(ids);
        } else if (p.equals(PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED)) {
            return new BACnetValue.Unsigned(MAX_APDU);
        } else if (p.equals(PropertyIdentifier.SEGMENTATION_SUPPORTED)) {
            return new BACnetValue.Enumerated(settings.segmentation());
        } else if (p.equals(PropertyIdentifier.MAX_SEGMENTS_ACCEPTED)) {
            return new BACnetValue.Unsigned(settings.maxSegmentsAccepted());
        } else if (p.equals(PropertyIdentifier.APDU_SEGMENT_TIMEOUT)) {
            return new BACnetValue.Unsigned(settings.segmentTimeout().toMillis());
        } else if (p.equals(PropertyIdentifier.APDU_TIMEOUT)) {
            return new BACnetValue.Unsigned(settings.apduTimeout().toMillis());
        } else if (p.equals(PropertyIdentifier.NUMBER_OF_APDU_RETRIES)) {
            return new BACnetValue.Unsigned(settings.retries());
        } else if (p.equals(PropertyIdentifier.DEVICE_ADDRESS_BINDING)) {
            return new BACnetValue.ValueList(List.of());
        } else if (p.equals(PropertyIdentifier.DATABASE_REVISION)) {
            return new BACnetValue.Unsigned(databaseRevision.getAsLong());
        } else if (p.equals(PropertyIdentifier.DEVICE_UUID)) {
            UUID u = settings.deviceUuid();
            return new BACnetValue.OctetString(ByteBuffer.allocate(16)
                    .putLong(u.getMostSignificantBits()).putLong(u.getLeastSignificantBits()).array());
        } else if (p.equals(PropertyIdentifier.DESCRIPTION)) {
            return BACnetValue.CharacterString.of(id.description());
        } else if (p.equals(PropertyIdentifier.LOCATION)) {
            return BACnetValue.CharacterString.of(id.location());
        }
        throw new IllegalStateException("property not in the model: " + p);
    }
}
