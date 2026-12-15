package com.monindo.protocol.bacnet.tsm;

import com.monindo.protocol.bacnet.BACnetAddress;

/** What the transaction manager reports to the client's diagnostics and statistics. */
public interface TsmEvents {

    void retry(BACnetAddress peer, int attempt);

    void timeout(BACnetAddress peer);

    void unsolicitedResponse(BACnetAddress peer, String what);

    void serviceMismatch(BACnetAddress peer, int expected, int received);

    void segmentationFailure(BACnetAddress peer, String what);

    void breaker(BACnetAddress peer, boolean open);

    void overload(BACnetAddress peer, String what);

    void sent();

    void sendFailed(BACnetAddress peer, Exception e);
}
