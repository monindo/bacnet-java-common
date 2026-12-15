package com.monindo.protocol.bacnet.transport;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.apdu.FrameSummary;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Decodes every BACnet/IP datagram of the lab captures ({@code src/test/fixtures/packet-corpus/**}/*.pcap). Classic pcap files
 * with Ethernet link type are replayed; MS/TP captures (link type 165), pcapng files and compressed files are counted
 * and skipped. Every datagram must decode or fail with {@link DecodeException}: an unchecked exception fails the
 * test. A report is written to {@code target/corpus-replay.txt}.
 */
@Requirement({"REQ-SEC-002", "SEC-IN-003"})
class CorpusReplayTest {

    private static final int LINKTYPE_ETHERNET = 1;

    @Test
    void everyDatagramDecodesOrFailsCleanly() throws IOException {
        Path corpus = Kb.fixtureDir("packet-corpus"); // copies of the lab captures
        List<Path> files;
        try (Stream<Path> s = Files.walk(corpus)) {
            files = s.filter(p -> p.getFileName().toString().endsWith(".pcap")).sorted().toList();
        }
        Map<String, Integer> counts = new TreeMap<>();
        List<String> unchecked = new ArrayList<>();
        Map<String, Integer> rejections = new TreeMap<>();
        for (Path file : files) {
            byte[] data = Files.readAllBytes(file);
            List<byte[]> datagrams = new ArrayList<>();
            String kind = udpPayloads(data, datagrams);
            counts.merge("files " + kind, 1, Integer::sum);
            for (byte[] d : datagrams) {
                if (d.length == 0 || (d[0] & 0xFF) != 0x81) {
                    counts.merge("datagrams not BVLL", 1, Integer::sum);
                    continue;
                }
                try {
                    FrameSummary.summarize(d);
                    counts.merge("datagrams decoded", 1, Integer::sum);
                } catch (DecodeException e) {
                    counts.merge("datagrams rejected", 1, Integer::sum);
                    rejections.merge(e.getMessage().replaceAll("[0-9]+", "N"), 1, Integer::sum);
                } catch (RuntimeException e) {
                    unchecked.add(corpus.relativize(file) + ": " + e);
                }
            }
        }
        StringBuilder report = new StringBuilder("Packet corpus replay\n");
        counts.forEach((k, v) -> report.append(k).append(": ").append(v).append('\n'));
        report.append("rejection reasons:\n");
        rejections.forEach((k, v) -> report.append("  ").append(v).append(" x ").append(k).append('\n'));
        Path out = Kb.basedir().resolve("target/corpus-replay.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);

        assertThat(unchecked).as("unchecked exceptions while decoding the corpus").isEmpty();
        assertThat(files).hasSizeGreaterThanOrEqualTo(400);
        assertThat(counts.getOrDefault("datagrams decoded", 0)).isGreaterThan(1000);
    }

    /** Appends the UDP payloads of a classic Ethernet pcap; returns the file kind for the report. */
    static String udpPayloads(byte[] file, List<byte[]> out) {
        if (file.length < 24) {
            return "too-short";
        }
        ByteBuffer b = ByteBuffer.wrap(file);
        int magic = b.order(ByteOrder.BIG_ENDIAN).getInt(0);
        if (magic == 0x0A0D0D0A) {
            return "pcapng (skipped)";
        }
        ByteOrder order;
        if (magic == 0xA1B2C3D4 || magic == 0xA1B23C4D) {
            order = ByteOrder.BIG_ENDIAN;
        } else if (magic == 0xD4C3B2A1 || magic == 0x4D3CB2A1) {
            order = ByteOrder.LITTLE_ENDIAN;
        } else {
            return "unknown format (skipped)";
        }
        b.order(order);
        int linkType = b.getInt(20);
        if (linkType != LINKTYPE_ETHERNET) {
            return "link type " + linkType + " (skipped)";
        }
        int pos = 24;
        while (pos + 16 <= file.length) {
            int captured = b.getInt(pos + 8);
            int start = pos + 16;
            if (captured < 0 || start + captured > file.length) {
                break;
            }
            byte[] payload = udpPayload(file, start, captured);
            if (payload != null) {
                out.add(payload);
            }
            pos = start + captured;
        }
        return "ethernet";
    }

    private static byte[] udpPayload(byte[] f, int off, int len) {
        int end = off + len;
        int p = off + 12;
        if (p + 2 > end) {
            return null;
        }
        int etherType = (f[p] & 0xFF) << 8 | (f[p + 1] & 0xFF);
        p += 2;
        while (etherType == 0x8100 && p + 4 <= end) {
            etherType = (f[p + 2] & 0xFF) << 8 | (f[p + 3] & 0xFF);
            p += 4;
        }
        if (etherType != 0x0800 || p + 20 > end || (f[p] >> 4) != 4 || f[p + 9] != 17) {
            return null;
        }
        int ihl = (f[p] & 0x0F) * 4;
        int fragment = ((f[p + 6] & 0x1F) << 8) | (f[p + 7] & 0xFF);
        if (fragment != 0 || (f[p + 6] & 0x20) != 0) {
            return null; // IP fragments are not reassembled
        }
        int udp = p + ihl;
        if (udp + 8 > end) {
            return null;
        }
        int udpLength = (f[udp + 4] & 0xFF) << 8 | (f[udp + 5] & 0xFF);
        int payloadEnd = Math.min(end, udp + udpLength);
        if (udpLength < 8 || payloadEnd < udp + 8) {
            return null;
        }
        byte[] payload = new byte[payloadEnd - udp - 8];
        System.arraycopy(f, udp + 8, payload, 0, payload.length);
        return payload;
    }
}
