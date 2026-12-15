package com.monindo.protocol.bacnet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The BACnet/SC node settings: KB defaults and the ranges an implementation must support. */
class SecureConnectTest {

    private static SecureConnect.Builder base() {
        return SecureConnect.builder(URI.create("wss://hub.example.org:50443/x"), UUID.randomUUID())
                .credentials(Path.of("c.pem"), Path.of("k.pem"), List.of(Path.of("ca.pem")));
    }

    @Test
    @Requirement({"REQ-SC-015", "REQ-SC-020"})
    void defaultsAreTheKbDefaults() {
        SecureConnect s = base().build();
        assertThat(s.heartbeat()).isEqualTo(Duration.ofSeconds(60));
        assertThat(s.minimumReconnect()).isEqualTo(Duration.ofSeconds(10));
        assertThat(s.maximumReconnect()).isEqualTo(Duration.ofSeconds(600));
        assertThat(s.connectWait()).isEqualTo(Duration.ofSeconds(10));
        assertThat(s.disconnectWait()).isEqualTo(Duration.ofSeconds(10));
        assertThat(s.maxBvlc()).isEqualTo(1600);
        assertThat(s.maxNpdu()).isEqualTo(1497);
        assertThat(s.peerIdentity()).as("no name check by default").isNull();
        assertThat(s.failoverHub()).isNull();
    }

    @Test
    @Requirement("REQ-SC-015")
    void theTimersAcceptTheStandardsRangesAndRefuseOutsideThem() {
        base().minimumReconnect(Duration.ofSeconds(2)).maximumReconnect(Duration.ofSeconds(600))
                .connectWait(Duration.ofSeconds(5)).disconnectWait(Duration.ofSeconds(300))
                .heartbeat(Duration.ofSeconds(3)).build();
        base().minimumReconnect(Duration.ofSeconds(300)).heartbeat(Duration.ofSeconds(300)).build();
        assertThatThrownBy(() -> base().minimumReconnect(Duration.ofSeconds(1)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().minimumReconnect(Duration.ofSeconds(301)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().maximumReconnect(Duration.ofSeconds(601)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().connectWait(Duration.ofSeconds(4)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().disconnectWait(Duration.ofSeconds(301)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().heartbeat(Duration.ofSeconds(2)).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-SC-018")
    void onlyWssHubUrisAreAccepted() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> SecureConnect.builder(URI.create("ws://h:1"), id))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SecureConnect.builder(URI.create("http://h:1"), id))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SecureConnect.builder(URI.create("wss:///nohost"), id))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().failoverHub(URI.create("ws://h:1")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(base().failoverHub(URI.create("wss://h2:2")).build().failoverHub()).isNotNull();
    }

    @Test
    @Requirement({"REQ-SC-006", "REQ-SC-012"})
    void aFixedVmacIsValidatedAndTheUuidIsRequired() {
        assertThatThrownBy(() -> base().vmac(new byte[6])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().vmac(new byte[] {-1, -1, -1, -1, -1, -1}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().vmac(new byte[5])).isInstanceOf(IllegalArgumentException.class);
        assertThat(base().vmac(new byte[] {2, 1, 1, 1, 1, 1}).build().vmac()).hasSize(6);
        assertThatThrownBy(() -> SecureConnect.builder(URI.create("wss://h:1"), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @Requirement("REQ-SC-034")
    void credentialsAreRequired() {
        assertThatThrownBy(() -> SecureConnect.builder(URI.create("wss://h:1"), UUID.randomUUID()).build())
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> SecureConnect.builder(URI.create("wss://h:1"), UUID.randomUUID())
                .credentials(Path.of("c"), Path.of("k"), List.of()).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-SC-028")
    void directConnectionsAreOffByDefaultAndTheirLimitsAreChecked() {
        SecureConnect s = base().build();
        assertThat(s.directConnectInitiate()).isFalse();
        assertThat(s.maxDirectConnections()).isEqualTo(8);
        assertThat(s.directConnectIdleClose()).isEqualTo(Duration.ofSeconds(600));
        assertThat(s.directPeers()).isEmpty();
        SecureConnect on = base().directConnectInitiate(true).maxDirectConnections(64)
                .directConnectIdleClose(Duration.ofSeconds(60)).build();
        assertThat(on.directConnectInitiate()).isTrue();
        assertThat(on.maxDirectConnections()).isEqualTo(64);
        assertThat(base().maxDirectConnections(0).build().maxDirectConnections()).isZero();
        assertThatThrownBy(() -> base().maxDirectConnections(65).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().maxDirectConnections(-1).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().directConnectIdleClose(Duration.ofSeconds(59)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().directConnectIdleClose(Duration.ofSeconds(86_401)).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-SC-028")
    void aConfiguredDirectPeerNeedsADeviceVmacAndWssUrisAndTheListsAreBounded() {
        byte[] vmac = {2, 0, 0, 0, 0, 1};
        URI wss = URI.create("wss://peer.example.org:4443");
        SecureConnect s = base().directPeer(vmac, List.of(wss)).build();
        assertThat(s.directPeers()).containsOnlyKeys("020000000001");
        assertThat(s.directPeers().get("020000000001")).containsExactly(wss);
        assertThatThrownBy(() -> s.directPeers().put("x", List.of())).as("immutable")
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> base().directPeer(vmac, List.of(URI.create("ws://peer.example.org"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().directPeer(vmac, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().directPeer(new byte[6], List.of(wss)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().directPeer(new byte[] {-1, -1, -1, -1, -1, -1}, List.of(wss)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> base().directPeer(new byte[5], List.of(wss)))
                .isInstanceOf(IllegalArgumentException.class);
        List<URI> nine = java.util.Collections.nCopies(9, wss);
        assertThatThrownBy(() -> base().directPeer(vmac, nine)).isInstanceOf(IllegalArgumentException.class);
        SecureConnect.Builder many = base();
        for (int i = 0; i < 64; i++) {
            many.directPeer(new byte[] {2, 0, 0, 0, (byte) (i >> 8), (byte) i}, List.of(wss));
        }
        many.directPeer(new byte[] {2, 0, 0, 0, 0, 1}, List.of(wss)); // the same peer again replaces it
        assertThat(many.build().directPeers()).hasSize(64);
        assertThatThrownBy(() -> many.directPeer(new byte[] {2, 0, 0, 0, 9, 9}, List.of(wss)))
                .as("the 65th peer").isInstanceOf(IllegalArgumentException.class);
    }
}
