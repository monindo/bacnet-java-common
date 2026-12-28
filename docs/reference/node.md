# Node reference

`com.monindo.protocol.bacnet.node.BACnetNode` is one BACnet node: one socket, one transaction manager and one
Device identity. The client and the server of one application can share it. Without a shared node, each builds its
own.

## Methods

| Method | Result |
|---|---|
| `BACnetNode.builder()` | a builder; choose a network binding before `build()` |
| `start()` | opens the link; does nothing when it is open; `BACnetTransportException` when it cannot bind |
| `isRunning()` | true while the link is open |
| `localAddress()` | the bound BACnet/IP endpoint; empty before `start()`, after `close()`, on BACnet/SC and on a virtual network |
| `device()` | the Device identifier; empty without `device(..)` |
| `communicationState()` | what DeviceCommunicationControl allows now |
| `foreignDeviceStatus()` | the state of the registration with a BBMD; empty without `foreignDevice(..)` |
| `networkNumber()` | the configured network number, or the learned one; empty when unknown; on a virtual node, the number of its virtual network |
| `broadcastDistributionTable()`, `foreignDeviceTable()` | the tables of a BBMD; empty without `bbmd(..)` |
| `suppressedDiagnosticEvents()` | diagnostic events of the node that were not delivered: over `maxDiagnosticEventsPerSecond`, or refused by the callback executor |
| `close()` | closes the client and the server on the node, then the link and the threads of the node |

## Builder settings

| Setting | Default | Meaning |
|---|---|---|
| `bindAddress(InetAddress)`, `bindAllInterfaces()` | none: one is required | an IPv6 address [makes a BACnet/IPv6 node](../how-to/use-bacnet-ipv6.md); all interfaces is IPv4 |
| `multicastGroup(InetAddress)` | `ff02::bac0` | BACnet/IPv6 only |
| `secureConnect(SecureConnect)` | none | BACnet/SC instead of BACnet/IP |
| `foreignDevice(ForeignDevice)` | none | [registers with a BBMD](../how-to/register-foreign-device.md) of another subnet; BACnet/IP only; time-to-live 30 to 65535 s |
| `bbmd(BbmdSettings)` | none | [makes the node the BBMD of its subnet](../how-to/run-a-bbmd.md); BACnet/IP and one bind address; not with `foreignDevice(..)` |
| `networkNumber(int)` | none | [the number of the local network](../how-to/set-the-network-number.md), 1 to 65534 |
| `port(int)` | 47808 | 0 = ephemeral, for tests |
| `broadcastAddress(InetAddress)`, `broadcastPort(int)` | broadcast address of the interface; the local port | destination of broadcasts |
| `device(int, String)` | none | instance (0..4194302) and Object_Name; needs `vendor(..)` |
| `vendor(int, String)` | none | Vendor_Identifier and Vendor_Name |
| `modelName(String)` | `bacnet-node` | Model_Name |
| `firmwareRevision(String)`, `applicationSoftwareVersion(String)` | the library version | Device properties |
| `description(String)`, `location(String)` | none | optional Device properties |
| `apduTimeout(Duration)` | 3 s | wait for an answer |
| `retries(int)` | 3 | retransmissions |
| `segmentTimeout(Duration)` | `apduTimeout` | wait for a Segment-ACK; the wait for the next segment is four times this time |
| `limits(NodeLimits)` | `NodeLimits.defaults()` | bounds of transactions, decoders and replies |
| `dataLink(DataLink)` | none | runs the node on [a data link of your application](../how-to/add-a-data-link.md); replaces the bind address and `secureConnect` |
| `routeTo(VirtualNetwork)` | none | makes the node the gateway of [a virtual network](virtual-network.md); needs `networkNumber(..)`; not on BACnet/IPv6 |
| `virtualNetwork(VirtualNetwork)`, `virtualNetwork(VirtualNetwork, byte[])` | none | makes the node [a virtual device](virtual-network.md) on that network; replaces the link settings |
| `callbackExecutor(Executor)`, `scheduler(..)`, `threadFactory(..)` | owned by the node | threads |
| `diagnosticListener(DiagnosticListener)` | none | events that belong to no client or server |
| `anomalyReports(boolean)` | `false` | log a [report of each protocol anomaly](anomaly-reports.md) of the node, of its client and of its server |

## `NodeLimits`

| Setting | Default |
|---|---|
| `maxApduLengthAccepted` | 1476 |
| `maxSegmentsAccepted` | 64 |
| `windowSize` | 16 |
| `maxInFlightPerDevice`, `maxQueuedPerDevice` | 8, 64 |
| `maxInFlightTotal` | 512 |
| `maxNestingDepth`, `maxDecodedValues` | 32, 10 000 |
| `breakerThreshold`, `breakerOpenDuration` | 5, 30 s |
| `maxRepliesPerSecond`, `maxIAmPerSecond` | 20, 10 |
| `maxDiagnosticEventsPerSecond` | 100 |

All devices together hold at most 4096 waiting requests, or `maxQueuedPerDevice` when it is larger. No setting of the
node changes this bound. It applies to the client and the server on the node together.

## Roles

- A node takes at most one client and one server. A second one fails with `IllegalStateException` when it starts.
- `close()` of a client or a server leaves a shared node open.
- With a shared node, the builder of a client or a server refuses the settings that the node provides.
- A server needs a node with `device(..)`.
- On a BACnet/SC node, build the server before anything starts the node.

## Answers of a node without a server

A node with `device(..)` and no server answers:

- ReadProperty of its Device object;
- Who-Is and Who-Has.

It rejects other confirmed requests with `unrecognized-service`. A node without `device(..)` answers none of these.

A node, with or without a server, gives no answer to a confirmed request that it receives in a broadcast, local or
global. It counts the request as a dropped datagram.

## Communication control

DeviceCommunicationControl reaches the server. The state applies to the whole node.

| State | Effect |
|---|---|
| `ENABLED` | normal operation |
| `INITIATION_DISABLED` | requests and broadcasts of the client fail; the node still answers |
| `DISABLED` | as above; the node processes only DeviceCommunicationControl and ReinitializeDevice |

## Broadcast reception

On Linux and macOS, a socket bound to one address receives no broadcast. A node bound to one address and a fixed
port therefore opens two more sockets that only receive:

| Socket | Keeps the senders | It receives |
|---|---|---|
| broadcast address of the interface | outside the subnet of the interface | directed broadcasts, for example from a remote BBMD |
| wildcard address (`0.0.0.0`) | inside that subnet | directed broadcasts and `255.255.255.255` |

The wildcard socket also receives what such a sender sends to another address of the host. Restrict sources with the
host firewall when that matters.

A second node of the same host, on another interface and the same port, cannot open its wildcard socket. It then
receives the directed broadcasts of its interface, but not `255.255.255.255`, and it reports this as a network error.

With `port(0)`, the node does not open these sockets.
