package com.monindo.protocol.bacnet.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Test;

/** One callback lane: order, one drain at a time, its bound and a refusing executor. */
class SerialLaneTest {

    private final Queue<Runnable> submitted = new ArrayDeque<>();
    private final List<Integer> ran = new ArrayList<>();

    @Test
    @Requirement("REQ-CALL-001")
    void tasksRunInOrderInOneDrain() {
        SerialLane lane = new SerialLane(submitted::add);
        lane.execute(() -> ran.add(1));
        lane.execute(() -> ran.add(2));
        assertThat(submitted).hasSize(1);
        submitted.remove().run();
        assertThat(ran).containsExactly(1, 2);
        lane.execute(() -> ran.add(3));
        submitted.remove().run();
        assertThat(ran).containsExactly(1, 2, 3);
    }

    @Test
    void anInlineExecutorAndAReentrantTaskKeepTheOrder() {
        SerialLane lane = new SerialLane(Runnable::run);
        lane.execute(() -> {
            lane.execute(() -> ran.add(2));
            ran.add(1);
        });
        assertThat(ran).containsExactly(1, 2);
    }

    @Test
    void aTaskThatThrowsDoesNotStopTheLane() {
        SerialLane lane = new SerialLane(submitted::add);
        lane.execute(() -> {
            throw new IllegalStateException("boom");
        });
        assertThatThrownBy(() -> submitted.remove().run()).isInstanceOf(IllegalStateException.class);
        lane.execute(() -> ran.add(1));
        submitted.remove().run();
        assertThat(ran).containsExactly(1);
    }

    @Test
    void theLaneIsBoundedAndPassesOnARefusal() {
        SerialLane lane = new SerialLane(submitted::add);
        for (int i = 0; i < SerialLane.CAPACITY; i++) {
            lane.execute(() -> { });
        }
        assertThatThrownBy(() -> lane.execute(() -> { })).isInstanceOf(RejectedExecutionException.class);
        SerialLane refused = new SerialLane(r -> {
            throw new RejectedExecutionException("shut down");
        });
        assertThatThrownBy(() -> refused.execute(() -> { })).isInstanceOf(RejectedExecutionException.class);
        assertThatThrownBy(() -> refused.execute(() -> { })).isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void anExecutorThatFailsOnceDoesNotStopTheLane() {
        java.util.concurrent.atomic.AtomicBoolean broken = new java.util.concurrent.atomic.AtomicBoolean(true);
        SerialLane lane = new SerialLane(r -> {
            if (broken.getAndSet(false)) {
                throw new IllegalStateException("no thread");
            }
            submitted.add(r);
        });
        assertThatThrownBy(() -> lane.execute(() -> ran.add(1))).isInstanceOf(RejectedExecutionException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        lane.execute(() -> ran.add(2));
        submitted.remove().run();
        assertThat(ran).containsExactly(2);
    }

    @Test
    void aTaskThatThrowsOnAnInlineExecutorKeepsTheOthers() {
        SerialLane lane = new SerialLane(Runnable::run);
        assertThatThrownBy(() -> lane.execute(() -> {
            lane.execute(() -> ran.add(1));
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        lane.execute(() -> ran.add(2));
        assertThat(ran).containsExactly(1, 2);
    }
}
