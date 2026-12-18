package com.monindo.protocol.bacnet.support;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Removes what an anomaly report must not show from a copy of a frame, before the copy leaves the receive thread:
 * passwords, key material, the contents of character strings and octet strings, and addresses. Every change keeps
 * the length, so the redacted frame keeps its structure and decodes as far as the original did, unless the anomaly is
 * inside a redacted value.
 *
 * <p>The walk is lenient: it never throws and stops where the frame stops making sense. Where a secret can follow the
 * point at which it stops (DeviceCommunicationControl, ReinitializeDevice), the rest of the frame is redacted.
 * Addresses become documentation addresses (192.0.2.x, 2001:db8::x), the same original giving the same replacement
 * within one report; ports are kept. Not exported: shared by the client and the server.
 */
public final class FrameRedaction {

    /**
     * Where a frame starts: a BACnet/IP BVLC, a BACnet/IPv6 BVLC, an NPDU, an APDU, or the parameters of one service
     * alone ({@link #redactParameters}).
     */
    public enum Layer {
        BVLC("bvlc"), BVLC6("bvlc6"), NPDU("npdu"), APDU("apdu"), SERVICE("service");

        private final String label;

        Layer(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** The PDU types whose parameters a service defines. */
    public enum ServicePdu {
        CONFIRMED_REQUEST("confirmed-request"), UNCONFIRMED_REQUEST("unconfirmed-request"),
        COMPLEX_ACK("complex-ack"), ERROR("error");

        private final String label;

        ServicePdu(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** Octets that were changed, and why ({@code password}, {@code address}, ...). */
    public record Redaction(int offset, int length, String why) {
    }

    /** A redacted copy. */
    public static final class Redacted {

        private final byte[] octets;
        private final List<Redaction> redactions;

        private Redacted(byte[] octets, List<Redaction> redactions) {
            this.octets = octets;
            this.redactions = List.copyOf(redactions);
        }

        /** The redacted octets (a copy). */
        public byte[] octets() {
            return octets.clone();
        }

        public List<Redaction> redactions() {
            return redactions;
        }
    }

    private static final byte TEXT = 'x';
    private static final int APP_OCTET_STRING = 6;
    private static final int APP_CHARACTER_STRING = 7;
    private static final int APP_BOOLEAN = 1;

    /** Network layer messages whose contents hold only network numbers and reasons. */
    private static final Set<Integer> PLAIN_NETWORK_MESSAGES = Set.of(0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x08, 0x09,
            0x12, 0x13);

    private final Pseudonyms pseudonyms;
    private byte[] b;
    private int end;
    private final List<Redaction> redactions = new ArrayList<>();

    private FrameRedaction(Pseudonyms pseudonyms) {
        this.pseudonyms = pseudonyms;
    }

    /**
     * A redacted copy of {@code data[0, length)}. The caller keeps and clears its own array.
     *
     * @param pseudonyms the address replacements of the report, shared with its peer address
     */
    public static Redacted redact(byte[] data, int length, Layer layer, Pseudonyms pseudonyms) {
        FrameRedaction r = new FrameRedaction(pseudonyms);
        r.b = Arrays.copyOf(data, length);
        r.end = length;
        switch (layer) {
            case BVLC -> r.bvlc();
            case BVLC6 -> r.bvlc6();
            case NPDU -> r.npdu(0);
            case APDU -> r.apdu(0);
            case SERVICE -> r.blank(0, length, "service-data"); // the service is unknown here
        }
        return new Redacted(r.b, r.redactions);
    }

    /**
     * A redacted copy of the parameters {@code data[0, length)} of {@code service} in a PDU of type {@code pdu}. The
     * caller keeps and clears its own array.
     */
    public static Redacted redactParameters(byte[] data, int length, ServicePdu pdu, int service,
                                            Pseudonyms pseudonyms) {
        FrameRedaction r = new FrameRedaction(pseudonyms);
        r.b = Arrays.copyOf(data, length);
        r.end = length;
        Policy policy = switch (pdu) {
            case CONFIRMED_REQUEST -> Policy.confirmed(service);
            case UNCONFIRMED_REQUEST -> Policy.unconfirmed(service);
            case COMPLEX_ACK -> Policy.ack(service);
            case ERROR -> Policy.DEFAULT;
        };
        r.parameters(0, policy, false, 0);
        return new Redacted(r.b, r.redactions);
    }

    // ---- BVLC ---------------------------------------------------------------------------------------------------

    private void bvlc() {
        if (end < 4) {
            return;
        }
        if ((b[0] & 0xFF) != 0x81) {
            blank(4, end, "service-data"); // not BACnet/IP: show the header only
            return;
        }
        int function = b[1] & 0xFF;
        switch (function) {
            case 0x00, 0x02, 0x05, 0x06 -> {
                // Result, Read-BDT, Register-Foreign-Device, Read-FDT: no address
            }
            case 0x01, 0x03 -> {
                for (int p = 4; p + 10 <= end; p += 10) { // BDT entries: address, port, mask
                    ipv4(p);
                }
            }
            case 0x07 -> {
                for (int p = 4; p + 10 <= end; p += 10) { // FDT entries: address, port, TTL, remaining
                    ipv4(p);
                }
            }
            case 0x08 -> ipv4(4);
            case 0x04 -> {
                ipv4(4);
                npdu(10);
            }
            case 0x09, 0x0A, 0x0B -> npdu(4);
            case 0x0C -> blank(4, end, "key-material"); // Secure-BVLL
            default -> blank(4, end, "service-data");
        }
    }

    private void bvlc6() {
        if (end < 7) {
            return;
        }
        if ((b[0] & 0xFF) != 0x82) {
            blank(4, end, "service-data");
            return;
        }
        int function = b[1] & 0xFF;
        switch (function) {
            case 0x01 -> npdu(10); // source and destination virtual MACs
            case 0x02, 0x0C -> npdu(7);
            case 0x04 -> ipv6(10);
            case 0x08 -> {
                ipv6(7);
                npdu(25);
            }
            case 0x0A -> ipv6(7);
            case 0x0B -> blank(7, end, "key-material");
            case 0x00, 0x03, 0x05, 0x06, 0x07, 0x09 -> {
                // virtual MACs and values only
            }
            default -> blank(7, end, "service-data");
        }
    }

    // ---- NPDU ---------------------------------------------------------------------------------------------------

    private void npdu(int p) {
        if (p + 2 > end) {
            return;
        }
        int control = b[p + 1] & 0xFF;
        int q = p + 2;
        if ((control & 0x20) != 0) { // destination
            q = remoteAddress(q);
            if (q < 0) {
                return;
            }
        }
        if ((control & 0x08) != 0) { // source
            q = remoteAddress(q);
            if (q < 0) {
                return;
            }
        }
        if ((control & 0x20) != 0) {
            q++; // hop count
        }
        if (q > end) {
            return;
        }
        if ((control & 0x80) != 0) {
            networkMessage(q);
        } else {
            apdu(q);
        }
    }

    /** Network number, MAC length and MAC; the next offset, or -1 when the frame ends. */
    private int remoteAddress(int p) {
        if (p + 3 > end) {
            return -1;
        }
        int length = b[p + 2] & 0xFF;
        int mac = p + 3;
        if (mac + length > end) {
            blank(mac, end, "address");
            return -1;
        }
        mac(mac, length);
        return mac + length;
    }

    private void networkMessage(int p) {
        if (p >= end) {
            return;
        }
        int type = b[p] & 0xFF;
        if (PLAIN_NETWORK_MESSAGES.contains(type)) {
            return;
        }
        if (type >= 0x0A && type <= 0x11) {
            blank(p + 1, end, "key-material"); // network security messages
        } else if (type >= 0x80) {
            blank(p + 3, end, "service-data"); // keep the vendor
        } else {
            blank(p + 1, end, "service-data");
        }
    }

    // ---- APDU ---------------------------------------------------------------------------------------------------

    private void apdu(int p) {
        if (p >= end) {
            return;
        }
        int first = b[p] & 0xFF;
        int type = first >>> 4;
        boolean segmented = (first & 0x08) != 0;
        switch (type) {
            case 0 -> { // confirmed request
                int header = segmented ? 6 : 4;
                if (p + header > end) {
                    return;
                }
                int sequence = segmented ? b[p + 3] & 0xFF : 0;
                parameters(p + header, Policy.confirmed(b[p + header - 1] & 0xFF), segmented, sequence);
            }
            case 1 -> {
                if (p + 2 <= end) {
                    parameters(p + 2, Policy.unconfirmed(b[p + 1] & 0xFF), false, 0);
                }
            }
            case 3 -> { // complex ack
                int header = segmented ? 5 : 3;
                if (p + header > end) {
                    return;
                }
                int sequence = segmented ? b[p + 2] & 0xFF : 0;
                parameters(p + header, Policy.ack(b[p + header - 1] & 0xFF), segmented, sequence);
            }
            case 5 -> {
                if (p + 3 <= end) {
                    parameters(p + 3, Policy.DEFAULT, false, 0); // error class and code, then service data
                }
            }
            case 2, 4, 6, 7 -> {
                // no parameters
            }
            default -> blank(p + 1, end, "service-data");
        }
    }

    /**
     * What to redact in the parameters of one service, beyond the application-tagged character and octet strings.
     *
     * @param strings   context tags (outermost level) that hold a character string
     * @param passwords context tags (outermost level) that hold a password
     * @param all       a reason to redact all parameters, or {@code null}
     */
    private record Policy(Set<Integer> strings, Set<Integer> passwords, String all) {

        static final Policy DEFAULT = new Policy(Set.of(), Set.of(), null);

        boolean secret() {
            return !passwords.isEmpty();
        }

        // The context tags of the texts: acknowledgment-source [4] of AcknowledgeAlarm, message-text [7] of the event
        // notifications, message [3] of the text messages, object-name [3] of Who-Has, requesting-source [1] of
        // LifeSafetyOperation. FrameRedactionTest builds the alarm and event frames with the codecs of this library.
        static Policy confirmed(int service) {
            return switch (service) {
                case ServiceChoice.ACKNOWLEDGE_ALARM -> strings(4);
                case ServiceChoice.CONFIRMED_TEXT_MESSAGE -> strings(3);
                case ServiceChoice.CONFIRMED_EVENT_NOTIFICATION -> strings(7);
                case ServiceChoice.LIFE_SAFETY_OPERATION -> strings(1);
                case ServiceChoice.DEVICE_COMMUNICATION_CONTROL -> new Policy(Set.of(), Set.of(2), null);
                case ServiceChoice.REINITIALIZE_DEVICE -> new Policy(Set.of(), Set.of(1), null);
                case ServiceChoice.CONFIRMED_AUDIT_NOTIFICATION, ServiceChoice.AUDIT_LOG_QUERY ->
                        new Policy(Set.of(), Set.of(), "service-data");
                case 23, 24, ServiceChoice.AUTH_REQUEST -> new Policy(Set.of(), Set.of(), "key-material");
                default -> DEFAULT;
            };
        }

        static Policy unconfirmed(int service) {
            return switch (service) {
                case ServiceChoice.UNCONFIRMED_TEXT_MESSAGE, ServiceChoice.WHO_HAS -> strings(3);
                case ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION -> strings(7);
                case ServiceChoice.UNCONFIRMED_AUDIT_NOTIFICATION -> new Policy(Set.of(), Set.of(), "service-data");
                default -> DEFAULT;
            };
        }

        static Policy ack(int service) {
            return switch (service) {
                case ServiceChoice.AUDIT_LOG_QUERY -> new Policy(Set.of(), Set.of(), "service-data");
                case 23, 24, ServiceChoice.AUTH_REQUEST -> new Policy(Set.of(), Set.of(), "key-material");
                default -> DEFAULT;
            };
        }

        private static Policy strings(int tag) {
            return new Policy(Set.of(tag), Set.of(), null);
        }
    }

    /** Walks the tags of the parameters [p, end). */
    private void parameters(int p, Policy policy, boolean segmented, int sequence) {
        if (policy.all() != null) {
            blank(p, end, policy.all());
            return;
        }
        if (segmented && (sequence > 0 || policy.secret())) {
            // a later segment starts inside a value: the tags cannot be followed
            blank(p, end, policy.secret() ? "password" : "service-data");
            return;
        }
        int depth = 0;
        while (p < end) {
            int h = b[p] & 0xFF;
            int q = p + 1;
            int tag = h >>> 4;
            boolean context = (h & 0x08) != 0;
            int lvt = h & 0x07;
            if (tag == 15) {
                if (q >= end) {
                    break;
                }
                tag = b[q++] & 0xFF;
            }
            if (context && lvt == 6) {
                depth++;
                p = q;
                continue;
            }
            if (context && lvt == 7) {
                depth = Math.max(0, depth - 1);
                p = q;
                continue;
            }
            long length;
            if (!context && tag == APP_BOOLEAN) {
                length = 0;
            } else if (lvt < 5) {
                length = lvt;
            } else if (lvt == 5) {
                if (q >= end) {
                    break;
                }
                int l = b[q++] & 0xFF;
                if (l == 254 || l == 255) {
                    int n = l == 254 ? 2 : 4;
                    if (q + n > end) {
                        break;
                    }
                    length = 0;
                    for (int i = 0; i < n; i++) {
                        length = length << 8 | (b[q + i] & 0xFF);
                    }
                    q += n;
                } else {
                    length = l;
                }
            } else {
                break; // an application tag cannot open or close
            }
            int contentEnd = (int) Math.min(end, q + length);
            if (!context && tag == APP_CHARACTER_STRING) {
                blank(q + 1, contentEnd, "character-string", TEXT); // keep the character set
            } else if (!context && tag == APP_OCTET_STRING) {
                blank(q, contentEnd, "octet-string");
            } else if (context && depth == 0 && policy.passwords().contains(tag)) {
                blank(q + 1, contentEnd, "password", TEXT);
            } else if (context && depth == 0 && policy.strings().contains(tag)) {
                blank(q + 1, contentEnd, "character-string", TEXT);
            }
            p = contentEnd;
        }
        if (p < end && policy.secret()) {
            blank(p, end, "password"); // lost the thread before the end: the password may follow
        }
    }

    // ---- replacements ------------------------------------------------------------------------------------------

    private void blank(int from, int to, String why) {
        blank(from, to, why, (byte) 0);
    }

    private void blank(int from, int to, String why, byte with) {
        int f = Math.max(0, from);
        int t = Math.min(end, to);
        if (f >= t) {
            return;
        }
        Arrays.fill(b, f, t, with);
        redactions.add(new Redaction(f, t - f, why));
    }

    /** A B/IP address: 4 octets of IPv4, then the port (kept). */
    private void ipv4(int p) {
        if (p + 6 > end) {
            blank(p, end, "address");
            return;
        }
        System.arraycopy(pseudonyms.ipv4(Arrays.copyOfRange(b, p, p + 4)), 0, b, p, 4);
        redactions.add(new Redaction(p, 4, "address"));
    }

    /** A B/IPv6 address: 16 octets of IPv6, then the port (kept). */
    private void ipv6(int p) {
        if (p + 18 > end) {
            blank(p, end, "address");
            return;
        }
        System.arraycopy(pseudonyms.ipv6(Arrays.copyOfRange(b, p, p + 16)), 0, b, p, 16);
        redactions.add(new Redaction(p, 16, "address"));
    }

    /** An NPDU MAC: a B/IP (6 octets) or B/IPv6 (18 octets) address is replaced; shorter MACs are kept. */
    private void mac(int p, int length) {
        if (length == 6) {
            ipv4(p);
        } else if (length == 18) {
            ipv6(p);
        }
    }

    /**
     * The address replacements of one report: the n-th distinct IPv4 address becomes 192.0.2.(9 + n), the n-th
     * distinct IPv6 address 2001:db8::(9 + n). Bounded: past 200 addresses, all share one replacement.
     */
    public static final class Pseudonyms {

        private static final int FIRST = 10;
        private static final int MAX = 200;

        private final Map<String, Integer> numbers = new HashMap<>();

        byte[] ipv4(byte[] original) {
            int n = number(original);
            return new byte[] {(byte) 192, 0, 2, (byte) n};
        }

        byte[] ipv6(byte[] original) {
            int n = number(original);
            byte[] a = new byte[16];
            a[0] = 0x20;
            a[1] = 0x01;
            a[2] = 0x0d;
            a[3] = (byte) 0xb8;
            a[15] = (byte) n;
            return a;
        }

        private int number(byte[] original) {
            String key = HexFormat.of().formatHex(original);
            Integer n = numbers.get(key);
            if (n == null) {
                n = numbers.size() < MAX ? FIRST + numbers.size() : FIRST + MAX;
                numbers.put(key, n);
            }
            return n;
        }

        /** The replacement of a peer address, as a report shows it. */
        public String address(BACnetAddress peer) {
            String local;
            InetSocketAddress ip = peer.socketAddress();
            if (ip != null) {
                byte[] raw = ip.getAddress().getAddress();
                local = raw.length == 4
                        ? host(ipv4(raw)) + ":" + ip.getPort()
                        : "[" + host(ipv6(raw)) + "]:" + ip.getPort();
            } else if (peer.isSecureConnect()) {
                local = "sc:" + HexFormat.of().formatHex(macBytes(peer.vmac()));
            } else {
                local = "link:" + HexFormat.of().formatHex(macBytes(peer.linkMac()));
            }
            return peer.isRemote()
                    ? local + "/net " + peer.network() + "/mac " + HexFormat.of().formatHex(macBytes(peer.mac()))
                    : local;
        }

        private byte[] macBytes(byte[] mac) {
            if (mac.length == 6) {
                byte[] r = mac.clone();
                System.arraycopy(ipv4(Arrays.copyOf(mac, 4)), 0, r, 0, 4);
                return r;
            }
            if (mac.length == 18) {
                byte[] r = mac.clone();
                System.arraycopy(ipv6(Arrays.copyOf(mac, 16)), 0, r, 0, 16);
                return r;
            }
            return mac;
        }

        private static String host(byte[] a) {
            if (a.length == 4) {
                return (a[0] & 0xFF) + "." + (a[1] & 0xFF) + "." + (a[2] & 0xFF) + "." + (a[3] & 0xFF);
            }
            return "2001:db8::" + Integer.toHexString(a[15] & 0xFF);
        }
    }
}
