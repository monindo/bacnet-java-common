# Changelog

The changes in each released version of this library, the most recent first. Each version also has a release page on
GitHub, with how to get the files and how to verify them.

## 0.2.1 - 2026-12-28

- Breaking: `LogData.OfLogData` now has `values()`, a list with one entry for each member of a Trend Log Multiple.
  Before, it had `value()`, with one entry only.
- Breaking: the JSON form of `ofLogData` is now an array, for the same reason.
- Security: the node now drops a confirmed request that arrives in a broadcast, and counts it as a dropped datagram.
  Before, each device that got the broadcast executed the request and answered it.
- Security: a Segment-ACK that acknowledges no new segment no longer makes the node send segments again.
- A burst of negative Segment-ACKs no longer ends a segmented request.
- The node now waits four segment timeouts for the next segment of a message: 12 seconds by default, before 3 seconds.
  `segmentTimeout` keeps its default, and is the wait for a Segment-ACK.
- The node discards a segment that it already has in the current window. Before, it answered each one with a negative
  Segment-ACK.
- A ReadPropertyMultiple answer is now read when an object in it has no list of results. Before, the whole answer was
  refused.
- When a client and a server share a node, both now get each I-Am. Both also get the event notifications, when the server
  takes them.
- `DiagnosticEvent.Kind` has three new constants, which the server raises: `NOTIFICATION_UNDELIVERED`,
  `SCHEDULED_WRITE_FAILED` and `TIME_SYNCHRONIZATION_UNDELIVERED`. A `switch` without a `default` needs them.
- New constants `PropertyIdentifier.WRITE_EVERY_SCHEDULED_ACTION` and `RejectReason.INVALID_DATA_ENCODING`.
- The issue form now takes anomaly reports only. Send a report of `bacnet probe` by e-mail to dev@monindo.com.

## 0.2.0 - 2026-12-24

- Security: on BACnet/SC, a peer that does not read no longer blocks the callers or the timers of the node. Its
  connection ends after the connect wait.
- On BACnet/SC, a send now only queues the message, at most 2048 for each connection. The send fails when the queue is
  full.
- A BACnet/SC connection that cannot start is closed and reported. A listener that throws no longer stops the
  connections to the hub.
- Security: BACnet/SC messages that were not sent are overwritten in memory when the connection ends.
- Security: the node remembers at most 4096 peers that did not answer and have no open request. Before, this number had
  no limit.
- A send from an interrupted thread no longer closes the UDP socket of the node. The thread keeps its interrupt status.
- When a UDP socket keeps failing to receive, the node waits up to 1 second between two tries. Before, it kept a
  processor busy.
- A send that fails while many requests wait no longer causes a `StackOverflowError`.
- A timer that fires late no longer acts on a newer state of a request.
- Callbacks continue after the executor of the application fails once.
- A gateway node can start again after a start that failed.
- Firmware_Revision and Application_Software_Version of a node are now the library version by default. Before, they were
  always `0.1.0`.
- `PropertyDatatypes` now gives an unsigned number for the Present_Value of a Timer object.
- New tutorial `docs/tutorials/first-values.md`: make a schedule, convert it to JSON, and see a refused value.
- The pages of `docs/bacnet/` are now in `docs/how-to/`, `docs/reference/` and `docs/explanation/`. Links to the old
  paths no longer work.

## 0.1.4 - 2026-12-21

- The `ede` package now follows layout 2.3 of the EDE files that the BACnet Interest Group Europe publishes. It reads
  and writes whole sets: the EDE, state-text, unit and object-type files.
- New `EdeSet`, `Ede.readSet(..)` and `Ede.writeSet(..)` for a set in a directory. `EdeSource` reads a set from an
  archive or from memory. `EdeFile` gives the name of each file.
- The reader finds the header rows by label, and skips comment lines and empty lines. It reads layouts 2.0 to 2.3. The
  writer writes layout 2.3.
- Breaking: the reader refuses layout `4`, which version 0.1 of this library wrote.
  `docs/bacnet/read-and-write-ede-files.md` tells how to convert such a file.
- New `EdeReadOptions` and `EdeWriteOptions`: the character set, the separator (`;`, `,`, tab or `|`), strict reading
  and the limits.
- The reader reports what it accepts but finds wrong as an `EdeWarning`, for example a keyname used twice. A strict
  reading refuses it.
- Breaking: `Ede.read(..)` and `Ede.write(..)` take the new options. `EdeHeader` has a `layout` in place of
  `layoutVersion`. There are no deprecated aliases.
- Breaking: in `EdePoint`, `commandable` is now `settable`, and `stateTextReference` is a number: a row of the
  state-text file. `EdePoint.builder(..)` makes a point.
- `EdeDocument` holds the warnings of the reader. `EdeFormatException.file()` names the file of the set that the
  reader refused.
- The default limit of columns is now 256 (before: 32). Each limit of `EdeLimits` applies to each file of a set.
- Security: `Ede.readSet(..)` and `Ede.writeSet(..)` refuse a prefix that is `.` or `..`, or that holds a control
  character or one of `/ \ : * ? " < > |`.
- Security: neither an `EdeFormatException` nor an `EdeWarning` holds text of the file. The writer puts an apostrophe
  before a keyname that a reader would take for a comment line or a header label.
- The pages `docs/bacnet/ede-format.md` and `docs/bacnet/read-and-write-ede-files.md` now describe layout 2.3 and
  whole sets.
- The issue form "Protocol anomaly" also takes a probe report of a device, from the command `bacnet probe`.
- The library is now in the Maven repository https://maven.monindo.com. The README shows the dependency, and links to
  the API documentation and the SBOM there.
- The README has a new section "SBOM and signatures", with the fingerprint of the release key.
- Security: the GitHub workflow `central` is removed, so GitHub records no build provenance of the jars.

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
