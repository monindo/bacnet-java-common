package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ErrorCodec;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.EncodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.RateLimiter;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.util.List;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;

/**
 * What a node with a Device identity and no server answers: ReadProperty of its Device object, Who-Is and Who-Has.
 * Runs on the receive thread: every answer is built from the configuration alone, under a rate limit.
 */
final class Responder {

    /** ReadProperty, Who-Has, Who-Is. */
    private static final int[] SERVICES_EXECUTED = {12, 33, 34};
    /** ComplexACK header without segmentation: PDU type, invoke id, service choice. */
    private static final int COMPLEX_ACK_HEADER = 3;

    /** How the responder sends, and how it reports. */
    interface Output {
        void unicast(BACnetAddress to, byte[] datagram);

        void broadcast(byte[] datagram);

        void report(Kind kind, BACnetAddress peer, String detail);
    }

    private final DeviceModel device;
    private final DeviceIdentity identity;
    private final DecodeLimits decodeLimits;
    private final RateLimiter replies;
    private final RateLimiter iAm;
    private final Output output;

    Responder(NodeSettings settings, DecodeLimits decodeLimits, BooleanSupplier hasClient, Output output) {
        this.identity = settings.identity();
        this.decodeLimits = decodeLimits;
        this.replies = new RateLimiter(settings.rates().maxRepliesPerSecond());
        this.iAm = new RateLimiter(settings.rates().maxIAmPerSecond());
        this.output = output;
        ObjectIdentifier self = ObjectIdentifier.of(ObjectType.DEVICE, identity.instance());
        boolean[] types = new boolean[(int) ObjectType.DEVICE.value() + 1];
        types[(int) ObjectType.DEVICE.value()] = true;
        this.device = new DeviceModel(new DeviceModel.Settings(identity, DeviceModel.NO_SEGMENTATION, 0,
                settings.timers().segmentTimeout(), settings.timers().apduTimeout(), settings.timers().retries(),
                settings.secureConnect() == null ? null : settings.secureConnect().deviceUuid()),
                () -> List.of(self),
                () -> DeviceModel.services(hasClient.getAsBoolean(), SERVICES_EXECUTED),
                () -> new BACnetValue.BitString(types), () -> 0);
    }

    /** Whether {@code request} is one the responder executes. */
    static boolean executes(Apdu.ConfirmedRequest request) {
        return request.serviceChoice() == ServiceChoice.READ_PROPERTY && !request.segmented();
    }

    void confirmed(BACnetAddress source, Apdu.ConfirmedRequest c) {
        if (c.segmented()) {
            send(source, new Apdu.Abort(true, c.invokeId(), (int) AbortReason.SEGMENTATION_NOT_SUPPORTED.value()));
            return;
        }
        if (!executes(c)) {
            output.report(Kind.REQUEST_REJECTED, source, "confirmed service " + c.serviceChoice());
            send(source, new Apdu.Reject(c.invokeId(), (int) RejectReason.UNRECOGNIZED_SERVICE.value()));
            return;
        }
        PropertyCodec.ReadRequest request;
        try {
            request = PropertyCodec.decodeReadProperty(c.parameters(), decodeLimits);
        } catch (DecodeException e) {
            output.report(Kind.MALFORMED_DATAGRAM, source, "read-property: " + e.getMessage());
            send(source, new Apdu.Reject(c.invokeId(), (int) e.rejectReason().value()));
            return;
        }
        send(source, readProperty(c, request));
    }

    private Apdu readProperty(Apdu.ConfirmedRequest c, PropertyCodec.ReadRequest request) {
        ObjectIdentifier object = request.object();
        boolean wildcard = object.type().equals(ObjectType.DEVICE)
                && object.instance() == ObjectIdentifier.WILDCARD_INSTANCE;
        if (!wildcard && !object.equals(device.identifier())) {
            return error(c, ErrorClass.OBJECT, ErrorCode.UNKNOWN_OBJECT);
        }
        PropertyReference reference = request.reference();
        if (!device.properties().contains(reference.property())) {
            return error(c, ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY);
        }
        BACnetValue value = device.read(reference.property());
        if (reference.arrayIndex().isPresent()) {
            if (!DeviceModel.isArray(reference.property())) {
                return error(c, ErrorClass.PROPERTY, ErrorCode.PROPERTY_IS_NOT_AN_ARRAY);
            }
            List<BACnetValue> elements = ((BACnetValue.ValueList) value).values();
            long index = reference.arrayIndex().getAsLong();
            if (index > elements.size()) {
                return error(c, ErrorClass.PROPERTY, ErrorCode.INVALID_ARRAY_INDEX);
            }
            value = index == 0 ? new BACnetValue.Unsigned(elements.size()) : elements.get((int) index - 1);
        }
        int accepted = ApduCodec.maxApduOctets(c.maxApduCode());
        int capacity = Math.min(accepted < 0 ? DeviceModel.MAX_APDU : accepted, DeviceModel.MAX_APDU);
        try {
            return new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(),
                    PropertyCodec.encodeReadPropertyAck(device.identifier(), reference, value,
                            capacity - COMPLEX_ACK_HEADER));
        } catch (EncodeException e) {
            return new Apdu.Abort(true, c.invokeId(), (int) AbortReason.SEGMENTATION_NOT_SUPPORTED.value());
        }
    }

    private static Apdu.Error error(Apdu.ConfirmedRequest c, ErrorClass errorClass, ErrorCode code) {
        return new Apdu.Error(c.invokeId(), c.serviceChoice(),
                ErrorCodec.encodeError(new BACnetError(errorClass, code)));
    }

    void unconfirmed(BACnetAddress source, Apdu.UnconfirmedRequest u) {
        try {
            if (u.serviceChoice() == ServiceChoice.WHO_IS) {
                DiscoveryCodec.WhoIs whoIs = DiscoveryCodec.decodeWhoIs(u.parameters(), decodeLimits);
                if (inRange(whoIs.low(), whoIs.high())) {
                    announce(source, ServiceChoice.I_AM, DiscoveryCodec.encodeIAm(device.identifier(), DeviceModel.MAX_APDU,
                            DeviceModel.NO_SEGMENTATION, identity.vendorId()));
                }
            } else {
                DiscoveryCodec.WhoHas whoHas = DiscoveryCodec.decodeWhoHas(u.parameters(), decodeLimits);
                boolean me = whoHas.object() != null ? whoHas.object().equals(device.identifier())
                        : device.name().equals(whoHas.name().text());
                if (me && inRange(whoHas.low(), whoHas.high())) {
                    announce(source, ServiceChoice.I_HAVE, DiscoveryCodec.encodeIHave(device.identifier(),
                            device.identifier(), BACnetValue.CharacterString.of(device.name())));
                }
            }
        } catch (DecodeException e) {
            output.report(Kind.MALFORMED_DATAGRAM, source, ServiceChoice.unconfirmedName(u.serviceChoice()) + ": "
                    + e.getMessage());
        }
    }

    private boolean inRange(OptionalLong low, OptionalLong high) {
        return low.isEmpty() || identity.instance() >= low.getAsLong() && identity.instance() <= high.getAsLong();
    }

    /** I-Am and I-Have: a local broadcast, unicast through the router for a requester on a remote network. */
    private void announce(BACnetAddress requester, int service, byte[] parameters) {
        if (!iAm.tryAcquire()) {
            output.report(Kind.RATE_LIMITED, requester, "I-Am rate limit");
            return;
        }
        Apdu.UnconfirmedRequest apdu = new Apdu.UnconfirmedRequest(service, parameters);
        if (requester.isRemote()) {
            output.unicast(requester, Frames.unicast(requester, false, apdu));
        } else {
            output.broadcast(Frames.broadcast(false, apdu));
        }
    }

    private void send(BACnetAddress to, Apdu apdu) {
        reply(to, Frames.unicast(to, false, apdu));
    }

    /** A rate-limited unicast answer: it could be reflected to a spoofed source. */
    void reply(BACnetAddress to, byte[] datagram) {
        if (!replies.tryAcquire()) {
            output.report(Kind.RATE_LIMITED, to, "reply rate limit");
            return;
        }
        output.unicast(to, datagram);
    }
}
