package com.monindo.protocol.bacnet;

/**
 * The three event transitions (BACnetEventTransitionBits: to-offnormal, to-fault, to-normal, in that bit order), as
 * used for acknowledged transitions and for the event enable of an object.
 */
public record EventTransitions(boolean toOffnormal, boolean toFault, boolean toNormal) {

    /** Every transition set. */
    public static final EventTransitions ALL = new EventTransitions(true, true, true);
    /** No transition set. */
    public static final EventTransitions NONE = new EventTransitions(false, false, false);

    /**
     * The transitions of a bit string. Bits past the third (a newer revision) are ignored; missing bits read as
     * clear.
     */
    public static EventTransitions of(BACnetValue.BitString bits) {
        return new EventTransitions(bit(bits, 0), bit(bits, 1), bit(bits, 2));
    }

    private static boolean bit(BACnetValue.BitString bits, int index) {
        return index < bits.length() && bits.get(index);
    }

    /** The three-bit string sent on the wire. */
    public BACnetValue.BitString toBitString() {
        return new BACnetValue.BitString(toOffnormal, toFault, toNormal);
    }
}
