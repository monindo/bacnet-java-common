package com.monindo.protocol.bacnet.node;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * Where the registration of a foreign device stands.
 *
 * @param registration what the node was configured with
 * @param state        the state
 * @param resultCode   the BVLC result code the BBMD refused with, when {@link State#REFUSED}
 */
public record ForeignDeviceStatus(ForeignDevice registration, State state, OptionalInt resultCode) {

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
