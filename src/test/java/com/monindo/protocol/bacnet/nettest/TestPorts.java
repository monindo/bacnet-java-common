package com.monindo.protocol.bacnet.nettest;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

/**
 * Free ports of the loopback address, for tests that must know a port before they bind it.
 *
 * <p>Two nodes that broadcast to each other, a node that is configured for a hub, a command line with {@code --port}:
 * each needs a port before its socket exists. Do not take the port of a socket of port 0 and close it: the system gives
 * the ports of that range to every socket of port 0, of this test, of another test or of another program. One of them
 * can take the port before the test binds it, and the test fails with "Address already in use".
 *
 * <p>The ports of this class come from {@value #FIRST} up to the first ephemeral port of the system: 32768 on Linux
 * (or the start of {@code ip_local_port_range}), 49152 on macOS and Windows. The system never gives these ports to a
 * socket of port 0. Each port was free when this class chose it, and one JVM never gets the same port twice. The start
 * in the range is random, so that two builds on one computer do not take the same ports.
 *
 * <p>When a test does not need the port in advance, bind port 0 and read the port from the socket.
 */
public final class TestPorts {

    /** The first port of the range. */
    static final int FIRST = 20_000;
    /** The last port of the range: the port before the first ephemeral port. */
    static final int LAST = lastPort();
    private static final int SIZE = LAST - FIRST + 1;
    private static final AtomicInteger NEXT = new AtomicInteger(ThreadLocalRandom.current().nextInt(SIZE));

    private TestPorts() {
    }

    /**
     * Returns a UDP port of the loopback address that no socket holds now.
     *
     * @return a port from {@value #FIRST} to the port before the first ephemeral port
     * @throws IllegalStateException if every port of the range is taken
     */
    public static int udp() {
        return next(TestPorts::udpFree);
    }

    /**
     * Returns a TCP port of the loopback address that no socket holds now.
     *
     * @return a port from {@value #FIRST} to the port before the first ephemeral port
     * @throws IllegalStateException if every port of the range is taken
     */
    public static int tcp() {
        return next(TestPorts::tcpFree);
    }

    private static int next(IntPredicate free) {
        for (int i = 0; i < SIZE; i++) {
            int port = FIRST + Math.floorMod(NEXT.getAndIncrement(), SIZE);
            if (free.test(port)) {
                return port;
            }
        }
        throw new IllegalStateException("no free port from " + FIRST + " to " + LAST);
    }

    private static boolean udpFree(int port) {
        try (DatagramSocket s = new DatagramSocket(null)) {
            s.setReuseAddress(false);
            s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean tcpFree(int port) {
        try (ServerSocket s = new ServerSocket()) {
            s.setReuseAddress(false);
            s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * The port before the first ephemeral port: 32767 (the Linux default, lower than the 49152 of macOS and Windows),
     * or lower if {@code /proc/sys/net/ipv4/ip_local_port_range} starts lower.
     */
    private static int lastPort() {
        int ephemeral = 32_768;
        Path range = Path.of("/proc/sys/net/ipv4/ip_local_port_range");
        if (Files.isReadable(range)) {
            // One buffered read from the start: a file of /proc/sys answers a read at a later position with the end
            // of the file, and Files.readString reads the first byte alone when the file size is 0.
            try {
                String first = Files.readAllLines(range, StandardCharsets.US_ASCII).get(0).trim().split("\\s+")[0];
                ephemeral = Math.min(ephemeral, Integer.parseInt(first));
            } catch (IOException | RuntimeException e) {
                throw new IllegalStateException("cannot read " + range, e);
            }
        }
        if (ephemeral - FIRST < 1_000) {
            throw new IllegalStateException("the ephemeral ports start at " + ephemeral
                    + ": fewer than 1000 ports from " + FIRST + " for the tests");
        }
        return ephemeral - 1;
    }
}
