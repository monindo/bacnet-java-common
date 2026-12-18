package com.monindo.protocol.bacnet.node;

import com.monindo.protocol.bacnet.node.internal.DefaultVirtualNetwork;
import java.util.Objects;
import java.util.concurrent.ThreadFactory;

/**
 * A BACnet network inside the application: it has a network number and MAC addresses, but no wire. A gateway uses
 * it to show each device of another protocol as one BACnet device.
 *
 * <ol>
 *   <li>Build the network.</li>
 *   <li>Put one node on the real network, and make it the router to this network:
 *       {@link BACnetNode.Builder#routeTo(VirtualNetwork)}.</li>
 *   <li>Give each virtual device its own node, with {@link BACnetNode.Builder#virtualNetwork(VirtualNetwork)}, and
 *       its own server.</li>
 * </ol>
 *
 * {@snippet class=JavadocSnippetsTest region=virtual-network}
 *
 * <p>Clients on the real network, or behind other routers, reach a virtual device by the network number and its
 * MAC address, as they reach a device behind any BACnet router.
 *
 * <p>The network owns a fixed set of threads that all its nodes and servers share: the number of threads does not
 * grow with the number of devices. {@link #close()} stops them; close the nodes first.
 */
public sealed interface VirtualNetwork extends AutoCloseable permits DefaultVirtualNetwork {

    /**
     * Starts the settings of a virtual network.
     *
     * @param networkNumber the network number, 1 to 65534, unique on the BACnet internetwork
     * @return a new builder
     * @throws IllegalArgumentException if the number is out of range
     */
    static Builder builder(int networkNumber) {
        return new Builder(networkNumber);
    }

    /**
     * The network number.
     *
     * @return 1 to 65534
     */
    int networkNumber();

    /**
     * The number of virtual devices on the network now.
     *
     * @return the number of nodes on the network
     */
    int deviceCount();

    /**
     * The number of frames that the network dropped because a queue was full.
     *
     * @return the number of frames, since the network was built
     */
    long droppedFrames();

    /** Stops the shared threads. The nodes still on the network stop to receive. A second call does nothing. */
    @Override
    void close();

    /** The builder of a {@link VirtualNetwork}. Each method checks its argument at once. A builder is not thread-safe. */
    final class Builder {
        private final int networkNumber;
        private int maxDevices = 1000;
        private int maxIAmPerSecond = 250;
        private int maxQueuedFrames = 10_000;
        private int deliveryThreads = 2;
        private int callbackThreads = 4;
        private int requestThreads = 4;
        private ThreadFactory threadFactory;

        private Builder(int networkNumber) {
            if (networkNumber < 1 || networkNumber > 0xFFFE) {
                throw new IllegalArgumentException("network number out of range 1..65534: " + networkNumber);
            }
            this.networkNumber = networkNumber;
        }

        /**
         * Sets the largest number of virtual devices on the network. Default 1000.
         *
         * @param max 1 to 65535
         * @return this builder
         * @throws IllegalArgumentException if {@code max} is out of range
         */
        public Builder maxDevices(int max) {
            this.maxDevices = range(max, 1, 0xFFFF, "maxDevices");
            return this;
        }

        /**
         * Sets the largest number of I-Am and I-Have answers a second that the router sends from this network to the
         * real network. The answers to one global Who-Is wait in a queue and leave at this rate. Default 250.
         *
         * @param max 1 to 10000
         * @return this builder
         * @throws IllegalArgumentException if {@code max} is out of range
         */
        public Builder maxIAmPerSecond(int max) {
            this.maxIAmPerSecond = range(max, 1, 10_000, "maxIAmPerSecond");
            return this;
        }

        /**
         * Sets the largest number of frames that wait for delivery on the whole network. Default 10000.
         *
         * @param max 16 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code max} is out of range
         */
        public Builder maxQueuedFrames(int max) {
            this.maxQueuedFrames = range(max, 16, 1_000_000, "maxQueuedFrames");
            return this;
        }

        /**
         * Sets the number of threads that deliver frames to the nodes. Default 2.
         *
         * @param count 1 to 64
         * @return this builder
         * @throws IllegalArgumentException if {@code count} is out of range
         */
        public Builder deliveryThreads(int count) {
            this.deliveryThreads = range(count, 1, 64, "deliveryThreads");
            return this;
        }

        /**
         * Sets the number of threads of the callback executor that the virtual nodes share. Default 4.
         *
         * @param count 1 to 64
         * @return this builder
         * @throws IllegalArgumentException if {@code count} is out of range
         */
        public Builder callbackThreads(int count) {
            this.callbackThreads = range(count, 1, 64, "callbackThreads");
            return this;
        }

        /**
         * Sets the number of threads that execute the confirmed requests of all the virtual servers. Default 4.
         *
         * @param count 1 to 256
         * @return this builder
         * @throws IllegalArgumentException if {@code count} is out of range
         */
        public Builder requestThreads(int count) {
            this.requestThreads = range(count, 1, 256, "requestThreads");
            return this;
        }

        /**
         * Sets the factory of the threads of the network. Default: daemon threads named
         * {@code bacnet-vnet-}<i>n</i>{@code -...}.
         *
         * @param factory the thread factory
         * @return this builder
         */
        public Builder threadFactory(ThreadFactory factory) {
            this.threadFactory = Objects.requireNonNull(factory, "factory");
            return this;
        }

        /**
         * Makes the network and starts its threads.
         *
         * @return the network
         */
        public VirtualNetwork build() {
            return new DefaultVirtualNetwork(networkNumber, maxDevices, maxIAmPerSecond, maxQueuedFrames,
                    deliveryThreads, callbackThreads, requestThreads, threadFactory);
        }

        private static int range(int value, int min, int max, String what) {
            if (value < min || value > max) {
                throw new IllegalArgumentException(what + " out of range " + min + ".." + max + ": " + value);
            }
            return value;
        }
    }
}
