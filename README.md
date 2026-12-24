# bacnet-java-common

[![Maven](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fbacnet-common%2Fmaven-metadata.xml&label=maven.monindo.com)](https://maven.monindo.com/com/monindo/protocol/bacnet-common/maven-metadata.xml)
[![Javadoc](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fbacnet-common%2Fmaven-metadata.xml&label=Javadoc&color=blue)](https://maven.monindo.com/com/monindo/protocol/bacnet-common/0.2.0/javadoc/index.html)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-blue)](https://maven.monindo.com/com/monindo/protocol/bacnet-common/0.2.0/bacnet-common-0.2.0-cyclonedx.json)
[![Licence](https://img.shields.io/github/license/monindo/bacnet-java-common)](LICENSE)
[![Java 21](https://img.shields.io/badge/Java-21%2B-orange)](https://openjdk.org/projects/jdk/21/)

The shared layer of the BACnet client and server libraries for Java. It holds the value and identifier types, the
codecs and the BACnet/IP, BACnet/IPv6 and BACnet/SC transports. It is part of the
[Monindo protocol libraries](#monindo-protocol-libraries).

`com.monindo.protocol:bacnet-common` · Java 21 or later · AGPL-3.0-only · no runtime dependency outside the JDK

**Tested through the client and the server:** see the compatibility matrices of
[bacnet-java-client](https://github.com/monindo/bacnet-java-client/blob/main/docs/reference/compatibility.md) and
[bacnet-java-server](https://github.com/monindo/bacnet-java-server/blob/main/docs/reference/compatibility.md).

## Good at

- Values, identifiers and exceptions, and typed Java records for the constructed datatypes.
- A BACnet node on BACnet/IP, BACnet/IPv6 or BACnet/SC (TLS 1.3 with mutual authentication, failover hub and direct
  connections). A client and a server can share one node.
- On BACnet/IP, the node can be a BBMD or a foreign device.
- A node can be the gateway of [a virtual network](docs/reference/virtual-network.md) inside the application, with
  one virtual device for each device that the application shows.
- Conversion of values to and from JSON, and EDE point lists.
- An interface for a transport of your own, and an in-memory network for tests.
- Diagnostic events, and a limit on every queue, cache and decoder.

## Good to know

- Version 0.x: the API can change before 1.0.
- The node routes only between its own network and one virtual network. It does not route between two real
  networks and does not support MS/TP.
- The BACnet/SC hub function and the listener for direct connections are in bacnet-java-server.
- Applications can use the packages `com.monindo.protocol.bacnet`, `.diagnostics`, `.ede`, `.json`, `.link`, `.node`
  and `.type`. The codecs, the transports and the state machine are visible only to the client and the server.

## Quick start

Applications do not add this library directly. Add
[bacnet-java-client](https://github.com/monindo/bacnet-java-client#quick-start) to talk to BACnet devices, or
[bacnet-java-server](https://github.com/monindo/bacnet-java-server#quick-start) to make your application a BACnet
device. Both bring this library with them. [Use typed values](docs/how-to/use-typed-values.md) shows the types that
both use.

## Documentation

| You want to | Read |
|---|---|
| Start from zero | [Work with your first values](docs/tutorials/first-values.md) |
| Use the value types | [Use typed values](docs/how-to/use-typed-values.md) |
| Convert values to JSON | [Convert values to JSON](docs/how-to/convert-values-to-json.md) |
| Read and write EDE files | [EDE files](docs/how-to/read-and-write-ede-files.md) |
| Use BACnet/IPv6 | [Use BACnet/IPv6](docs/how-to/use-bacnet-ipv6.md) |
| Register as a foreign device, or run a BBMD | [Foreign device](docs/how-to/register-foreign-device.md), [BBMD](docs/how-to/run-a-bbmd.md) |
| See every public class and method | [Javadoc](https://maven.monindo.com/com/monindo/protocol/bacnet-common/0.2.0/javadoc/index.html) |
| See every page | [Documentation](docs/README.md) |
| See what changed in each version | [Changelog](CHANGELOG.md) |

## Tested with

The client and the server test this library against unmodified third-party BACnet implementations: bacnet-stack,
BACnet4J, BACpypes3, @bacnet-js/device and PLC4X. Their compatibility matrices give the details:
[client](https://github.com/monindo/bacnet-java-client/blob/main/docs/reference/compatibility.md),
[server](https://github.com/monindo/bacnet-java-server/blob/main/docs/reference/compatibility.md).

## Build

You need JDK 21 or later and Maven 3.9 or later. Install this library before you build bacnet-java-client or
bacnet-java-server:

```bash
mvn -B install
```

## Security

BACnet/IP and BACnet/IPv6 have no authentication and no encryption. Use BACnet/SC when the network cannot be trusted.
Otherwise, run the client or the server built on this library only on a segmented building-automation network, and
restrict the hosts that can reach the BACnet port with a firewall. The project does not claim IEC 62443 compliance or
certification.

To report a vulnerability, read [SECURITY.md](SECURITY.md). To report a bug or ask for a feature, read
[CONTRIBUTING.md](CONTRIBUTING.md).

## SBOM and signatures

Each release in the Maven repository has an SBOM, in the CycloneDX format. It lists the library and its dependencies,
with their versions and licences. Read the
[SBOM of the latest release](https://maven.monindo.com/com/monindo/protocol/bacnet-common/0.2.0/bacnet-common-0.2.0-cyclonedx.json).

Monindo signs each file of a release with its release key. The signature of a file is the file with `.asc` added to
its name, in the same folder. The release key:

- User ID: `Monindo <dev@monindo.com>`
- Fingerprint: `9B89 50E0 AE27 1249 B236  D753 7F60 8781 D422 5E28`

To verify the jar of the latest release, download the jar and its signature, get the key from a key server, then
verify the signature:

```bash
URL=https://maven.monindo.com/com/monindo/protocol/bacnet-common/0.2.0
curl -fsSLO "$URL/bacnet-common-0.2.0.jar"
curl -fsSLO "$URL/bacnet-common-0.2.0.jar.asc"
gpg --keyserver hkps://keys.openpgp.org --recv-keys 9B8950E0AE271249B236D7537F608781D4225E28
gpg --verify bacnet-common-0.2.0.jar.asc bacnet-common-0.2.0.jar
```

gpg must print `Good signature from "Monindo <dev@monindo.com>"`. If it warns that the key is not certified, make
sure that the fingerprint that it prints is the fingerprint above.

## Monindo protocol libraries

Monindo publishes open-source Java libraries and command-line tools for building and industrial automation protocols.
They share one design: Java 21 or later, no third-party runtime dependency in the core libraries, network writes
refused by a server until the application allows them, and tests against independent third-party implementations.

| Protocol | Shared layer | Client | Server | Command line | Other |
|---|---|---|---|---|---|
| BACnet | [bacnet-java-common](https://github.com/monindo/bacnet-java-common) | [bacnet-java-client](https://github.com/monindo/bacnet-java-client) | [bacnet-java-server](https://github.com/monindo/bacnet-java-server) | [bacnet-cli](https://github.com/monindo/bacnet-cli) (`bacnet`) | |
| EtherNet/IP and CIP | [ethip-java-common](https://github.com/monindo/ethip-java-common) | [ethip-java-client](https://github.com/monindo/ethip-java-client) | [ethip-java-server](https://github.com/monindo/ethip-java-server) | [ethip-cli](https://github.com/monindo/ethip-cli) (`ethip`) | |
| Modbus | [modbus-java-common](https://github.com/monindo/modbus-java-common) | [modbus-java-client](https://github.com/monindo/modbus-java-client) | [modbus-java-server](https://github.com/monindo/modbus-java-server) | [modbus-cli](https://github.com/monindo/modbus-cli) (`modbus`) | [modbus-java-serial](https://github.com/monindo/modbus-java-serial) (serial ports) |
| S7comm | [s7comm-java-common](https://github.com/monindo/s7comm-java-common) | [s7comm-java-client](https://github.com/monindo/s7comm-java-client) | [s7comm-java-server](https://github.com/monindo/s7comm-java-server) | [s7comm-cli](https://github.com/monindo/s7comm-cli) (`s7`) | |

## Licence

AGPL-3.0-only. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

BACnet is a registered trademark of ASHRAE. This project is not affiliated with or endorsed by ASHRAE.
