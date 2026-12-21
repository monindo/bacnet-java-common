package com.monindo.protocol.bacnet.snippets;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticListener;
import com.monindo.protocol.bacnet.ede.Ede;
import com.monindo.protocol.bacnet.ede.EdeCodeText;
import com.monindo.protocol.bacnet.ede.EdeDocument;
import com.monindo.protocol.bacnet.ede.EdeFormatException;
import com.monindo.protocol.bacnet.ede.EdeHeader;
import com.monindo.protocol.bacnet.ede.EdePoint;
import com.monindo.protocol.bacnet.ede.EdeReadOptions;
import com.monindo.protocol.bacnet.ede.EdeSet;
import com.monindo.protocol.bacnet.ede.EdeStateText;
import com.monindo.protocol.bacnet.ede.EdeWriteOptions;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonFormatException;
import com.monindo.protocol.bacnet.json.JsonLimits;
import com.monindo.protocol.bacnet.link.InMemoryNetwork;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.node.ForeignDevice;
import com.monindo.protocol.bacnet.node.NodeLimits;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DateTime;
import com.monindo.protocol.bacnet.type.TimeValue;
import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The code examples of the Javadoc. The Javadoc shows the regions between {@code @start} and {@code @end}; the
 * assertions after a region check what its comments say. A method without {@code @Test} only has to compile.
 * DocsConsistencyTest checks that each example of the Javadoc names a region of this class, and that an inline copy
 * in module-info.java is the same as its region.
 */
class JavadocSnippetsTest {

    @Test
    void objectIdentifier() {
        // @start region=object-identifier
        DeviceIdentifier device = DeviceIdentifier.of(1001);
        ObjectIdentifier sensor = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3);
        PropertyReference value = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
        PropertyReference slot8 = PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 8);  // one element
        PropertyReference size = PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 0);   // the number of elements
        // @end
        assertThat(device.objectIdentifier()).isEqualTo(ObjectIdentifier.of(ObjectType.DEVICE, 1001));
        assertThat(sensor.toString()).isEqualTo("analog-input,3");
        assertThat(value.arrayIndex()).isEmpty();
        assertThat(slot8.arrayIndex()).hasValue(8);
        assertThat(size.arrayIndex()).hasValue(0);
    }

    // @start region=describe-value
    static String describe(BACnetValue value) {
        return switch (value) {
            case BACnetValue.Real real -> "real " + real.value();
            case BACnetValue.Enumerated number -> "enumerated " + Long.toUnsignedString(number.value());
            case BACnetValue.CharacterString text when text.text() != null -> '"' + text.text() + '"';
            case BACnetValue.Null nothing -> "null";
            case BACnetValue.ValueList list -> list.values().size() + " values";
            default -> value.toString();
        };
    }
    // @end

    @Test
    void describeValue() {
        assertThat(describe(new BACnetValue.Real(21.5f))).isEqualTo("real 21.5");
        assertThat(describe(new BACnetValue.Enumerated(-1))).isEqualTo("enumerated 18446744073709551615");
        assertThat(describe(BACnetValue.CharacterString.of("AHU 1"))).isEqualTo("\"AHU 1\"");
        assertThat(describe(BACnetValue.CharacterString.fromEncoded(2, new byte[] {1, 2})))
                .isEqualTo("CharacterString[charset 2, 2 octets]");
        assertThat(describe(BACnetValue.Null.INSTANCE)).isEqualTo("null");
        assertThat(describe(new BACnetValue.ValueList(List.of(BACnetValue.Null.INSTANCE)))).isEqualTo("1 values");
    }

    // @start region=explain-failure
    static String explain(Throwable failure) {
        // join() wraps the failure of a stage in a CompletionException.
        Throwable cause = failure instanceof CompletionException wrapped ? wrapped.getCause() : failure;
        return switch (cause) {
            case BACnetErrorException refused -> "refused: " + refused.error();
            case BACnetRejectException rejected -> "not understood: " + rejected.reason().name();
            case BACnetTimeoutException timeout -> "no answer; the device can have done the request";
            case BACnetDeviceNotFoundException absent -> "no device " + absent.device().instance();
            case BACnetOverloadException full -> "too many requests; nothing was sent";
            case BACnetException other -> "failed: " + other.getMessage();
            default -> "not a BACnet failure: " + cause;
        };
    }
    // @end

    @Test
    void explainFailure() {
        BACnetError error = new BACnetError(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY);
        assertThat(explain(new CompletionException(new BACnetErrorException(error, 12, null))))
                .isEqualTo("refused: property/unknown-property");
        assertThat(explain(new BACnetRejectException(RejectReason.UNRECOGNIZED_SERVICE)))
                .isEqualTo("not understood: unrecognized-service");
        assertThat(explain(new BACnetTimeoutException("t", 4))).startsWith("no answer");
        assertThat(explain(new BACnetDeviceNotFoundException(DeviceIdentifier.of(7)))).isEqualTo("no device 7");
        assertThat(explain(new BACnetOverloadException("o"))).startsWith("too many requests");
        assertThat(explain(new BACnetProtocolException("bad answer"))).isEqualTo("failed: bad answer");
        assertThat(explain(new IllegalStateException("x"))).startsWith("not a BACnet failure");
    }

    @Test
    void enrollmentFilter() {
        // @start region=enrollment-filter
        EnrollmentFilter filter = EnrollmentFilter.all()
                .withAcknowledgment(EnrollmentFilter.Acknowledgment.NOT_ACKED)
                .withEventState(EnrollmentFilter.EventStateFilter.ACTIVE)
                .withPriority(new EnrollmentFilter.PriorityRange(0, 63));  // the urgent notifications
        // @end
        assertThat(filter.acknowledgment()).isEqualTo(EnrollmentFilter.Acknowledgment.NOT_ACKED);
        assertThat(filter.eventState()).isEqualTo(EnrollmentFilter.EventStateFilter.ACTIVE);
        assertThat(filter.priority()).isEqualTo(new EnrollmentFilter.PriorityRange(0, 63));
        assertThat(filter.optionalRecipient()).isEmpty();
    }

    @Test
    void addresses() throws IOException {
        // @start region=addresses
        BACnetAddress local = BACnetAddress.ip(InetAddress.getByName("192.0.2.20"), BACnetAddress.DEFAULT_PORT);
        // The device with MAC 0x05 on network 100, behind the router at 192.0.2.1: an MS/TP device, for example.
        BACnetAddress remote = BACnetAddress.remote(new InetSocketAddress("192.0.2.1", 47808), 100, new byte[] {0x05});
        // @end
        assertThat(local.isRemote()).isFalse();
        assertThat(local.toString()).isEqualTo("192.0.2.20:47808");
        assertThat(remote.isRemote()).isTrue();
        assertThat(remote.socketAddress()).isEqualTo(new InetSocketAddress("192.0.2.1", 47808));
        assertThat(remote.toString()).isEqualTo("192.0.2.1:47808/net 100/mac 05");
    }

    @Test
    void secureConnect() {
        // @start region=secure-connect
        UUID deviceUuid = UUID.fromString("8f1c2a64-1f0e-4a57-9e39-3b1f4c2d7e10");  // made once, then stored
        SecureConnect settings = SecureConnect.builder(URI.create("wss://hub.example.com:443/bacnet"), deviceUuid)
                .failoverHub(URI.create("wss://hub2.example.com:443/bacnet"))
                .credentials(Path.of("device.pem"), Path.of("device-key.pem"), List.of(Path.of("ca.pem")))
                .build();
        // @end
        assertThat(settings.heartbeat()).isEqualTo(Duration.ofSeconds(60));
        assertThat(settings.vmac()).isNull();
        assertThat(settings.directConnectInitiate()).isFalse();
    }

    @Test
    void node() throws IOException {
        // @start region=node
        BACnetNode node = BACnetNode.builder()
                .bindAddress(InetAddress.getByName("192.0.2.20"))  // no default: choose the interface
                .device(260001, "Gateway")
                .vendor(999, "Example vendor")                     // your Vendor_Identifier
                .build();
        // Give the node to BACnetClient.builder().node(node) and to BACnetServer.builder().node(node).
        // @end
        try (node) {
            assertThat(node.device()).contains(DeviceIdentifier.of(260001));
            assertThat(node.isRunning()).isFalse();
        }
    }

    @Test
    void nodeLimits() {
        // @start region=node-limits
        NodeLimits limits = NodeLimits.builder()
                .maxApduLengthAccepted(480)  // accept answers of at most 480 octets
                .maxInFlightPerDevice(2)     // a slow device: at most 2 requests at a time
                .build();
        // @end
        assertThat(limits.maxApduLengthAccepted()).isEqualTo(480);
        assertThat(limits.maxInFlightPerDevice()).isEqualTo(2);
        assertThat(limits.maxSegmentsAccepted()).isEqualTo(NodeLimits.defaults().maxSegmentsAccepted());
    }

    @Test
    void virtualNetwork() throws IOException {
        // @start region=virtual-network
        try (VirtualNetwork network = VirtualNetwork.builder(2001).build();
             BACnetNode router = BACnetNode.builder()
                     .bindAddress(InetAddress.getByName("192.0.2.20"))
                     .networkNumber(100)        // the number of the real network
                     .routeTo(network)
                     .build();
             BACnetNode pump = BACnetNode.builder()
                     .virtualNetwork(network)   // the MAC address is the device instance
                     .device(5001, "Pump 1")
                     .vendor(999, "Example vendor")
                     .build()) {
            // Give each virtual node to its own BACnetServer. Then start the router node and the servers.
        }
        // @end
        // The settings agree: build() throws IllegalStateException when they do not.
    }

    @Test
    void bbmd() {
        // @start region=bbmd
        BbmdSettings bbmd = BbmdSettings.builder()
                .entry(BroadcastDistributionEntry.unicast(new InetSocketAddress("192.0.2.20", 47808)))     // this BBMD
                .entry(BroadcastDistributionEntry.unicast(new InetSocketAddress("198.51.100.20", 47808)))  // the other
                .acceptForeignDevices(16)
                .build();
        // Then: BACnetNode.builder().bindAddress(InetAddress.getByName("192.0.2.20")).bbmd(bbmd)
        // @end
        assertThat(bbmd.distributionTable()).hasSize(2).allMatch(BroadcastDistributionEntry::isUnicast);
        assertThat(bbmd.maxForeignDevices()).isEqualTo(16);
        assertThat(bbmd.remoteDeletion()).isFalse();
    }

    @Test
    void foreignDevice() throws IOException {
        // @start region=foreign-device
        ForeignDevice registration = new ForeignDevice(new InetSocketAddress("198.51.100.20", 47808),
                Duration.ofMinutes(10));  // the node renews it every 5 minutes
        BACnetNode node = BACnetNode.builder()
                .bindAddress(InetAddress.getByName("192.0.2.77"))
                .foreignDevice(registration)
                .build();
        // @end
        try (node) {
            assertThat(registration.timeToLive()).isEqualTo(Duration.ofSeconds(600));
        }
    }

    @Test
    void json() throws JsonFormatException {
        // @start region=json
        DateTime start = new DateTime(new BACnetValue.Date(2026, 12, 18, 5), new BACnetValue.Time(8, 30, 0, 0));
        String json = BACnetJson.write(DateTime.TYPE, start);
        DateTime copy = BACnetJson.read(DateTime.TYPE, json, JsonLimits.DEFAULT);
        // @end
        assertThat(copy).isEqualTo(start);
        assertThat(json).contains("\"date\"", "\"time\"");
    }

    // @start region=ede
    static List<ObjectIdentifier> analogInputs(Path file) throws IOException, EdeFormatException {
        try (InputStream in = Files.newInputStream(file)) {
            EdeDocument document = Ede.read(in, EdeReadOptions.of(StandardCharsets.UTF_8));
            System.Logger log = System.getLogger("ede");
            document.warnings().forEach(warning -> log.log(System.Logger.Level.WARNING, warning::toString));
            return document.points().stream()
                    .map(EdePoint::object)
                    .filter(object -> object.type().equals(ObjectType.ANALOG_INPUT))
                    .toList();
        }
    }
    // @end

    @Test
    void ede(@TempDir Path dir) throws IOException, EdeFormatException {
        Path file = dir.resolve("Plant_EDE.csv");
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            Ede.write(buildingA(), out);
        }
        assertThat(analogInputs(file)).containsExactly(ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3));
    }

    @Test
    void edeSet(@TempDir Path dir) throws IOException, EdeFormatException {
        // @start region=ede-set
        EdePoint fan = EdePoint.builder(1001, ObjectIdentifier.of(ObjectType.BINARY_OUTPUT, 1))
                .keyName("AHU1.Fan")
                .objectName("Supply fan")
                .settable(true)
                .stateTextReference(1)
                .build();
        EdeDocument document = new EdeDocument(new EdeHeader("Building A", "1", "2026-12-18", "Operator"),
                List.of(fan));
        EdeSet set = EdeSet.of(document, List.of(new EdeStateText(1, List.of("Off", "On"))));
        Ede.writeSet(set, dir, "BuildingA", EdeWriteOptions.DEFAULT);

        EdeSet copy = Ede.readSet(dir, "BuildingA", EdeReadOptions.of(StandardCharsets.UTF_8));
        List<String> texts = copy.stateTexts(copy.document().points().get(0)).orElseThrow(); // [Off, On]
        // @end
        assertThat(copy).isEqualTo(set);
        assertThat(texts).containsExactly("Off", "On");
        assertThat(copy.objectTypes()).containsExactly(new EdeCodeText(4, "binary-output"));
    }

    private static EdeDocument buildingA() {
        return new EdeDocument(new EdeHeader("Building A", "1", "2026-12-18", "Operator"),
                List.of(point(ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3)),
                        point(ObjectIdentifier.of(ObjectType.BINARY_OUTPUT, 1))));
    }

    private static EdePoint point(ObjectIdentifier object) {
        return EdePoint.builder(1001, object).keyName("AHU1." + object.instance())
                .objectName("Point " + object.instance()).build();
    }

    @Test
    void inMemoryNetwork() {
        // @start region=in-memory-network
        try (InMemoryNetwork network = new InMemoryNetwork();
             BACnetNode a = BACnetNode.builder().dataLink(network.link(new byte[] {1}))
                     .device(1001, "A").vendor(999, "Example vendor").build();
             BACnetNode b = BACnetNode.builder().dataLink(network.link(new byte[] {2}))
                     .device(1002, "B").vendor(999, "Example vendor").build()) {
            // Give node a to a client and node b to a server: they talk without sockets.
        }
        // @end
        // The two links have different MAC addresses: link() throws IllegalArgumentException when they do not.
    }

    @Test
    void listener() {
        List<String> audit = Collections.synchronizedList(new ArrayList<>());
        // @start region=listener
        DiagnosticListener listener = event -> {
            if (event.kind().securityRelevant()) {
                audit.add(event.time() + " " + event.kind() + " "
                        + event.optionalPeer().map(Object::toString).orElse("-") + ": " + event.detail());
            }
        };
        // @end
        Instant now = Instant.parse("2026-12-18T08:30:00Z");
        listener.onEvent(new DiagnosticEvent(now, DiagnosticEvent.Kind.WRITE_DENIED, null, "write refused"));
        listener.onEvent(new DiagnosticEvent(now, DiagnosticEvent.Kind.STATE_CHANGED, null, "started"));
        assertThat(audit).containsExactly("2026-12-18T08:30:00Z WRITE_DENIED -: write refused");
    }

    // @start region=datatype
    static String firstEntry(BACnetValue weeklySchedule) throws BACnetProtocolException {
        // Weekly_Schedule is an array of 7 daily schedules, Monday first.
        Datatype<List<DailySchedule>> type = Datatypes.listOf(DailySchedule.TYPE);
        List<DailySchedule> week = type.decode(weeklySchedule);
        TimeValue first = week.get(0).daySchedule().get(0);
        return first.time().hour() + ":" + first.time().minute() + " -> " + first.value();
    }
    // @end

    @Test
    void datatype() throws BACnetProtocolException {
        DailySchedule monday = new DailySchedule(List.of(
                new TimeValue(new BACnetValue.Time(7, 30, 0, 0), new BACnetValue.Real(21f)),
                new TimeValue(new BACnetValue.Time(18, 0, 0, 0), BACnetValue.Null.INSTANCE)));
        DailySchedule empty = new DailySchedule(List.of());
        BACnetValue week = Datatypes.listOf(DailySchedule.TYPE)
                .encode(List.of(monday, empty, empty, empty, empty, empty, empty));
        assertThat(firstEntry(week)).isEqualTo("7:30 -> Real[value=21.0]");
    }
}
