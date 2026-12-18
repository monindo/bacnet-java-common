package com.monindo.protocol.bacnet.link;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.io.IOException;

/**
 * A data link under a node: it carries NPDUs between devices that have a MAC address of 1 to 8 octets
 * ({@link BACnetAddress#link(byte[])}). Implement it to run BACnet over a medium that the library does not have. Give
 * it to {@link com.monindo.protocol.bacnet.node.BACnetNode.Builder#dataLink(DataLink)}: the node then owns it, starts
 * it and closes it.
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

    /** The longest NPDU that the library sends or accepts, 1497 octets. A link must carry NPDUs of this length. */
    int MAX_NPDU_LENGTH = 1497;

    /**
     * Starts the link. After this call returns, the link gives what it receives to {@code receiver}. The node calls
     * this method before it sends; it calls it again only after a call that threw an exception.
     *
     * @param receiver where the link gives the NPDUs that it receives
     * @throws IOException if the link cannot be opened
     */
    void start(Receiver receiver) throws IOException;

    /**
     * Sends an NPDU to one device of this link.
     *
     * @param npdu        the NPDU, at most {@value #MAX_NPDU_LENGTH} octets; the library overwrites the array after the
     *                    call
     * @param destination a local data-link address: {@link BACnetAddress#linkMac()} is not {@code null}
     * @throws IOException if the link cannot send
     */
    void send(byte[] npdu, BACnetAddress destination) throws IOException;

    /**
     * Sends an NPDU to each other device of this link.
     *
     * @param npdu the NPDU, at most {@value #MAX_NPDU_LENGTH} octets; the library overwrites the array after the call
     * @throws IOException if the link cannot send
     */
    void broadcast(byte[] npdu) throws IOException;

    /** Stops the link. The library ignores what the link gives after this call. */
    @Override
    void close();

    /** Where a link gives what it receives. The node supplies it in {@link DataLink#start(Receiver)}. */
    @FunctionalInterface
    interface Receiver {

        /**
         * Takes one NPDU from another device. The node drops an NPDU longer than {@link #MAX_NPDU_LENGTH}, and an NPDU
         * whose source is not a local data-link address.
         *
         * @param npdu   the NPDU; the receiver copies it
         * @param source the sender, as {@link BACnetAddress#link(byte[])} makes it
         */
        void receive(byte[] npdu, BACnetAddress source);
    }
}
