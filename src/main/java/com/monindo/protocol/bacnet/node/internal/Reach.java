package com.monindo.protocol.bacnet.node.internal;

/** To whom a message that a node received was sent. */
public enum Reach {
    /** To this node alone. */
    UNICAST,
    /** To every station of the network; also when the data link does not tell. */
    BROADCAST,
    /** To every station of every network. */
    GLOBAL_BROADCAST
}
