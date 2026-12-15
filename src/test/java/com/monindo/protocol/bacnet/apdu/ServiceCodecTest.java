package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.type.AuditOperationFlags;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuthTokenRequest;
import com.monindo.protocol.bacnet.type.COVReference;
import com.monindo.protocol.bacnet.type.COVSubscriptionSpecification;
import com.monindo.protocol.bacnet.type.ChannelValue;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.GroupChannelValue;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import com.monindo.protocol.bacnet.type.ListElementRequest;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.SubscribeCOVPropertyMultipleRequest;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.TextMessageClass;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Service parameters, byte for byte as a second implementation (BACpypes3) encodes the same values. */
class ServiceCodecTest {

    private static final ObjectIdentifier DEVICE = ObjectIdentifier.of(ObjectType.DEVICE, 1);
    private static final ObjectIdentifier AV2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);

    private static <T> void same(Datatype<T> type, T value, String hex) throws DecodeException {
        byte[] expected = HexFormat.of().parseHex(hex);
        assertThat(ServiceCodec.encode(type, value, 1476)).isEqualTo(expected);
        assertThat(ServiceCodec.decode(type, expected, DecodeLimits.DEFAULT)).isEqualTo(value);
    }

    private static BACnetValue.CharacterString text(String s) {
        return BACnetValue.CharacterString.of(s);
    }

    @Test
    @Requirement({"REQ-SVC-002", "REQ-SVC-003"})
    void textMessageAndPrivateTransfer() throws Exception {
        same(TextMessage.TYPE, new TextMessage(DEVICE, Optional.empty(), 0, text("hi")), "0c0200000129003b006869");
        same(TextMessage.TYPE, new TextMessage(DEVICE, Optional.of(new TextMessageClass.OfNumeric(3)), 1,
                text("fire")), "0c020000011e09031f29013d050066697265");
        same(PrivateTransfer.TYPE, new PrivateTransfer(999, 7, Optional.of(new BACnetValue.Unsigned(5))),
                "0a03e719072e21052f");
    }

    @Test
    @Requirement({"REQ-SVC-001", "REQ-SVC-004", "REQ-SVC-005"})
    void listElementLifeSafetyAndWriteGroup() throws Exception {
        same(LifeSafetyOperationRequest.TYPE, new LifeSafetyOperationRequest(4, text("op"), 1,
                Optional.of(ObjectIdentifier.of(ObjectType.LIFE_SAFETY_POINT, 3))), "09041b006f7029013c05400003");
        same(ListElementRequest.TYPE, new ListElementRequest(AV2, PropertyIdentifier.PRESENT_VALUE, Optional.of(2L),
                new BACnetValue.Unsigned(5)), "0c00800002195529023e21053f");
        same(WriteGroupRequest.TYPE, new WriteGroupRequest(23, 8, List.of(
                        new GroupChannelValue(268, new ChannelValue.OfReal(67f), Optional.empty()),
                        new GroupChannelValue(269, new ChannelValue.OfUnsigned(72), Optional.of(10L))),
                Optional.of(true)), "091719082e0a010c1e44428600001f0a010d1e21481f290a2f3901");
    }

    @Test
    @Requirement({"REQ-SVC-006", "REQ-SVC-008"})
    void multipleSubscriptionAndDeviceAssignment() throws Exception {
        same(SubscribeCOVPropertyMultipleRequest.TYPE, new SubscribeCOVPropertyMultipleRequest(18, Optional.of(true),
                Optional.of(120L), Optional.empty(), List.of(new COVSubscriptionSpecification(AV2, List.of(
                        new COVReference(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), Optional.of(1f),
                                true))))), "0912190129784e0c008000021e0e09550f1c3f80000029011f4f");
        same(WhoAmIRequest.TYPE, new WhoAmIRequest(999, text("m"), text("s1")), "2203e772006d73007331");
        same(YouAreRequest.TYPE, new YouAreRequest(999, text("m"), text("s1"),
                Optional.of(ObjectIdentifier.of(ObjectType.DEVICE, 77)),
                Optional.of(new BACnetValue.OctetString(new byte[] {0x2A}))), "2203e772006d73007331c40200004d612a");
    }

    @Test
    @Requirement({"REQ-SVC-007", "REQ-SVC-010"})
    void auditFlagsHaveSixtyFourBitsAndKeepVendorBits() throws Exception {
        AuditOperationFlags flags = new AuditOperationFlags(false, true, false, false, false, false, false, false,
                false, false, false, false, false, false, false, false, Set.of(40));
        BACnetValue.BitString bits = (BACnetValue.BitString) AuditOperationFlags.TYPE.encode(flags);
        assertThat(bits.length()).isEqualTo(64);
        assertThat(AuditOperationFlags.TYPE.decode(bits)).isEqualTo(flags);
        // a peer that sends only the named bits is understood
        assertThat(AuditOperationFlags.TYPE.decode(new BACnetValue.BitString(false, true)).otherBits()).isEmpty();
    }

    @Test
    @Requirement("REQ-SVC-007")
    void tokenRequestNeedsNoScope() throws Exception {
        same(AuthRequest.TYPE, new AuthRequest.OfTokenRequest(new AuthTokenRequest(1, List.of(2L), Optional.empty())),
                "0e09011e31021f0f");
    }

    private static final WriteGroupRequest GROUP = new WriteGroupRequest(23, 8, List.of(
            new GroupChannelValue(268, new ChannelValue.OfReal(67f), Optional.empty()),
            new GroupChannelValue(269, new ChannelValue.OfUnsigned(72), Optional.of(10L))), Optional.of(true));

    @Test
    @Requirement("REQ-SVC-011")
    void writeGroupInTheOtherLayoutsOfPeers() throws Exception {
        String tagged = "091719082e0a010c2e44428600002f0a010d190a2e21482f2f3901";
        String untagged = "091719082e0a010c44428600000a010d190a21482f3901";
        for (var layout : java.util.Map.of(WriteGroupLayout.PRIORITY_FIRST_TAGGED_VALUE, tagged,
                WriteGroupLayout.PRIORITY_FIRST_UNTAGGED_VALUE, untagged).entrySet()) {
            byte[] bytes = HexFormat.of().parseHex(layout.getValue());
            assertThat(HexFormat.of().formatHex(WriteGroupCodec.encode(GROUP, layout.getKey(), 100)))
                    .isEqualTo(layout.getValue());
            assertThat(WriteGroupCodec.decode(bytes, true, DecodeLimits.DEFAULT))
                    .isEqualTo(new WriteGroupCodec.Decoded(GROUP, layout.getKey()));
            assertThatThrownBy(() -> WriteGroupCodec.decode(bytes, false, DecodeLimits.DEFAULT))
                    .isInstanceOf(DecodeException.class)
                    .hasMessageContaining(layout.getKey().description())
                    .hasMessageContaining("acceptNonStandardWriteGroup");
        }
    }

    @Test
    @Requirement({"REQ-SVC-005", "REQ-SVC-011"})
    void writeGroupInTheStandardLayoutIsAcceptedEitherWay() throws Exception {
        byte[] standard = WriteGroupCodec.encode(GROUP, WriteGroupLayout.STANDARD, 100);
        assertThat(standard).isEqualTo(ServiceCodec.encode(WriteGroupRequest.TYPE, GROUP, 100));
        for (boolean accept : new boolean[] {false, true}) {
            assertThat(WriteGroupCodec.decode(standard, accept, DecodeLimits.DEFAULT))
                    .isEqualTo(new WriteGroupCodec.Decoded(GROUP, WriteGroupLayout.STANDARD));
        }
        // neither the standard layout nor one of the others
        assertThatThrownBy(() -> WriteGroupCodec.decode(HexFormat.of().parseHex("091719082e0a010c2f"), true,
                DecodeLimits.DEFAULT)).isInstanceOf(DecodeException.class);
        assertThatThrownBy(() -> WriteGroupCodec.decode(HexFormat.of().parseHex("0917"), true, DecodeLimits.DEFAULT))
                .isInstanceOf(DecodeException.class);
    }

    @Test
    @Requirement("REQ-SVC-002")
    void parametersOfTheWrongFormAreRejected() {
        assertThatThrownBy(() -> ServiceCodec.decode(TextMessage.TYPE, new byte[] {0x09, 0x01}, DecodeLimits.DEFAULT))
                .isInstanceOf(DecodeException.class);
        assertThatThrownBy(() -> ServiceCodec.decode(TextMessage.TYPE, new byte[] {0x0E}, DecodeLimits.DEFAULT))
                .isInstanceOf(DecodeException.class);
    }
}
