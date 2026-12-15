package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

/** Fuzzing: the BVLC-SC decoder and the WebSocket frame reader never fail except with their declared exceptions. */
@Requirement({"REQ-SEC-001", "REQ-SEC-002", "REQ-SC-009", "REQ-SC-036"})
class ScDecoderProperties {

    @Provide
    Arbitrary<byte[]> bvlcScHeads() {
        // function 0..0x10, flags 0..0x1f, then two random octets of message id
        return Arbitraries.integers().between(0, 0x10).flatMap(f -> Arbitraries.integers().between(0, 0x1F)
                .map(fl -> new byte[] {(byte) (int) f, (byte) (int) fl, 0x12, 0x34}));
    }

    @Property(tries = 5000)
    void bvlcScDecodeFailsOnlyWithScCodecException(@ForAll @Size(max = 80) byte[] tail,
                                                   @ForAll("bvlcScHeads") byte[] head) {
        byte[] frame = new byte[head.length + tail.length];
        System.arraycopy(head, 0, frame, 0, head.length);
        System.arraycopy(tail, 0, frame, head.length, tail.length);
        try {
            ScMessage m = ScCodec.decode(frame);
            // what decodes must encode back to the very same octets (the codec is a bijection on valid frames)
            assertThat(ScCodec.encode(m)).isEqualTo(frame);
        } catch (ScCodecException expected) {
            assertThat(expected.errorCode()).isBetween(7, 151);
        }
    }

    @Property(tries = 5000)
    void anyOctetsAsAServerOrClientStreamFailOnlyWithIoException(@ForAll @Size(max = 300) byte[] input,
                                                                 @ForAll boolean client) {
        WsConnection ws = new WsConnection(new ByteArrayInputStream(input), new ByteArrayOutputStream(), client, 1600);
        try {
            for (int i = 0; i < 20; i++) {
                if (ws.receive() == null) {
                    break;
                }
            }
        } catch (IOException expected) {
            // protocol violation or end of stream
        }
    }
}
