package com.monindo.protocol.bacnet.sctest;

import com.monindo.protocol.bacnet.transport.sc.ScCodec;
import com.monindo.protocol.bacnet.transport.sc.ScCodecException;
import com.monindo.protocol.bacnet.transport.sc.ScMessage;
import com.monindo.protocol.bacnet.transport.sc.ScTls;
import com.monindo.protocol.bacnet.transport.sc.WsConnection;
import com.monindo.protocol.bacnet.transport.sc.WsHandshake;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/**
 * A minimal BACnet/SC hub for tests of nodes (not the product's hub function): accepts hub connections, answers
 * Connect-Request (duplicate VMAC under another UUID is refused, the same UUID replaces the old connection), forwards
 * unicast and broadcast Encapsulated-NPDU, answers Heartbeat and Disconnect. It can be closed to simulate a hub
 * outage.
 */
public final class TestScHub implements AutoCloseable {

    private final SSLServerSocket server;
    private final Map<String, Peer> peers = new ConcurrentHashMap<>();
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final AtomicInteger connects = new AtomicInteger();
    private final AtomicInteger heartbeats = new AtomicInteger();
    private final AtomicInteger[] forwarded = new AtomicInteger[13];
    private volatile boolean closed;
    private volatile boolean ignoreHeartbeats;

    private record Peer(String vmacHex, byte[] uuid, WsConnection ws) {
    }

    public TestScHub(SSLContext tls) throws IOException {
        this(tls, 0);
    }

    /** A hub on a fixed port (to bring a hub back on the address a node is configured with). */
    public TestScHub(SSLContext tls, int port) throws IOException {
        server = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket(port, 50,
                InetAddress.getLoopbackAddress());
        server.setSSLParameters(ScTls.parameters(null, false));
        for (int i = 0; i < forwarded.length; i++) {
            forwarded[i] = new AtomicInteger();
        }
        Thread t = new Thread(this::acceptLoop, "test-sc-hub");
        t.setDaemon(true);
        t.start();
    }

    public int port() {
        return server.getLocalPort();
    }

    /** Number of Connect-Requests accepted so far. */
    public int accepted() {
        return connects.get();
    }

    /** Heartbeat-Requests received so far. */
    public int heartbeats() {
        return heartbeats.get();
    }

    /** Messages of this BVLC-SC function (0x00..0x0C) the hub relayed so far (one per message, not per recipient). */
    public int forwarded(int function) {
        return forwarded[function].get();
    }

    /** When set, Heartbeat-Requests are counted but not answered. */
    public void ignoreHeartbeats(boolean ignore) {
        this.ignoreHeartbeats = ignore;
    }

    /** The device UUID a connected node presented (hex), or {@code null}. */
    public String uuidOf(String vmacHex) {
        Peer p = peers.get(vmacHex);
        return p == null ? null : com.monindo.protocol.bacnet.kb.Hex.hex(p.uuid);
    }

    /** VMACs of the connected nodes (hex). */
    public java.util.Set<String> connected() {
        return java.util.Set.copyOf(peers.keySet());
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket s = server.accept();
                sockets.add(s);
                Thread t = new Thread(() -> serve((SSLSocket) s), "test-sc-hub-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(SSLSocket s) {
        String mine = null;
        WsConnection ws = null;
        try {
            s.setSoTimeout(10_000);
            s.startHandshake();
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            WsHandshake.server(in, s.getOutputStream(), WsHandshake.HUB_SUBPROTOCOL);
            ws = new WsConnection(in, s.getOutputStream(), false, 1600);
            byte[] first = ws.receive();
            ScMessage request = ScCodec.decode(first);
            ScCodec.Connect c = ScCodec.connect(request);
            String vmac = com.monindo.protocol.bacnet.kb.Hex.hex(c.vmac());
            Peer existing = peers.get(vmac);
            if (existing != null && !Arrays.equals(existing.uuid, c.uuid())) {
                ScCodec.Result nak = new ScCodec.Result(ScMessage.CONNECT_REQUEST, true, 0, 7, 151, "");
                ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.BVLC_RESULT, request.messageId(), null, null,
                        nak.encode())));
                return;
            }
            if (existing != null) {
                existing.ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.DISCONNECT_REQUEST, 1, null, null,
                        new byte[0])));
            }
            mine = vmac;
            peers.put(vmac, new Peer(vmac, c.uuid(), ws));
            connects.incrementAndGet();
            ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.CONNECT_ACCEPT, request.messageId(), null, null,
                    new ScCodec.Connect(new byte[] {2, 0, 0, 0, 0, 1}, new byte[16], 1600, 1497).encode())));
            s.setSoTimeout(0);
            byte[] vm = c.vmac();
            while (true) {
                byte[] frame = ws.receive(); // ends with an exception when the peer closes
                ScMessage m;
                try {
                    m = ScCodec.decode(frame);
                } catch (ScCodecException e) {
                    continue;
                }
                switch (m.function()) {
                    case ScMessage.HEARTBEAT_REQUEST -> {
                        heartbeats.incrementAndGet();
                        if (!ignoreHeartbeats) {
                            ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.HEARTBEAT_ACK, m.messageId(), null,
                                    null, new byte[0])));
                        }
                    }
                    case ScMessage.DISCONNECT_REQUEST -> {
                        ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.DISCONNECT_ACK, m.messageId(), null, null,
                                new byte[0])));
                        return;
                    }
                    case ScMessage.DISCONNECT_ACK -> {
                        return;
                    }
                    default -> forward(m, vm, vmac);
                }
            }
        } catch (IOException | ScCodecException e) {
            // the connection ends
        } finally {
            if (mine != null) {
                Peer p = peers.get(mine);
                if (p != null && p.ws == ws) {
                    peers.remove(mine);
                }
            }
            try {
                s.close();
            } catch (IOException e) {
                // closed
            }
            sockets.remove(s);
        }
    }

    private void forward(ScMessage m, byte[] origin, String originHex) throws IOException {
        byte[] dest = m.destination();
        if (dest == null || m.originating() != null) {
            return;
        }
        if (m.function() < forwarded.length) {
            forwarded[m.function()].incrementAndGet();
        }
        ScMessage out = new ScMessage(m.function(), m.messageId(), origin, m.isBroadcast() ? dest : null,
                m.destinationOptions(), m.dataOptions(), m.payload());
        byte[] frame = ScCodec.encode(out);
        if (m.isBroadcast()) {
            for (Peer p : peers.values()) {
                if (!p.vmacHex.equals(originHex)) {
                    p.ws.sendBinary(frame);
                }
            }
        } else {
            Peer p = peers.get(com.monindo.protocol.bacnet.kb.Hex.hex(dest));
            if (p != null) {
                p.ws.sendBinary(frame);
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        try {
            server.close();
        } catch (IOException e) {
            // closed
        }
        for (Socket s : sockets) {
            try {
                s.close();
            } catch (IOException e) {
                // closed
            }
        }
    }
}
