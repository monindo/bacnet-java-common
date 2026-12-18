package com.monindo.protocol.bacnet.node;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * The state of the registration of a foreign device. See {@link BACnetNode#foreignDeviceStatus()}.
 *
 * @param registration the registration that the node has in its settings
 * @param state        the state
 * @param resultCode   the BVLC result code of the refusal, if the state is {@link State#REFUSED}
 */
public record ForeignDeviceStatus(ForeignDevice registration, State state, OptionalInt resultCode) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public ForeignDeviceStatus {
        Objects.requireNonNull(registration, "registration");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(resultCode, "resultCode");
    }

    /** The state of a registration. */
    public enum State {
        /** Not answered yet, or the node is not running. */
        PENDING,
        /** The BBMD accepted the registration. */
        REGISTERED,
        /** The BBMD refused it. The node tries again. */
        REFUSED,
        /** The BBMD did not answer. The node tries again. */
        NO_ANSWER
    }
}
