package com.monindo.protocol.bacnet.type;

/**
 * How one entry of a WriteGroup change list is laid out after its channel number.
 *
 * <p>BACnet has one layout, {@link #STANDARD}: the published errata of the standard define it. Some stacks use an
 * older or different one. The library sends and accepts another layout only when the application asks for it.
 */
public enum WriteGroupLayout {

    /** The value in context tag 1, then the optional overriding priority in context tag 2. */
    STANDARD("the standard layout"),

    /** The optional overriding priority in context tag 1, then the value in context tag 2, as bacnet-stack does. */
    PRIORITY_FIRST_TAGGED_VALUE("priority first, then the value in context tag 2 (as bacnet-stack does)"),

    /** The optional overriding priority in context tag 1, then the value without a tag of its own, as BACnet4J does. */
    PRIORITY_FIRST_UNTAGGED_VALUE("priority first, then an untagged value (as BACnet4J does)");

    private final String description;

    WriteGroupLayout(String description) {
        this.description = description;
    }

    /**
     * A short description, for messages and logs.
     *
     * @return the description
     */
    public String description() {
        return description;
    }
}
