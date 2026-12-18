package com.monindo.protocol.bacnet;

/**
 * The three event transitions of an object: the datatype {@code BACnetEventTransitionBits}. The properties
 * Event_Enable and Acked_Transitions hold one, and so does an event summary.
 *
 * @param toOffnormal bit 0, {@code to-offnormal}: the transition to an off-normal state
 * @param toFault     bit 1, {@code to-fault}: the transition to a fault state
 * @param toNormal    bit 2, {@code to-normal}: the transition back to the normal state
 */
public record EventTransitions(boolean toOffnormal, boolean toFault, boolean toNormal) {

    /** The three transitions set. */
    public static final EventTransitions ALL = new EventTransitions(true, true, true);
    /** No transition set. */
    public static final EventTransitions NONE = new EventTransitions(false, false, false);

    /**
     * The transitions of a bit string. The method ignores the bits after bit 2, which a later revision of the
     * standard can add, and reads a missing bit as clear.
     *
     * @param bits the bit string, bit 0 first
     * @return the transitions
     */
    public static EventTransitions of(BACnetValue.BitString bits) {
        return new EventTransitions(bit(bits, 0), bit(bits, 1), bit(bits, 2));
    }

    private static boolean bit(BACnetValue.BitString bits, int index) {
        return index < bits.length() && bits.get(index);
    }

    /**
     * The bit string of the three transitions, as it is on the wire.
     *
     * @return a bit string of three bits
     */
    public BACnetValue.BitString toBitString() {
        return new BACnetValue.BitString(toOffnormal, toFault, toNormal);
    }
}
