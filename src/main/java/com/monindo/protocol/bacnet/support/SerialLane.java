package com.monindo.protocol.bacnet.support;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Runs tasks one at a time, in the order given, on a shared executor: one kind of application callback keeps its order
 * and a slow one does not hold the executor's other threads. The queue is bounded. Shared by the client and the server
 * (not exported).
 */
public final class SerialLane implements Executor {

    /** The most tasks a lane holds. */
    public static final int CAPACITY = 10_000;

    private final Executor executor;
    private final Queue<Runnable> waiting = new ArrayDeque<>();
    /** Whether a drain task is submitted or running. */
    private boolean draining;

    public SerialLane(Executor executor) {
        this.executor = executor;
    }

    /** @throws RejectedExecutionException when the lane is full or the executor refuses work */
    @Override
    public void execute(Runnable task) {
        synchronized (waiting) {
            if (waiting.size() >= CAPACITY) {
                throw new RejectedExecutionException("callback lane full");
            }
            waiting.add(task);
            if (draining) {
                return;
            }
            draining = true;
        }
        try {
            executor.execute(this::drain);
        } catch (RejectedExecutionException e) {
            synchronized (waiting) {
                draining = false;
                waiting.clear(); // the executor is shut down: nothing will run
            }
            throw e;
        }
    }

    private void drain() {
        boolean done = false;
        try {
            while (true) {
                Runnable next;
                synchronized (waiting) {
                    next = waiting.poll();
                    if (next == null) {
                        draining = false;
                        done = true;
                        return;
                    }
                }
                next.run();
            }
        } finally {
            if (!done) {
                // a task threw: the next call starts a new drain for what is left
                synchronized (waiting) {
                    draining = false;
                }
            }
        }
    }
}
