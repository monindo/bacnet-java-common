package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.network.NpduCodec;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The network-layer rules of a node that is not a router, on NPDUs given in hex. */
class NetworkLayerTest {

    private static final BACnetAddress FROM = BACnetAddress.ip(new InetSocketAddress("10.0.0.2", 47808));

    private final List<String> broadcasts = new ArrayList<>();
    private final List<List<Integer>> routers = new ArrayList<>();
    private final List<NetworkNumber> numbers = new ArrayList<>();
    private final List<String> rejects = new ArrayList<>();

    private NetworkLayer layer(int configured) {
        return new NetworkLayer(configured, new NetworkLayer.Output() {
            @Override
            public void broadcast(byte[] datagram) {
                broadcasts.add(HexFormat.of().formatHex(datagram));
            }

            @Override
            public void routerAnnounced(BACnetAddress router, List<Integer> networks) {
                routers.add(networks);
            }

            @Override
            public void numberReported(NetworkNumber reported) {
                numbers.add(reported);
            }

            @Override
            public void rejected(BACnetAddress from, int reason, int network) {
                rejects.add(reason + "/" + network);
            }
        });
    }

    private static void receive(NetworkLayer layer, String npdu, boolean broadcast, boolean served)
            throws DecodeException {
        byte[] data = HexFormat.of().parseHex(npdu);
        layer.receive(NpduCodec.decode(new ByteReader(data, 0, data.length)), data, FROM, broadcast, served);
    }

    private static void broadcast(NetworkLayer layer, String npdu) throws DecodeException {
        receive(layer, npdu, true, true);
    }

    @Test
    @Requirement({"REQ-NET-002", "REQ-NET-010"})
    void tellsTheConfiguredNumberWithABroadcast() throws Exception {
        NetworkLayer layer = layer(5);
        receive(layer, "018012", false, true);
        assertThat(broadcasts).containsExactly("810b000a018013000501");
    }

    @Test
    @Requirement("REQ-NET-002")
    void staysSilentWithoutANumber() throws Exception {
        broadcast(layer(0), "018012");
        assertThat(broadcasts).isEmpty();
    }

    @Test
    void doesNotAnswerRouterDiscovery() throws Exception {
        broadcast(layer(5), "018000");
        broadcast(layer(5), "01800000c8");
        assertThat(broadcasts).isEmpty();
    }

    @Test
    @Requirement({"REQ-NET-002", "REQ-NET-003", "REQ-NET-008"})
    void ignoresARoutedQuestion() throws Exception {
        NetworkLayer layer = layer(5);
        broadcast(layer, "01880033012a12"); // SNET 51
        broadcast(layer, "01a0ffff00ff12"); // DNET global
        broadcast(layer, "01a0006300ff12"); // DNET 99
        assertThat(broadcasts).isEmpty();
    }

    @Test
    @Requirement("REQ-NET-008")
    void learnsFromALocalBroadcastOnly() throws Exception {
        NetworkLayer layer = layer(0);
        receive(layer, "018013000700", false, true); // unicast
        broadcast(layer, "01880033012a13000700"); // SNET
        receive(layer, "018013000700", true, false); // a peer the server does not serve
        assertThat(layer.number()).isEmpty();
        broadcast(layer, "018013000700");
        assertThat(layer.number()).contains(new NetworkNumber(7, false));
        assertThat(numbers).containsExactly(new NetworkNumber(7, false));
        broadcast(layer, "018012");
        assertThat(broadcasts).containsExactly("810b000a018013000700");
    }

    @Test
    void takesAnUnknownFlagAsLearned() throws Exception {
        NetworkLayer layer = layer(0);
        broadcast(layer, "018013006403");
        assertThat(layer.number()).contains(new NetworkNumber(100, false));
    }

    @Test
    @Requirement("REQ-NET-009")
    void keepsTheBetterNumber() throws Exception {
        NetworkLayer layer = layer(0);
        broadcast(layer, "018013000700");
        broadcast(layer, "018013000801");
        broadcast(layer, "018013000900");
        assertThat(layer.number()).contains(new NetworkNumber(8, true));
        NetworkLayer configured = layer(5);
        broadcast(configured, "018013000701");
        assertThat(configured.number()).contains(new NetworkNumber(5, true));
    }

    @Test
    @Requirement("REQ-NET-011")
    void limitsTheAnswers() throws Exception {
        NetworkLayer layer = layer(5);
        for (int i = 0; i < 100; i++) {
            receive(layer, "018012", false, true);
        }
        assertThat(broadcasts).hasSizeBetween(NetworkLayer.ANSWERS_PER_SECOND,
                NetworkLayer.ANSWERS_PER_SECOND + 5);
    }

    @Test
    void reportsWhatARouterReaches() throws Exception {
        NetworkLayer layer = layer(0);
        broadcast(layer, "01800100c8012c0000ffff");
        assertThat(routers).containsExactly(List.of(200, 300));
        broadcast(layer, "018001" + "0001".repeat(700) + "0002".repeat(700));
        assertThat(routers.get(1)).hasSize(NetworkLayer.MAX_NETWORKS);
    }

    @Test
    void reportsAReject() throws Exception {
        receive(layer(0), "0180030100c9", false, true);
        assertThat(rejects).containsExactly("1/201");
    }

    @Test
    void refusesPayloadsOfTheWrongSize() {
        for (String npdu : new String[] {"018001", "01800100", "0180130007", "01801300070000", "018013000002",
                "01801300ffff00", "01800301"}) {
            assertThatThrownBy(() -> broadcast(layer(0), npdu)).as(npdu).isInstanceOf(DecodeException.class);
        }
    }
}
