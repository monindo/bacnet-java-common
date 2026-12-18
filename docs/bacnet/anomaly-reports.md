# Anomaly reports

An anomaly report describes one protocol anomaly: a frame from a peer that the library cannot decode, or an answer
that does not belong to its exchange. The library writes a report only when `anomalyReports(true)` is set on
`BACnetNode.builder()`, `BACnetClient.builder()` or `BACnetServer.builder()`. The default is `false`.

The library sends no report anywhere. It writes each report as one line to a log. You decide what to send.

## The line

The library writes each report as one log record, on one line:

| Item | Value |
|---|---|
| Logger | `System.Logger` named `com.monindo.protocol.bacnet.anomaly` |
| Level | `WARNING` |
| Thread | the callback executor |
| Text | a sentence, then the report as compact JSON |

The sentence of an anomaly:

```text
BACnet anomaly report 85b386ed (MALFORMED_DATAGRAM). Please report it: open https://github.com/monindo/bacnet-java-client/issues/new?template=protocol-anomaly.yml&title=Protocol+anomaly+service%2FMALFORMED_DATAGRAM%2Fread-property%2F1376 and paste this whole line (passwords, texts and addresses are removed). {"schema":"bacnet-anomaly/1",...}
```

The link opens the issue form of the library that found the anomaly. The issue title holds the signature of the
anomaly.

| Role that found it | Repository of the link |
|---|---|
| client | `bacnet-java-client` |
| server | `bacnet-java-server` |
| node alone, or a node with a client and a server | `bacnet-java-common` |

When an unchecked exception escaped a decoder of the library, the sentence is different, and has no issue link:

```text
BACnet anomaly report 0c4e1a77 (MALFORMED_DATAGRAM): possible security issue in the library. Do not open a public issue: send this whole line privately, as https://github.com/monindo/bacnet-java-common/security/policy says. {"schema":"bacnet-anomaly/1",...}
```

## The diagnostic event and the exception

The anomaly also gives its usual diagnostic event. When the library writes a report, or wrote one for the same
anomaly in the last hour, the detail of the event ends with `(report <id>)`. The event never holds the frame.

| Event kind | Reported when |
|---|---|
| `MALFORMED_DATAGRAM` | a received frame or its service parameters do not decode |
| `BVLC_LENGTH_MISMATCH` | the BVLC length of a received datagram differs from its size |
| `SERVICE_MISMATCH` | an answer has another service than its request |
| `SEGMENTATION_FAILURE` | a received segment breaks the segmentation rules |

Events that a timer raises, for example a segment that does not arrive, give no report. An event that the rate
limit of diagnostic events drops gives no report.

When a client request fails because its answer does not decode, the message of the `BACnetProtocolException` also
ends with `(report <id>)`.

## The report

The report is a JSON object. Strings use printable ASCII only: other characters are written as `\uXXXX`.

| Field | Type | Content |
|---|---|---|
| `schema` | string | `bacnet-anomaly/1` |
| `id` | string | 8 hexadecimal digits, random |
| `signature` | string | `<stage>/<kind>/<service>/<hash>`; below |
| `security` | boolean | `true` when an unchecked exception escaped a decoder |
| `time` | string | UTC time of the report, to the second |
| `library` | object | artifact name → version, for `bacnet-common` and the `bacnet-client` or `bacnet-server` in use |
| `java` | string | the Java runtime version |
| `os` | string | the operating system name, at most 40 characters |
| `role` | string | `client`, `server` or `node` |
| `dataLink` | string | `bip` (BACnet/IP), `bip6` (BACnet/IPv6), `sc` (BACnet/SC) or `application` (a data link of the application) |
| `settings` | object | the settings that change decoding: `decodeMaxDepth`, `decodeMaxValues` |
| `event` | object | below |
| `peer` | object | below; absent when the peer is unknown |
| `frames` | array | one frame; below |
| `occurrences` | integer | how many times this anomaly occurred since the first report of it |

### `event`

| Field | Content |
|---|---|
| `kind` | the diagnostic event kind |
| `stage` | where decoding stopped: `bvlc`, `npdu`, `apdu` or `service`; `transaction` when the frame decodes but does not belong to its exchange |
| `frame` | the index of the frame at fault in `frames`: 0 |
| `message` | the detail of the event, without the report id |
| `pduType` | `confirmed-request`, `unconfirmed-request`, `simple-ack`, `complex-ack`, `segment-ack`, `error`, `reject` or `abort`, when the APDU header decodes |
| `service` | the service name, for example `read-property`, when the APDU header decodes |
| `site` | only when `security` is `true`: the class and method where the exception started |
| `stack` | only when `security` is `true`: the library frames of the stack, as `class.method:line`, at most 16 |

### `peer`

| Field | Content |
|---|---|
| `address` | the peer address, with a documentation address in place of the real one; below |
| `deviceInstance`, `vendorId`, `maxApduAccepted`, `segmentation` | from the I-Am of the device, when the client knows it; `segmentation` is `both`, `transmit`, `receive` or `none` |
| `protocolRevision`, `vendorName`, `modelName`, `firmwareRevision`, `applicationSoftwareVersion` | reserved: this version does not fill them |

Address forms: `192.0.2.10:47808` (IPv4), `[2001:db8::a]:47808` (IPv6), `sc:<VMAC>` (BACnet/SC), `link:<MAC>` (a data
link of the application). A device on another network adds `/net <number>/mac <MAC>`.

### `frames`

| Field | Content |
|---|---|
| `dir` | `in`: the frame was received |
| `t` | 0 |
| `layer` | where the frame starts: `bvlc`, `bvlc6`, `npdu`, `apdu`, or `service` for the parameters of one service alone |
| `hex` | the octets, redacted, in hexadecimal |
| `sha256` | the SHA-256 of the redacted octets, in hexadecimal |
| `redacted` | the octets that the library changed: `offset`, `length` and `why` for each range |

The layer is `service` when the parameters were decoded after the frame was gone: an answer that a client decodes, or
a request that a server worker decodes. `event.pduType` and `event.service` then tell what the parameters are.

## What the library removes

The library copies the frame before it writes the report. It never changes the frame that it received.

| `why` | What | Replaced with |
|---|---|---|
| `password` | the password of DeviceCommunicationControl and ReinitializeDevice; when the request does not decode after its password could start, all the octets from there | `x` for each character; zeros |
| `key-material` | network security messages, Secure-BVLL, and the services that carry keys or authentication data | zeros |
| `character-string` | the characters of each character string with an application tag, and of the texts in the requests AcknowledgeAlarm, ConfirmedEventNotification, UnconfirmedEventNotification, ConfirmedTextMessage, UnconfirmedTextMessage, Who-Has and LifeSafetyOperation; the length and the character set stay | `x` for each octet |
| `octet-string` | the contents of each octet string with an application tag | zeros |
| `address` | the IP addresses in BVLC and NPDU headers, and the MAC addresses that hold one | `192.0.2.<n>` or `2001:db8::<n>`; ports stay |
| `service-data` | the audit services, network messages other than routing messages (a proprietary one keeps its vendor), and what the library cannot follow (not BACnet, an unknown BVLC function, a segment after the first) | zeros |

The same original address gets the same replacement in one report, starting at `.10`.

What stays:

- The numbers in the frame, such as object identifiers, property identifiers, present values, invoke ids and network
  numbers.
- The character strings and octet strings with a context tag inside a structured value. Examples: the text of a
  change-of-characterstring event, a host name, an address in a broadcast distribution table or a foreign device
  table, the value of an authentication factor, the name of a name-value pair.
- The octets of a proprietary service, except its strings with an application tag.

Read the line before you send it. When a part of it must stay private, do not send the line.

## Limits

| Limit | Value |
|---|---|
| Reports of one anomaly | one; then again at most once an hour, with `occurrences` |
| Reports in one minute | 10; the anomalies after these are not reported |
| Different anomalies kept | 256; a new anomaly after these is not reported until the node restarts |
| Frame | the received frame: at most one datagram |

One anomaly is one event kind and one detail, with its numbers ignored, from one vendor. The same anomaly of another
vendor gets its own report.

## The signature

The signature groups reports of the same anomaly. Its parts: the stage, the event kind, the service or the PDU type
(`-` when neither is known), and the first 4 hexadecimal digits of a SHA-256 of the kind, the stage, the PDU type,
the service and the detail with its numbers ignored. Example: `service/MALFORMED_DATAGRAM/read-property/1376`.
