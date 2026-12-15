package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.DecodeException;
import java.util.Arrays;
import java.util.Random;

/**
 * Shared checks of the codec tests: the reject reason, and no exception other than DecodeException.
 */
final class DecodeChecks {

    private DecodeChecks() {
    }

    static RejectReason reason(ServiceRoundTripTest.Decoder decoder, byte[] params) {
        try {
            decoder.decode(params);
        } catch (DecodeException e) {
            return e.rejectReason();
        }
        throw new AssertionError("decoded");
    }

    /** Every prefix and every single-octet mutation either decodes or fails with a DecodeException, nothing else. */
    static void onlyDecodeExceptions(byte[] full, ServiceRoundTripTest.Decoder decoder) {
        for (int n = 0; n < full.length; n++) {
            tryDecode(decoder, Arrays.copyOf(full, n));
        }
        Random random = new Random(42);
        for (int i = 0; i < 3000; i++) {
            byte[] b = full.clone();
            if (b.length > 0) {
                b[random.nextInt(b.length)] = (byte) random.nextInt(256);
            }
            tryDecode(decoder, b);
        }
    }

    private static void tryDecode(ServiceRoundTripTest.Decoder decoder, byte[] params) {
        try {
            decoder.decode(params);
        } catch (DecodeException expected) {
            // refused: fine
        }
    }
}
