# Configuration

bacnet-java-common has no configuration of its own: its codecs, transport and transaction state machine are configured
by their owner.

| Setting | Where it is configured |
|---|---|
| Bind address, port, broadcast address, timeouts, retries, executors, diagnostic listener | `BACnetClient.builder()` (bacnet-java-client) and `BACnetServer.builder()` (bacnet-java-server); neither has a default bind address |
| Decoder bounds (nesting depth, decoded values), APDU and segment limits, in-flight and queue bounds, breaker | `ClientLimits` (bacnet-java-client); `ServerLimits` (bacnet-java-server); the server's confirmed COV notifications use the transaction state machine's `TsmLimits.defaults()` (the same values as `ClientLimits.defaults()`) |
| Diagnostic event rate per kind | `maxDiagnosticEventsPerSecond` of `ClientLimits` and of `ServerLimits` |
| [Anomaly reports](anomaly-reports.md) | `anomalyReports(boolean)` of `BACnetClient.builder()` and `BACnetServer.builder()`, or of `BACnetNode.builder()` for a node that they share; off by default |

The bounds of the JSON reader are an argument of each read (`JsonLimits`); see [json-form.md](json-form.md#limits).
The bounds of the EDE reader are also an argument of each read (`EdeLimits`); see
[ede-format.md](ede-format.md#limits).

Fixed bounds, not configurable: datagrams larger than 1507 octets are dropped; network address lengths are at most 8
octets; diagnostic event details are cut at 256 characters.

The tables of each setting, with defaults and ranges, are in `bacnet-java-client/docs/reference/configuration.md` and
`bacnet-java-server/docs/reference/configuration.md`. The defaults assume a segmented building-automation
network; tighten them for a larger or less trusted network.
