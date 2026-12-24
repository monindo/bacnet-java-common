package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.tsm.TsmLimits;
import java.net.InetAddress;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The addresses of a node's settings. */
class NodeSettingsTest {

    private static NodeSettings ipv6(String multicastGroup) {
        return new NodeSettings(new NodeSettings.Network("::1", 0, null, 47808, multicastGroup),
                new NodeSettings.Timers(Duration.ofSeconds(3), 3, Duration.ofSeconds(3)),
                new NodeSettings.Execution(null, null, null, null, false), null, null, TsmLimits.defaults(),
                new NodeSettings.Rates(10, 10, 10), "test-");
    }

    @Test
    void theMulticastGroupIsNotABroadcastAddress() throws Exception {
        NodeSettings set = ipv6("ff05::bac0");
        assertThat(set.multicast()).isEqualTo(InetAddress.getByName("ff05::bac0"));
        assertThat(set.broadcast()).isNull();
        assertThat(ipv6(null).multicast())
                .isEqualTo(InetAddress.getByName(NodeSettings.DEFAULT_MULTICAST_GROUP));
    }
}
