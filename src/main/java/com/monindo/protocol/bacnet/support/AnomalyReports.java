package com.monindo.protocol.bacnet.support;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.Bvlc6;
import com.monindo.protocol.bacnet.transport.Bvlc6Codec;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.lang.module.ModuleDescriptor;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Anomaly reports: with {@code anomalyReports(true)}, a frame that the library drops as malformed is logged as one
 * line, on the {@link System.Logger} {@value #LOGGER}: a sentence that asks the user to open an issue, then a JSON
 * report ({@value #SCHEMA}) that holds the redacted frame. The library sends nothing anywhere: the user decides.
 *
 * <p>Bounds: one full report per signature and vendor, again at most once an hour with the count of occurrences; at
 * most {@value #MAX_SIGNATURES} signatures; at most {@value #REPORTS_PER_MINUTE} reports a minute. The frame is copied
 * and redacted on the calling thread ({@link FrameRedaction}), so no secret leaves it; the JSON is built and logged on
 * the callback executor. Not exported: shared by the client and the server.
 */
public final class AnomalyReports {

    /** The logger of the reports. */
    public static final String LOGGER = "com.monindo.protocol.bacnet.anomaly";
    /** The format of a report. */
    public static final String SCHEMA = "bacnet-anomaly/1";
    /** The issue trackers. */
    public static final String TRACKER = "https://github.com/monindo/";

    static final int MAX_SIGNATURES = 256;
    static final int REPORTS_PER_MINUTE = 10;
    static final long REPEAT_NANOS = TimeUnit.HOURS.toNanos(1);
    private static final long MINUTE_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final int MAX_TEXT = 64;
    private static final int MAX_STACK = 16;
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z.+-]{1,40}");
    private static final Pattern UNKNOWN_SERVICE = Pattern.compile("(un)?confirmed-[0-9]+");

    /**
     * What the library knows of the peer device: from its I-Am, or from Device properties the application read.
     * Unknown numbers are -1, unknown texts {@code null}.
     */
    public record PeerIdentity(int deviceInstance, int vendorId, int maxApduAccepted, String segmentation,
                               int protocolRevision, String vendorName, String modelName, String firmwareRevision,
                               String applicationSoftwareVersion) {
    }

    private static final class Seen {
        String id;
        long loggedAt;
        long occurrences;
    }

    private final Executor executor;
    private final Consumer<String> sink;
    private final Map<String, Object> settings;
    private final LongSupplier clock;
    private final Map<String, String> libraries = new ConcurrentHashMap<>();
    private final Map<String, Seen> seen = new LinkedHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private volatile Function<BACnetAddress, PeerIdentity> identities = peer -> null;
    private long windowStart;
    private int inWindow;

    /**
     * @param executor where the reports are built and logged (wrapped in a {@link SerialLane})
     * @param sink     receives each line; {@link #systemLogger()} in production
     * @param settings settings of the node that change decoding, for the report
     */
    public AnomalyReports(Executor executor, Consumer<String> sink, Map<String, Object> settings, LongSupplier clock) {
        this.executor = new SerialLane(executor);
        this.sink = Objects.requireNonNull(sink, "sink");
        this.settings = new TreeMap<>(settings);
        this.clock = clock;
        this.windowStart = clock.getAsLong();
        libraries.put("bacnet-common", version(AnomalyReports.class));
    }

    /** Logs each line at WARNING on {@value #LOGGER}. */
    public static Consumer<String> systemLogger() {
        System.Logger log = System.getLogger(LOGGER);
        return line -> log.log(System.Logger.Level.WARNING, line);
    }

    /** Adds the version of a library that uses this node ({@code bacnet-client}, {@code bacnet-server}). */
    public void library(String artifact, Class<?> anyClass) {
        libraries.put(artifact, version(anyClass));
    }

    /** Where the identity of a peer comes from. Called on the receive thread: must be quick and never block. */
    public void identities(Function<BACnetAddress, PeerIdentity> resolver) {
        this.identities = Objects.requireNonNull(resolver, "resolver");
    }

    /**
     * Reports an anomaly in the frame {@code data[0, length)}, if the bounds allow it. The frame is copied and
     * redacted before this call returns; the caller keeps and clears its own array.
     *
     * @param role       {@code client}, {@code server} or {@code node}
     * @param detail     the detail of the diagnostic event: fixed text, no octet of the peer
     * @param unexpected the unchecked exception that escaped a decoder, or {@code null}
     * @param dataLink   {@code bip}, {@code bip6}, {@code sc} or {@code application}
     * @return {@code detail}, followed by {@code (report <id>)} when a report of this anomaly is logged
     */
    public String report(Kind kind, String role, BACnetAddress peer, String detail, RuntimeException unexpected,
                         byte[] data, int length, FrameRedaction.Layer layer, String dataLink) {
        if (data == null || length <= 0 || length > data.length || layer == FrameRedaction.Layer.SERVICE) {
            return detail; // parameters alone: reportParameters
        }
        return submit(kind, role, peer, detail, unexpected, dataLink, layer, null,
                pseudonyms -> FrameRedaction.redact(data, length, layer, pseudonyms));
    }

    /**
     * Reports an anomaly in the parameters of one service, decoded after the frame was gone (an answer decoded on
     * the callback executor, a request decoded by a worker). Same bounds and copy as {@link #report}.
     *
     * @param pdu     the type of the PDU that carried the parameters
     * @param service its service choice: a service of the registry, or nothing is reported
     */
    public String reportParameters(Kind kind, String role, BACnetAddress peer, String detail,
                                   RuntimeException unexpected, FrameRedaction.ServicePdu pdu, int service,
                                   byte[] parameters, String dataLink) {
        String name = pdu == FrameRedaction.ServicePdu.UNCONFIRMED_REQUEST ? ServiceChoice.unconfirmedName(service)
                : ServiceChoice.confirmedName(service);
        if (parameters == null || parameters.length == 0 || UNKNOWN_SERVICE.matcher(name).matches()) {
            return detail;
        }
        Stage given = new Stage(transaction(kind) ? "transaction" : "service", pdu.label(), name);
        return submit(kind, role, peer, detail, unexpected, dataLink, FrameRedaction.Layer.SERVICE, given,
                pseudonyms -> FrameRedaction.redactParameters(parameters, parameters.length, pdu, service,
                        pseudonyms));
    }

    /** Whether the anomaly is in the exchange rather than in the frame. */
    private static boolean transaction(Kind kind) {
        return kind == Kind.SERVICE_MISMATCH || kind == Kind.SEGMENTATION_FAILURE;
    }

    private String submit(Kind kind, String role, BACnetAddress peer, String detail, RuntimeException unexpected,
                          String dataLink, FrameRedaction.Layer layer, Stage given,
                          Function<FrameRedaction.Pseudonyms, FrameRedaction.Redacted> redaction) {
        PeerIdentity identity = peer == null ? null : identities.apply(peer);
        String key = kind + "|" + DIGITS.matcher(String.valueOf(detail)).replaceAll("#") + "|"
                + (identity == null || identity.vendorId() < 0 ? "-" : identity.vendorId());
        String id;
        long occurrences;
        long now = clock.getAsLong();
        synchronized (seen) {
            Seen s = seen.get(key);
            if (s != null) {
                s.occurrences++;
                if (now - s.loggedAt < REPEAT_NANOS) {
                    return withId(detail, s.id);
                }
            } else if (seen.size() >= MAX_SIGNATURES) {
                return detail;
            }
            if (!budget(now)) {
                return s == null ? detail : withId(detail, s.id);
            }
            if (s == null) {
                s = new Seen();
                s.occurrences = 1;
                seen.put(key, s);
            }
            s.id = String.format("%08x", random.nextInt());
            s.loggedAt = now;
            id = s.id;
            occurrences = s.occurrences;
        }
        FrameRedaction.Pseudonyms pseudonyms = new FrameRedaction.Pseudonyms();
        String peerAddress = peer == null ? null : pseudonyms.address(peer);
        FrameRedaction.Redacted redacted = redaction.apply(pseudonyms);
        Report r = new Report(id, kind, role, dataLink, Diagnostics.sanitize(detail), unexpected == null
                ? List.of() : stack(unexpected), peerAddress, identity, layer, given, redacted, occurrences,
                Instant.now().truncatedTo(ChronoUnit.SECONDS));
        try {
            executor.execute(() -> sink.accept(line(r)));
        } catch (RejectedExecutionException e) {
            return detail;
        }
        return withId(detail, id);
    }

    /** The detail with the report id, within the bound of a diagnostic event detail. */
    private static String withId(String detail, String id) {
        String suffix = " (report " + id + ")";
        String d = Diagnostics.sanitize(detail);
        int room = Diagnostics.MAX_DETAIL - suffix.length();
        return (d.length() > room ? d.substring(0, room) : d) + suffix;
    }

    /** At most {@value #REPORTS_PER_MINUTE} reports in a minute. Called holding the lock. */
    private boolean budget(long now) {
        if (now - windowStart >= MINUTE_NANOS) {
            windowStart = now;
            inWindow = 0;
        }
        if (inWindow >= REPORTS_PER_MINUTE) {
            return false;
        }
        inWindow++;
        return true;
    }

    /** The library frames of an unchecked exception: class, method and line; nothing from its message. */
    private static List<String> stack(RuntimeException e) {
        List<String> lines = new ArrayList<>();
        for (StackTraceElement f : e.getStackTrace()) {
            String line = f.getClassName() + "." + f.getMethodName() + ":" + f.getLineNumber();
            if (f.getClassName().startsWith("com.monindo.") && line.length() <= 200 && lines.size() < MAX_STACK) {
                lines.add(line);
            }
        }
        return lines;
    }

    // ---- the report ---------------------------------------------------------------------------------------------

    private record Report(String id, Kind kind, String role, String dataLink, String message, List<String> stack,
                          String peer, PeerIdentity identity, FrameRedaction.Layer layer, Stage given,
                          FrameRedaction.Redacted frame, long occurrences, Instant time) {

        boolean security() {
            return !stack.isEmpty();
        }
    }

    /** Where decoding of the redacted frame stops, with the PDU type and the service when the APDU decodes. */
    private record Stage(String stage, String pduType, String service) {
    }

    private static Stage stage(Kind kind, FrameRedaction.Layer layer, byte[] octets) {
        Stage s = decodedStage(layer, octets);
        boolean decoded = s.stage().equals("service") || s.pduType() != null;
        return transaction(kind) && decoded ? new Stage("transaction", s.pduType(), s.service()) : s;
    }

    private static Stage decodedStage(FrameRedaction.Layer layer, byte[] octets) {
        String stage = "bvlc";
        try {
            int offset = 0;
            int length = octets.length;
            if (layer == FrameRedaction.Layer.BVLC) {
                Bvlc b = BvlcCodec.decode(octets, octets.length);
                if (!b.carriesNpdu()) {
                    return new Stage("bvlc", null, null);
                }
                offset = b.npduOffset();
                length = b.npduLength();
            } else if (layer == FrameRedaction.Layer.BVLC6) {
                Bvlc6 b = Bvlc6Codec.decode(octets, octets.length);
                if (!b.carriesNpdu()) {
                    return new Stage("bvlc", null, null);
                }
                offset = b.npduOffset();
                length = b.npduLength();
            }
            ByteReader r = new ByteReader(octets, offset, length);
            if (layer != FrameRedaction.Layer.APDU) {
                stage = "npdu";
                Npdu npdu = NpduCodec.decode(r);
                if (npdu.isNetworkMessage()) {
                    return new Stage("npdu", null, null);
                }
            }
            stage = "apdu";
            Apdu apdu = ApduCodec.decode(r);
            return switch (apdu) {
                case Apdu.ConfirmedRequest c ->
                        new Stage("service", "confirmed-request", ServiceChoice.confirmedName(c.serviceChoice()));
                case Apdu.UnconfirmedRequest u ->
                        new Stage("service", "unconfirmed-request", ServiceChoice.unconfirmedName(u.serviceChoice()));
                case Apdu.ComplexAck a ->
                        new Stage("service", "complex-ack", ServiceChoice.confirmedName(a.serviceChoice()));
                case Apdu.Error e -> new Stage("service", "error", ServiceChoice.confirmedName(e.serviceChoice()));
                case Apdu.SimpleAck a -> new Stage("apdu", "simple-ack", ServiceChoice.confirmedName(a.serviceChoice()));
                case Apdu.SegmentAck a -> new Stage("apdu", "segment-ack", null);
                case Apdu.Reject j -> new Stage("apdu", "reject", null);
                case Apdu.Abort a -> new Stage("apdu", "abort", null);
            };
        } catch (DecodeException | RuntimeException e) {
            return new Stage(stage, null, null);
        }
    }

    private String line(Report r) {
        Stage stage = r.given() != null ? r.given() : stage(r.kind(), r.layer(), r.frame().octets());
        String what = stage.service() != null ? stage.service() : stage.pduType() != null ? stage.pduType() : "-";
        String hashed = r.kind() + "|" + stage.stage() + "|" + stage.pduType() + "|" + stage.service() + "|"
                + DIGITS.matcher(r.message()).replaceAll("#");
        String signature = stage.stage() + "/" + r.kind() + "/" + what + "/"
                + sha256(hashed.getBytes(StandardCharsets.UTF_8)).substring(0, 4);
        String json = json(r, stage, signature);
        String repository = switch (r.role()) {
            case "client" -> "bacnet-java-client";
            case "server" -> "bacnet-java-server";
            default -> "bacnet-java-common";
        };
        if (r.security()) {
            return "BACnet anomaly report " + r.id() + " (" + r.kind() + "): possible security issue in the library."
                    + " Do not open a public issue: send this whole line privately, as "
                    + TRACKER + repository + "/security/policy says. " + json;
        }
        return "BACnet anomaly report " + r.id() + " (" + r.kind() + "). Please report it: open " + TRACKER
                + repository + "/issues/new?template=protocol-anomaly.yml&title="
                + URLEncoder.encode("Protocol anomaly " + signature, StandardCharsets.UTF_8)
                + " and paste this whole line (passwords, texts and addresses are removed). " + json;
    }

    private String json(Report r, Stage stage, String signature) {
        Json j = new Json();
        j.open();
        j.field("schema", SCHEMA);
        j.field("id", r.id());
        j.field("signature", signature);
        j.field("security", r.security());
        j.field("time", r.time().toString());
        j.name("library").open();
        new TreeMap<>(libraries).forEach(j::field);
        j.close();
        j.field("java", Runtime.version().toString());
        String os = System.getProperty("os.name", "unknown");
        j.field("os", os.length() <= 40 ? os : os.substring(0, 40));
        j.field("role", r.role());
        j.field("dataLink", r.dataLink());
        if (!settings.isEmpty()) {
            j.name("settings").open();
            settings.forEach(j::field);
            j.close();
        }
        j.name("event").open();
        j.field("kind", r.kind().name());
        j.field("stage", stage.stage());
        j.field("frame", 0);
        j.field("message", r.message());
        if (stage.pduType() != null) {
            j.field("pduType", stage.pduType());
        }
        if (stage.service() != null) {
            j.field("service", stage.service());
        }
        if (!r.stack().isEmpty()) {
            String top = r.stack().get(0);
            String site = top.substring(top.lastIndexOf('.', top.lastIndexOf('.') - 1) + 1, top.lastIndexOf(':'));
            j.field("site", site.length() <= 120 ? site : site.substring(0, 120));
            j.name("stack").array();
            r.stack().forEach(j::value);
            j.closeArray();
        }
        j.close();
        if (r.peer() != null || r.identity() != null) {
            j.name("peer").open();
            if (r.peer() != null) {
                j.field("address", r.peer());
            }
            PeerIdentity i = r.identity();
            if (i != null) {
                number(j, "deviceInstance", i.deviceInstance());
                number(j, "vendorId", i.vendorId());
                number(j, "maxApduAccepted", i.maxApduAccepted());
                text(j, "segmentation", i.segmentation());
                number(j, "protocolRevision", i.protocolRevision());
                text(j, "vendorName", i.vendorName());
                text(j, "modelName", i.modelName());
                text(j, "firmwareRevision", i.firmwareRevision());
                text(j, "applicationSoftwareVersion", i.applicationSoftwareVersion());
            }
            j.close();
        }
        byte[] octets = r.frame().octets();
        j.name("frames").array();
        j.open();
        j.field("dir", "in");
        j.field("t", 0);
        j.field("layer", r.layer().label());
        j.field("hex", HexFormat.of().formatHex(octets));
        j.field("sha256", sha256(octets));
        j.name("redacted").array();
        for (FrameRedaction.Redaction x : r.frame().redactions()) {
            j.open();
            j.field("offset", x.offset());
            j.field("length", x.length());
            j.field("why", x.why());
            j.close();
        }
        j.closeArray();
        j.close();
        j.closeArray();
        j.field("occurrences", r.occurrences());
        j.close();
        return j.toString();
    }

    private static void number(Json j, String name, int value) {
        if (value >= 0) {
            j.field(name, value);
        }
    }

    /** A text from the peer: printable characters only, at most {@value #MAX_TEXT}. */
    private static void text(Json j, String name, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length() && sb.length() < MAX_TEXT; i++) {
            char c = value.charAt(i);
            int type = Character.getType(c);
            boolean hidden = type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
            sb.append(hidden ? '?' : c);
        }
        j.field(name, sb.toString());
    }

    /**
     * The version of the module or of the jar that holds a class.
     *
     * @param c a class of the library
     * @return the version, or {@code unknown} when neither the module nor the jar gives one
     */
    public static String version(Class<?> c) {
        ModuleDescriptor d = c.getModule().getDescriptor();
        String v = d != null && d.version().isPresent() ? d.version().get().toString() : null;
        if (v == null) {
            v = c.getPackage() != null ? c.getPackage().getImplementationVersion() : null;
        }
        return v != null && VERSION.matcher(v).matches() ? v : "unknown";
    }

    private static String sha256(byte[] octets) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(octets));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }

    /** A compact JSON writer for the report: the library writes every name, and escapes every string. */
    private static final class Json {

        private final StringBuilder sb = new StringBuilder(4096);
        private boolean first = true;

        void open() {
            comma();
            sb.append('{');
            first = true;
        }

        void close() {
            sb.append('}');
            first = false;
        }

        void array() {
            comma();
            sb.append('[');
            first = true;
        }

        void closeArray() {
            sb.append(']');
            first = false;
        }

        Json name(String name) {
            comma();
            string(name);
            sb.append(':');
            first = true; // the value follows without a comma
            return this;
        }

        void field(String name, Object value) {
            name(name);
            value(value);
        }

        void value(Object value) {
            comma();
            if (value instanceof String s) {
                string(s);
            } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
                sb.append(value);
            } else {
                string(String.valueOf(value));
            }
            first = false;
        }

        private void comma() {
            if (!first) {
                sb.append(',');
            }
            first = false;
        }

        private void string(String s) {
            sb.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"' || c == '\\') {
                    sb.append('\\').append(c);
                } else if (c < 0x20 || c > 0x7E) {
                    sb.append(String.format("\\u%04x", (int) c));
                } else {
                    sb.append(c);
                }
            }
            sb.append('"');
        }

        @Override
        public String toString() {
            return sb.toString();
        }
    }
}
