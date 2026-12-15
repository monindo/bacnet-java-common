package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The address-resolution cache: expiry, negative entries and the bound. */
class AddressCacheTest {

    private static final long S = 1_000_000_000L;
    private static final URI A = URI.create("wss://a.example:4443");
    private static final URI B = URI.create("wss://b.example:4443");

    private static AddressCache cache(int max) {
        return new AddressCache(max, Duration.ofSeconds(300), Duration.ofSeconds(600));
    }

    @Test
    @Requirement("REQ-SC-030")
    void aPositiveEntryReturnsTheUrisInOrderUntilItExpires() {
        AddressCache c = cache(4);
        c.putPositive("p1", List.of(A, B), 0);
        AddressCache.Resolved e = c.get("p1", 299 * S);
        assertThat(e).isNotNull();
        assertThat(e.negative()).isFalse();
        assertThat(e.uris()).containsExactly(A, B);
        assertThat(c.get("p1", 300 * S)).as("expired at the TTL").isNull();
        assertThat(c.size()).as("an expired entry is dropped").isZero();
    }

    @Test
    @Requirement("REQ-SC-030")
    void aNegativeEntryHasNoUrisAndLivesLonger() {
        AddressCache c = cache(4);
        c.putNegative("p1", 0);
        AddressCache.Resolved e = c.get("p1", 599 * S);
        assertThat(e).isNotNull();
        assertThat(e.negative()).isTrue();
        assertThat(e.uris()).isEmpty();
        assertThat(c.get("p1", 600 * S)).isNull();
    }

    @Test
    @Requirement("REQ-SC-030")
    void theCacheIsBoundedAndDropsTheLeastRecentlyUsedPeer() {
        AddressCache c = cache(3);
        c.putPositive("p1", List.of(A), 0);
        c.putPositive("p2", List.of(A), 0);
        c.putPositive("p3", List.of(A), 0);
        assertThat(c.get("p1", 1)).as("p1 is now the most recently used").isNotNull();
        c.putPositive("p4", List.of(A), 0);
        assertThat(c.size()).isEqualTo(3);
        assertThat(c.get("p2", 1)).as("p2 was the least recently used").isNull();
        assertThat(c.get("p1", 1)).isNotNull();
        assertThat(c.get("p3", 1)).isNotNull();
        assertThat(c.get("p4", 1)).isNotNull();
    }

    @Test
    @Requirement("REQ-SC-030")
    void aNewAnswerReplacesTheOldOne() {
        AddressCache c = cache(2);
        c.putNegative("p1", 0);
        c.putPositive("p1", List.of(B), 10);
        AddressCache.Resolved e = c.get("p1", 20);
        assertThat(e.negative()).isFalse();
        assertThat(e.uris()).containsExactly(B);
        c.remove("p1");
        assertThat(c.get("p1", 20)).isNull();
    }

    @Test
    void aCacheNeedsAtLeastOneEntry() {
        assertThatThrownBy(() -> cache(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-SC-028")
    void onlyWssUrisWithAHostAreDialled() {
        assertThat(DirectConnector.usable(URI.create("wss://node.example:4443/dc"))).isTrue();
        assertThat(DirectConnector.usable(URI.create("WSS://10.0.0.1"))).isTrue();
        assertThat(DirectConnector.usable(URI.create("ws://node.example:4443"))).isFalse();
        assertThat(DirectConnector.usable(URI.create("https://node.example"))).isFalse();
        assertThat(DirectConnector.usable(URI.create("wss:/no-host"))).isFalse();
        assertThat(DirectConnector.usable(null)).isFalse();
    }
}
