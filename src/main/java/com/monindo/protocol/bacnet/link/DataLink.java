package com.monindo.protocol.bacnet.link;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.io.IOException;

/**
 * A data link under a node: it carries NPDUs between devices that are named by a MAC of 1..8 octets
 * ({@link BACnetAddress#link(byte[])}). Give it to {@code BACnetNode.builder().dataLink(..)}; the node owns it from then
 * on, starts it and closes it.
 *
 * <p>The library builds and decodes the NPDU and everything inside it. The link only moves octets. It does not add
 * security: the library treats every peer on it as it treats a peer on a local network, and write policies stay
 * deny-all by default.
 *
 * <p>Threads: {@link #send} and {@link #broadcast} may be called from several threads at once. Neither may call the
 * receiver on the calling thread, and neither should block for long. The receiver may be called from any thread; it
 * processes one NPDU at a time and does not run application code.
 *
 * <p>Arrays: the library overwrites the array it passed to {@link #send} or {@link #broadcast} after the call returns,
 * because it can carry a password. Copy what you keep. The receiver copies the array it is given.
 */
public interface DataLink extends AutoCloseable {

    /** The longest NPDU the library sends or accepts, in octets. A link must carry at least this much. */
    int MAX_NPDU_LENGTH = 1497;

    /**
     * Starts the link. After this call returns, the link hands what it receives to {@code receiver}. Called before any
     * send; called again only after a call that threw.
     *
     * @throws IOException when the link cannot be opened
     */
    void start(Receiver receiver) throws IOException;

    /**
     * Sends an NPDU to one device of this link.
     *
     * @param destination a local data-link address: {@link BACnetAddress#linkMac()} is not {@code null}
     */
    void send(byte[] npdu, BACnetAddress destination) throws IOException;

    /** Sends an NPDU to every other device of this link. */
    void broadcast(byte[] npdu) throws IOException;

    /** Stops the link. The library ignores what the link hands over afterwards. */
    @Override
    void close();

    /** Where a link hands what it receives. */
    @FunctionalInterface
    interface Receiver {

        /**
         * One NPDU from another device. An NPDU longer than {@link #MAX_NPDU_LENGTH}, or a source that is not a local
         * data-link address, is dropped.
         *
         * @param source the sender, as {@link BACnetAddress#link(byte[])}
         */
        void receive(byte[] npdu, BACnetAddress source);
    }
}
