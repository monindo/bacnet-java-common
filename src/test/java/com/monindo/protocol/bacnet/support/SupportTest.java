package com.monindo.protocol.bacnet.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

/** The diagnostics emitter and the rate limiter shared by the client and the server. */
class SupportTest {

    private static final Executor DIRECT = Runnable::run;

    // ---- --------------------------------------------------------------------------

    @Test
    @Requirement("SEC-ERR-001")
    void diagnosticsAreSanitisedBoundedAndRateLimited() {
        List<DiagnosticEvent> events = new ArrayList<>();
        java.util.concurrent.atomic.LongAdder suppressed = new java.util.concurrent.atomic.LongAdder();
        java.util.concurrent.atomic.LongAdder failures = new java.util.concurrent.atomic.LongAdder();
        Diagnostics d = new Diagnostics(events::add, DIRECT, suppressed::increment, failures::increment, 2);
        d.emit(DiagnosticEvent.Kind.MALFORMED_DATAGRAM, null, "line\nbreak\u001b[31m‮" + "x".repeat(400));
        d.emit(DiagnosticEvent.Kind.MALFORMED_DATAGRAM, null, null);
        d.emit(DiagnosticEvent.Kind.MALFORMED_DATAGRAM, null, "suppressed");
        assertThat(events).hasSize(2);
        String detail = events.get(0).detail();
        assertThat(detail).doesNotContain("\n").doesNotContain("\u001b").doesNotContain("‮")
                .contains("\\u000a").endsWith("...");
        assertThat(detail.length()).isLessThanOrEqualTo(Diagnostics.MAX_DETAIL + 3);
        assertThat(events.get(1).detail()).isEmpty();
        assertThat(suppressed.sum()).isEqualTo(1);

        Diagnostics failing = new Diagnostics(e -> {
            throw new IllegalStateException("listener bug");
        }, DIRECT, suppressed::increment, failures::increment, 10);
        failing.emit(DiagnosticEvent.Kind.STATE_CHANGED, null, "x");
        assertThat(failures.sum()).isEqualTo(1);

        Diagnostics logging = new Diagnostics(null, DIRECT, suppressed::increment, failures::increment, 10);
        for (DiagnosticEvent.Kind k : DiagnosticEvent.Kind.values()) {
            logging.emit(k, null, "to System.Logger");
        }
        logging.callbackFailed("test");
        assertThat(failures.sum()).isEqualTo(2);
    }

    @Test
    void rateLimiter() {
        RateLimiter r = new RateLimiter(3);
        assertThat(r.tryAcquire()).isTrue();
        assertThat(r.tryAcquire()).isTrue();
        assertThat(r.tryAcquire()).isTrue();
        assertThat(r.tryAcquire()).isFalse();
        assertThatThrownBy(() -> new RateLimiter(0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
