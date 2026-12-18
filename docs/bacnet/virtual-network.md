# Virtual network reference

`com.monindo.protocol.bacnet.node.VirtualNetwork` is a BACnet network inside the application. It has a network
number and MAC addresses, but no wire. A gateway uses it to show each device of another protocol as one BACnet
device.

Two kinds of node use it:

| Node | Builder | Role |
|---|---|---|
| Gateway node | `BACnetNode.builder()` with a link, `networkNumber(..)` and `routeTo(network)` | a BACnet router between its own network and the virtual network; it keeps its own Device object on its own network |
| Virtual node | `BACnetNode.builder().virtualNetwork(network)` | one virtual device: its own Device object, MAC, transactions and communication state |

Each virtual device takes its own server (`BACnetServer`, bacnet-java-server). A client on the real network, or
behind other routers, reaches a virtual device with the virtual network number and the MAC of the device.

## Methods

| Method | Result |
|---|---|
| `VirtualNetwork.builder(int)` | a builder for the network number, 1 to 65534; the number must be unique on the internetwork |
| `networkNumber()` | the network number |
| `deviceCount()` | the virtual nodes that are on the network now |
| `droppedFrames()` | frames dropped because a queue was full: a queue of the network, or the router's I-Am queue |
| `close()` | stops the threads of the network; close the nodes first |

## Builder settings

| Setting | Default | Range | Meaning |
|---|---|---|---|
| `maxDevices(int)` | 1000 | 1 to 65535 | the most virtual nodes on the network |
| `maxIAmPerSecond(int)` | 250 | 1 to 10000 | the most I-Am and I-Have that leave the network per second |
| `maxQueuedFrames(int)` | 10000 | 16 to 1000000 | frames that wait for delivery on the whole network |
| `deliveryThreads(int)` | 2 | 1 to 64 | threads that deliver frames to the nodes |
| `callbackThreads(int)` | 4 | 1 to 64 | the callback executor that the virtual nodes share |
| `requestThreads(int)` | 4 | 1 to 256 | threads that execute the confirmed requests of all the virtual servers |
| `threadFactory(ThreadFactory)` | daemon threads `bacnet-vnet-<n>-...` | | the factory of the network's threads |

## Threads

The network owns `deliveryThreads + callbackThreads + requestThreads + 1` threads (11 with the defaults). The last
one is the scheduler that the virtual nodes share. The number does not grow with the number of devices: a virtual
node, and a server on it, start no thread of their own.

## Node settings

| Setting | Rule |
|---|---|
| `routeTo(VirtualNetwork)` | needs `networkNumber(..)`; BACnet/IP, BACnet/SC or a data link, not BACnet/IPv6; one gateway per virtual network |
| `virtualNetwork(VirtualNetwork)` | the MAC is the device instance in 3 octets, most significant octet first |
| `virtualNetwork(VirtualNetwork, byte[])` | a MAC of 1 to 6 octets, unique on the network |
| with `virtualNetwork(..)` | needs `device(..)` and `vendor(..)`; refuses a bind address, `secureConnect(..)`, `dataLink(..)`, `foreignDevice(..)`, `bbmd(..)`, `routeTo(..)` and `networkNumber(..)` |

`start()` of a virtual node fails with `BACnetTransportException` in these cases:

| Cause | Message after "cannot join the virtual network: " |
|---|---|
| the MAC is already used | `MAC 001389 is already used on virtual network 2001 by device instance 5001` |
| the MAC is the router's | `MAC 400000 is the router's on virtual network 2001` |
| another virtual node has the same device instance, with any MAC | `device instance 5001 is already on virtual network 2001` |
| the gateway's Device object has the same instance | `device instance 4100 is the gateway's own` |
| the network holds `maxDevices` nodes | `virtual network 2001 is full: it holds maxDevices, 1000 devices` |
| the network is closed | `virtual network 2001 is closed` |

`start()` of the gateway node fails in the same way when a virtual node already has the gateway's device instance.
`close()` of a virtual node frees its MAC and its device instance.

## What reaches which device

| Message from the real network | Delivered to |
|---|---|
| a local broadcast, for example a Who-Is without a network number | the gateway node only |
| a global broadcast | the gateway node and every virtual device |
| a broadcast to the virtual network | every virtual device |
| a message to the virtual network and a MAC | that virtual device |

Every answer of a virtual device carries the virtual network number and its MAC as source. A virtual device
announces a maximum APDU of 1476 octets.

The answers to one global Who-Is leave at `maxIAmPerSecond`. They wait in a queue of `maxDevices + 64` entries;
the router drops what does not fit.

## Network messages of the gateway node

| Event or message | The gateway node |
|---|---|
| start | sends I-Am-Router-To-Network (the virtual network) and Network-Number-Is on its own network, and I-Am-Router-To-Network (its own network) on the virtual network |
| Who-Is-Router-To-Network, without a network or for the virtual network | answers I-Am-Router-To-Network with the virtual network |
| Who-Is-Router-To-Network for another network | does not answer |
| What-Is-Network-Number | answers Network-Number-Is with the configured number |
| Initialize-Routing-Table | answers with its routing table and changes nothing |
| I-Am-Router-To-Network from another router | learns the networks behind it, at most 1024 |
| a message for a network that it does not know | Reject-Message-To-Network, reason 1, to a unicast; nothing to a broadcast |
| a message for a network that a router announced as busy | Reject-Message-To-Network, reason 2 |
| an unknown network message type addressed to it | Reject-Message-To-Network, reason 3 |
| a message too long for the outgoing port | Reject-Message-To-Network, reason 4 |
| a hop count that reaches 0 | discards the message |
| a source network that is one of its own networks | discards the message: it comes back, or its origin is forged |

The gateway node answers at most 10 network messages per second on each network. DeviceCommunicationControl of the
gateway's Device object does not stop the routing.

## Discarded messages

A discarded message gets no answer. The gateway node counts it as a dropped datagram and raises a `ROUTING_DISCARD`
diagnostic event, once per peer and reason and minute. The event goes to the server on the node, else to the client,
else to the node's own `diagnosticListener`. The detail says why:

| Detail | Cause |
|---|---|
| `SNET 100 is a network of this router: a loop, or a forged source` | a message comes back with one of the gateway's own networks as source. Another router sent it back, or a host forged it |
| `hop count reached 0 on the way to network 2001` | the message passed too many routers |
| `no device with MAC 00abcd on virtual network 2001` | no virtual node has that MAC |
| `network 300 is on the port that the message came from` | the message must not go back to the network it came from |
| `the source has no MAC that an answer from network 2001 can use` | the sender has no MAC that fits in a routed message |
| `the I-Am queue of virtual network 2001 is full` | too many I-Am and I-Have answers wait for `maxIAmPerSecond` |
| `DADR is no address of network 100` | a virtual device sent to a MAC that is not an address of the gateway's network |

A malformed network message raises `MALFORMED_DATAGRAM`. A send that fails raises `NETWORK_ERROR`.

## Requester address

A server on a virtual node uses the original requester for its address policies. The requester is known only when
the request comes from the gateway's own BACnet/IPv4 network: the source address of the routed message then holds the
IP address and the port of the requester. For other requests, address policies see no requester and refuse.
