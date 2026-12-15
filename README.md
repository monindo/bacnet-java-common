# bacnet-common

The common layer of a BACnet library for Java 21 or later. It holds what the client and the server share: the value
and identifier types, the exceptions, the enumerations, the codecs, the transports and the transaction state machine.
It has no runtime dependency outside the JDK. Licence: AGPL-3.0-only (see [LICENSE](LICENSE) and [NOTICE](NOTICE)).

The library has three repositories:

| Repository | Maven artifact | Content |
|---|---|---|
| bacnet-java-common | `com.monindo.protocol:bacnet-common` | values, identifiers, exceptions, enumerations; codecs, transports, transaction state machine; the node that a client and a server share |
| bacnet-java-client | `com.monindo.protocol:bacnet-client` | the client (`BACnetClient`) |
| bacnet-java-server | `com.monindo.protocol:bacnet-server` | the server (`BACnetServer`) |

Applications depend on bacnet-client or bacnet-server. Both bring this module with them.

Status: in development, no stable version yet.

## What it does

- Values, identifiers and exceptions, and typed Java records for the constructed datatypes.
- A BACnet node on BACnet/IP (IPv4), BACnet/IPv6 or BACnet/SC (TLS 1.3 with mutual authentication, failover hub and
  direct connections). A client and a server can share one node.
- The node can be a BBMD or a foreign device on BACnet/IP.
- Conversion of values to and from JSON, and EDE point lists.
- An interface for a transport of your own, and an in-memory network for tests.
- Diagnostic events, with a limit on every queue, cache and decoder.

The node does not route between BACnet networks and does not support MS/TP. The BACnet/SC hub function and the listener
for direct connections are in bacnet-server.

Applications can use the packages `com.monindo.protocol.bacnet`, `.diagnostics`, `.ede`, `.json`, `.link`, `.node` and
`.type`. The codecs, the transports and the state machine are visible only to the client and server modules.

## Building

You need JDK 21 or later and Maven 3.9 or later.

```
mvn -B install
```

Install this module before you build bacnet-client or bacnet-server.

## Security

BACnet/IP has no authentication and no encryption. Run the client or the server built on this library only on a
segmented building-automation network, and restrict the hosts that can reach the BACnet port with a firewall. Use
BACnet/SC when the network cannot be trusted. The project does not claim IEC 62443 compliance or certification.

To report a vulnerability, read [SECURITY.md](SECURITY.md).

## Documentation

[docs/README.md](docs/README.md) lists every document. To build the project, report a bug or ask for a
feature, read [CONTRIBUTING.md](CONTRIBUTING.md).
