package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.support.RateLimiter;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The network-layer messages of a node that is not a router: it answers What-Is-Network-Number, learns the number from
 * Network-Number-Is, and reports what routers say. It never answers Who-Is-Router-To-Network.
 */
final class NetworkLayer {

    /** A unicast question is answered with a broadcast, so the answers are bounded. */
    static final int ANSWERS_PER_SECOND = 10;
    /** Networks taken from one I-Am-Router-To-Network. */
    static final int MAX_NETWORKS = 1024;

    /** Where the layer's answers and reports go. */
    interface Output {

        /** Sends a local broadcast. */
        void broadcast(byte[] datagram);

        void routerAnnounced(BACnetAddress router, List<Integer> networks);

        void numberReported(NetworkNumber reported);

        void rejected(BACnetAddress from, int reason, int network);
    }

    private final NetworkNumber configured;
    private final Output output;
    private final RateLimiter answers = new RateLimiter(ANSWERS_PER_SECOND);
    private NetworkNumber learned;

    /** @param number the configured network number, or 0 */
    NetworkLayer(int number, Output output) {
        this.configured = number == 0 ? null : new NetworkNumber(number, true);
        this.output = output;
    }

    /** The configured number, else the learned one. */
    synchronized Optional<NetworkNumber> number() {
        return Optional.ofNullable(configured != null ? configured : learned);
    }

    /**
     * One network message. {@code broadcast}: it arrived as a broadcast. {@code served}: the server's peer filter
     * accepts the sender; only such a sender gets an answer or changes the number.
     */
    void receive(Npdu npdu, byte[] datagram, BACnetAddress from, boolean broadcast, boolean served)
            throws DecodeException {
        if (npdu.hasDestination() && npdu.destinationNet() != Npdu.GLOBAL_BROADCAST) {
            return; // for a remote network: not ours to route
        }
        ByteReader r = new ByteReader(datagram, npdu.payloadOffset(), npdu.payloadLength());
        // The two network-number messages are never routed.
        boolean local = !npdu.hasSource() && !npdu.hasDestination();
        switch (npdu.messageType()) {
            case Npdu.WHAT_IS_NETWORK_NUMBER -> {
                if (local && served) {
                    answer();
                }
            }
            case Npdu.NETWORK_NUMBER_IS -> {
                if (local && broadcast && served) {
                    learn(decodeNumber(r));
                }
            }
            case Npdu.I_AM_ROUTER_TO_NETWORK -> output.routerAnnounced(from, decodeNetworks(r));
            case Npdu.REJECT_MESSAGE_TO_NETWORK -> {
                if (r.remaining() != 3) {
                    throw new DecodeException("Reject-Message-To-Network of " + r.remaining() + " octets");
                }
                int reason = r.u8();
                output.rejected(from, reason, r.u16());
            }
            default -> {
                // Who-Is-Router-To-Network and the router-to-router messages: a non-router stays silent.
            }
        }
    }

    private void answer() {
        NetworkNumber number = number().orElse(null);
        if (number == null || !answers.tryAcquire()) {
            return;
        }
        int n = number.number();
        output.broadcast(Frames.networkMessage(Npdu.NETWORK_NUMBER_IS,
                new byte[] {(byte) (n >> 8), (byte) n, (byte) (number.configured() ? 1 : 0)}));
    }

    private void learn(NetworkNumber reported) {
        synchronized (this) {
            // A report from a configured source is never displaced by a learned one.
            if (configured == null && (learned == null || reported.configured() || !learned.configured())) {
                learned = reported;
            }
        }
        output.numberReported(reported);
    }

    private static NetworkNumber decodeNumber(ByteReader r) throws DecodeException {
        if (r.remaining() != 3) {
            throw new DecodeException("Network-Number-Is of " + r.remaining() + " octets");
        }
        int number = r.u16();
        int flag = r.u8();
        if (number == 0 || number == Npdu.GLOBAL_BROADCAST) {
            throw new DecodeException("bad Network-Number-Is");
        }
        // Only 1 means configured. A router seen in the field sends other values: they count as learned.
        return new NetworkNumber(number, flag == 1);
    }

    private static List<Integer> decodeNetworks(ByteReader r) throws DecodeException {
        if (r.remaining() == 0 || r.remaining() % 2 != 0) {
            throw new DecodeException("I-Am-Router-To-Network of " + r.remaining() + " octets");
        }
        List<Integer> networks = new ArrayList<>();
        while (r.remaining() > 0 && networks.size() < MAX_NETWORKS) {
            int network = r.u16();
            if (network != 0 && network != Npdu.GLOBAL_BROADCAST) {
                networks.add(network);
            }
        }
        return networks;
    }
}
