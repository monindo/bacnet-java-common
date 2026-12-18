# Changelog

The changes in each released version of this library, the most recent first. Each version also has a release page on
GitHub, with how to get the files and how to verify them.

## 0.1.3 - 2026-12-18

- New `VirtualNetwork`: a BACnet network inside the application. A gateway uses it to show each device of another
  protocol as one BACnet device.
- New node settings `routeTo(..)` and `virtualNetwork(..)`. The gateway node routes between its own network and the
  virtual network. Each virtual device is a node of its own.
- The devices of one virtual network share a fixed set of threads. The number of threads does not grow with the
  number of devices.
- New node setting `anomalyReports(boolean)`, off by default. The node logs one line for each protocol anomaly, with a
  link to open an issue. The library sends nothing.
- New page `docs/bacnet/anomaly-reports.md`: the fields of a report, what the library removes, and the limits. New
  issue form "Protocol anomaly".
- Security: a report holds the frame without passwords, keys, most string contents and IP addresses. A report of an
  exception in a decoder has no issue link: send it privately.
- Security: new diagnostic events `ROUTING_DISCARD` and `PEER_REFUSED`. They tell why a gateway discarded a message,
  or why the peer filter of a server dropped a request.
- Security: a gateway discards a message whose source network is one of its own networks. Such a message comes back
  in a loop, or its source is forged.
- The API documentation gives the ranges, defaults, failures and threads of each public type. Its examples are
  tested. It leaves out the packages that only the client and the server can use.
- The build checks the API documentation. A broken link, tag or example fails the build.
- New file `CHANGELOG.md` with the changes of each version. The README links to it.

## 0.1.2 - 2026-12-16

- No change to the code.
- First release on Maven Central.
- Security: each file on Maven Central has a PGP signature, and the jars have a build provenance.
- The pom has the URL of this repository and the developer.
- New GitHub workflow `central` (`.github/workflows/central.yml`). It builds and tests each published release.

## 0.1.1 - 2026-12-16

- No change to the code.
- `LICENSE` contains only the AGPL-3.0 text, so that GitHub identifies the licence. The copyright line stays in
  `NOTICE`.
- The jars that you build contain `LICENSE` and `NOTICE` in `META-INF`.
- The README has a new structure. It links to the compatibility pages of bacnet-java-client and bacnet-java-server, and
  to the other Monindo protocol libraries.
- The documentation names the repositories (`bacnet-java-common`, `bacnet-java-client`, `bacnet-java-server`). The Maven
  coordinates do not change.

## 0.1.0 - 2026-12-15

- First public release.
- Values, identifiers, exceptions and enumerations, and typed records for the constructed datatypes.
- A BACnet node on BACnet/IP (IPv4), BACnet/IPv6 or BACnet/SC (TLS 1.3 with mutual authentication, failover hub and
  direct connections).
- BBMD and foreign device on BACnet/IP and BACnet/IPv6.
- Conversion of values to and from JSON, and EDE point lists.
- An interface for a transport of your own, and an in-memory network for tests.
- Security: every queue, cache and decoder has a limit.
