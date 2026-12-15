package com.monindo.protocol.bacnet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Validation and value semantics of the public API types. */
class ApiValidationTest {

    private static final InetSocketAddress ROUTER = new InetSocketAddress(InetAddress.getLoopbackAddress(), 47808);

    @Test
    void addresses() throws Exception {
        BACnetAddress local = BACnetAddress.ip(ROUTER);
        assertThat(local.isRemote()).isFalse();
        assertThat(local).isEqualTo(BACnetAddress.ip(InetAddress.getLoopbackAddress(), 47808));
        assertThat(local.hashCode()).isEqualTo(BACnetAddress.ip(ROUTER).hashCode());
        assertThat(local.toString()).contains("47808");

        byte[] mac = {1, 2};
        BACnetAddress remote = BACnetAddress.remote(ROUTER, 5, mac);
        mac[0] = 9;
        assertThat(remote.mac()).containsExactly(1, 2);
        assertThat(remote.isRemote()).isTrue();
        assertThat(remote.network()).isEqualTo(5);
        assertThat(remote).isNotEqualTo(local).isNotEqualTo(BACnetAddress.remote(ROUTER, 6, new byte[] {1, 2}))
                .isNotEqualTo(BACnetAddress.remote(ROUTER, 5, new byte[] {1, 3}))
                .isEqualTo(BACnetAddress.remote(ROUTER, 5, new byte[] {1, 2}));
        assertThat(remote.toString()).contains("5");

        assertThatThrownBy(() -> BACnetAddress.remote(ROUTER, 0xFFFF, mac)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BACnetAddress.remote(ROUTER, -1, mac)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BACnetAddress.remote(ROUTER, 5, new byte[9]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(BACnetAddress.ip(InetAddress.getByName("::1"), 47808).toString())
                .isEqualTo("[0:0:0:0:0:0:0:1]:47808");
        assertThatThrownBy(() -> BACnetAddress.ip(InetAddress.getLoopbackAddress(), 70000))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void identifiers() {
        ObjectIdentifier oid = ObjectIdentifier.of(ObjectType.DEVICE, 1001);
        assertThat(ObjectIdentifier.fromEncoded(oid.encoded())).isEqualTo(oid);
        assertThat(oid.toString()).isEqualTo("device,1001");
        assertThatThrownBy(() -> ObjectIdentifier.of(ObjectType.DEVICE, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ObjectIdentifier.of(ObjectType.DEVICE, 0x400000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(DeviceIdentifier.of(7).objectIdentifier()).isEqualTo(ObjectIdentifier.of(ObjectType.DEVICE, 7));
        assertThatThrownBy(() -> DeviceIdentifier.of(-2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void openEnumerations() {
        assertThat(ObjectType.of(8)).isSameAs(ObjectType.DEVICE);
        assertThat(ObjectType.DEVICE.isKnown()).isTrue();
        assertThat(ObjectType.DEVICE.name()).isEqualTo("device");
        assertThat(ObjectType.DEVICE.toString()).isEqualTo("device(8)");
        ObjectType proprietary = ObjectType.of(200);
        assertThat(proprietary.isKnown()).isFalse();
        assertThat(proprietary.isProprietary()).isTrue();
        assertThat(proprietary.name()).isEqualTo("proprietary-200");
        assertThat(proprietary).isEqualTo(ObjectType.of(200)).hasSameHashCodeAs(ObjectType.of(200));
        assertThat(proprietary).isNotEqualTo(PropertyIdentifier.of(200));
        assertThatThrownBy(() -> ObjectType.of(1024)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ObjectType.of(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ObjectType.byName("analog-input")).contains(ObjectType.ANALOG_INPUT);
        assertThat(ObjectType.byName("nope")).isEmpty();
        assertThat(ObjectType.known()).isNotEmpty();
        assertThat(PropertyIdentifier.of(4_194_304L).isKnown()).isTrue(); // above 22 bits, registered
        assertThat(PropertyIdentifier.of(0xFFFF_FFF0L).isKnown()).isFalse();
        assertThat(ErrorCode.of(65000).name()).startsWith("proprietary-").endsWith("65000");
        assertThat(RejectReason.of(9)).isEqualTo(RejectReason.UNRECOGNIZED_SERVICE);
        assertThat(AbortReason.of(250).isProprietary()).isTrue();
    }

    @Test
    void priorityAndReferences() {
        assertThat(Priority.of(16)).isEqualTo(Priority.LOWEST);
        assertThatThrownBy(() -> Priority.of(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Priority.of(17)).isInstanceOf(IllegalArgumentException.class);
        PropertyReference r = PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 3);
        assertThat(r.arrayIndex()).hasValue(3);
        assertThat(r).isEqualTo(PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 3))
                .isNotEqualTo(PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY))
                .hasSameHashCodeAs(PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 3));
        assertThat(r.toString()).contains("[3]");
        assertThat(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE).arrayIndex()).isEmpty();
        assertThatThrownBy(() -> PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 0x1_0000_0000L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void segmentation() {
        assertThat(Segmentation.fromValue(0)).isEqualTo(Segmentation.BOTH);
        assertThat(Segmentation.fromValue(3)).isEqualTo(Segmentation.NONE);
        assertThat(Segmentation.fromValue(77)).isEqualTo(Segmentation.UNKNOWN);
        assertThat(Segmentation.BOTH.canTransmit()).isTrue();
        assertThat(Segmentation.TRANSMIT.canTransmit()).isTrue();
        assertThat(Segmentation.RECEIVE.canTransmit()).isFalse();
    }

    @Test
    void values() {
        // Unsigned holds the whole 64-bit unsigned range: -1 is 2^64 - 1.
        assertThat(new BACnetValue.Unsigned(-1).toString()).contains("18446744073709551615");
        assertThatThrownBy(() -> new BACnetValue.Date(1899, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BACnetValue.Time(24, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        BACnetValue.CharacterString ucs2 = BACnetValue.CharacterString.of(BACnetValue.CharacterString.UCS_2, "AB");
        assertThat(ucs2.encoded()).containsExactly(0, 0x41, 0, 0x42);
        assertThat(BACnetValue.CharacterString.fromEncoded(1, new byte[] {1}).text()).isNull();
        assertThat(BACnetValue.CharacterString.fromEncoded(1, new byte[] {1}).toString()).contains("1");
        assertThatThrownBy(() -> BACnetValue.CharacterString.of(1, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BACnetValue.CharacterString.fromEncoded(256, new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(BACnetValue.CharacterString.of("é")).isEqualTo(BACnetValue.CharacterString.of("é"))
                .isNotEqualTo(BACnetValue.CharacterString.of(BACnetValue.CharacterString.ISO_8859_1, "é"))
                .hasSameHashCodeAs(BACnetValue.CharacterString.of("é"));
        BACnetValue.Context ctx = new BACnetValue.Context(3, new byte[] {1});
        assertThat(ctx).isEqualTo(new BACnetValue.Context(3, new byte[] {1}))
                .isNotEqualTo(new BACnetValue.Context(4, new byte[] {1}))
                .hasSameHashCodeAs(new BACnetValue.Context(3, new byte[] {1}));
        assertThat(ctx.toString()).contains("3");
        assertThatThrownBy(() -> new BACnetValue.Context(255, new byte[0])).isInstanceOf(IllegalArgumentException.class);
        BACnetValue.BitString bits = new BACnetValue.BitString(true, false);
        assertThat(bits.get(0)).isTrue();
        assertThat(bits).isEqualTo(new BACnetValue.BitString(true, false)).hasSameHashCodeAs(
                new BACnetValue.BitString(true, false));
        assertThat(bits.toString()).contains("10");
        BACnetValue.OctetString os = new BACnetValue.OctetString(new byte[] {1, 2});
        assertThat(os.length()).isEqualTo(2);
        assertThat(os.toString()).contains("0102");
        assertThat(os).hasSameHashCodeAs(new BACnetValue.OctetString(new byte[] {1, 2}));
    }

    @Test
    void exceptionsCarryTheirDetails() {
        BACnetError e = new BACnetError(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY);
        BACnetErrorException ex = new BACnetErrorException(e, 12, null);
        assertThat(ex.firstFailedWrite()).isEmpty();
        assertThat(ex.getMessage()).contains("unknown-property");
        assertThat(new BACnetRejectException(RejectReason.OTHER).reason()).isEqualTo(RejectReason.OTHER);
        BACnetAbortException abort = new BACnetAbortException(AbortReason.OTHER, true);
        assertThat(abort.fromServer()).isTrue();
        assertThat(new BACnetTimeoutException("t", 3).attempts()).isEqualTo(3);
        assertThat(new BACnetDeviceNotFoundException(DeviceIdentifier.of(1)).device()).isEqualTo(DeviceIdentifier.of(1));
    }
}
