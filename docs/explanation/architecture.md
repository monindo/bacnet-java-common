# Architecture

bacnet-java-common holds what the BACnet/IP client (bacnet-java-client) and server (bacnet-java-server) share: the
value and identifier types, the exceptions and generated enumerations, the codecs, the BACnet/IP transport, the
transaction state machine and the diagnostics emitter.

## Repositories and modules

| Repository | JPMS module | Exported packages | Internal packages |
|---|---|---|---|
| bacnet-java-common | `com.monindo.protocol.bacnet.common` | `com.monindo.protocol.bacnet` (values, identifiers, exceptions, generated enumerations), `.diagnostics`, `.ede`, `.json`, `.link`, `.node`, `.type` | `.codec`, `.network`, `.transport`, `.transport.sc`, `.apdu`, `.tsm`, `.support`, `.node.internal`: exported only to the client and server modules |
| bacnet-java-client | `com.monindo.protocol.bacnet.client` | `com.monindo.protocol.bacnet.client` | `.client.internal` |
| bacnet-java-server | `com.monindo.protocol.bacnet.server` | `com.monindo.protocol.bacnet.server` | `.server.internal` |

The client and server modules `requires transitive` the common module, so an application that requires either gets
the common API too. Applications cannot reach the common internals: the qualified exports name only the two sibling
modules. Each repository's `ModuleDescriptorTest` checks its descriptor.

## Layers

```
bacnet-java-client / bacnet-java-server   roles on a node
                   │
                   ▼
               BACnetNode (receive path, dispatch, Device object, responder)               .node       exported
                   │
                   ▼
               TransactionManager (invoke ids, retries, breaker, segmentation reassembly)   .tsm        internal
                   │
                   ▼
               service codecs / ApduCodec   NpduCodec   BvlcCodec   ValueCodec / TagCodec / ParamReader
                   │                  .apdu            .network    .transport  .codec                    internal
                   ▼
               UdpTransport (DatagramChannel, one receive thread)   .transport                         internal
               Diagnostics, RateLimiter                              .support                           internal
```

## Receive path (decoding)

`UdpTransport` reads datagrams into a buffer of 1508 octets on one receive thread per socket. A node bound to one
interface has three sockets (unicast, and two for broadcasts); they hand datagrams to the node one at a time.

1. Datagrams from the socket's own address and port are dropped; larger than 1507 octets are dropped.
2. `BvlcCodec`: type 0x81, declared length = datagram length (else drop). BBMD functions are
   recognised so that the owner can send the non-BBMD NAK. Forwarded-NPDU gives the originator address.
3. `NpduCodec`: version 1, reserved bits, address lengths. Network-layer messages and NPDUs addressed to a remote
   network are recognised so that the owner ignores them.
4. `ApduCodec`: the eight PDU types; reserved types and trailing octets after fixed-size PDUs are refused.
5. The node gives the APDU to the role it is for: notifications and I-Have to the client; I-Am to both roles; other
   requests to the server; answers to the `TransactionManager`. Without a server, its responder answers discovery and ReadProperty of
   the Device object ([node reference](../reference/node.md)).
   When the server has an object that takes the event notifications of other devices, both roles get them, and the
   server answers the confirmed ones.
   A confirmed request is for one device. The node drops one that arrived in a broadcast and counts it: no role
   gets it, and it gets no answer. On a data link of the application, the node knows only the global broadcast.

Any `DecodeException` drops the datagram. Decoders fail only with this checked exception and iterate instead of
recursing on peer data.

## Transactions (`TransactionManager`)

`TransactionManager` keeps per-peer state: 256 invoke-id slots, a bounded wait queue, in-flight counters and the
breaker. One invoke-id counter serves every peer and starts at random, so a new request never repeats the invoke id
of the previous one to the same peer. All state is guarded by one lock; sends and completions happen after the lock is released.
A response must match the peer address, the invoke id and (SimpleACK, ComplexACK, Error) the service choice.
Retries resend the identical datagram. A segmented ComplexACK is reassembled into a buffer bounded by
`maxSegmentsAccepted × maxApduLengthAccepted`: segment 0 is acknowledged at once, then every `actualWindow` segments
and the last one; a gap gets a negative Segment-ACK; overflow or a stalled answer sends Abort to the peer.
A segment that the transaction already has from the current window is a duplicate: it is discarded without an
answer, and only as many duplicates as the window size bring one negative Segment-ACK. The next segment is awaited
for four segment timeouts, as the standard says; only a segment in order restarts this wait.

A request longer than the peer's APDU is sent in segments when the caller passes a `Segmentation` that receives them
(as the standard defines it), in at most `maxSegmentsAccepted` segments of `maxApdu - 6` octets. Segment 0 goes
alone; each server Segment-ACK names the last segment received in order and the window (capped at `windowSize`);
the next window follows. A negative Segment-ACK resends from the segment after the one it names. A Segment-ACK that
acknowledges no new segment is a duplicate, positive or negative: it sends nothing, and the timer and the retries
stay as they are. A segment timeout resends the window, at most `retries` times without progress, then Abort
`TSM_TIMEOUT`. So a burst of negative Segment-ACKs for one lost segment costs nothing. Once every segment is
acknowledged the answer is awaited for one APDU timeout, without resending.
Sensitive requests have each segment datagram overwritten once sent.


The bounds come from an internal `TsmLimits` record: the client derives it from its `ClientLimits`, the server uses
`TsmLimits.defaults()` for its confirmed COV notifications.

## Diagnostics

`support.Diagnostics` emits `DiagnosticEvent`s on the owner's callback executor: rate-limited per kind, details
bounded and escaped, listener failures isolated and counted; without a listener, events go to `System.Logger`.
`support.RateLimiter` is the token bucket used for every rate limit of the client and the server.

