# API

bacnet-java-common exports the types that the client and the server share. Applications use them through
bacnet-java-client (`bacnet-java-client/docs/reference/api-overview.md`) or bacnet-java-server
(`bacnet-java-server/docs/reference/api-overview.md`); both modules require this one transitively.

## `com.monindo.protocol.bacnet`

| Type | What it is |
|---|---|
| `BACnetValue` | sealed interface: `Null`, `Bool`, `Unsigned`, `Signed`, `Real`, `DoubleValue`, `OctetString`, `CharacterString`, `BitString`, `Enumerated`, `Date`, `Time`, `ObjectId`, and the constructed `Context`, `Constructed`, `ValueList`; arrays are copied at the boundary |
| `BACnetAddress` | a B/IP address, or a remote address (network number + MAC) reached through a router |
| `ObjectIdentifier`, `DeviceIdentifier` | object type + instance (0..4194303), device instance |
| `PropertyReference`, `PropertyValue`, `PropertyResult`, `ReadAccessSpecification`, `WriteAccessSpecification` | property access with an optional array index; inline results of ReadPropertyMultiple |
| `Priority` | write priority 1..16 (`Priority.LOWEST` = 16) |
| `Segmentation` | segmentation support advertised by a device |
| `ObjectType`, `PropertyIdentifier`, `ErrorClass`, `ErrorCode`, `RejectReason`, `AbortReason` | open enumerations generated from the BACnet standard's enumerations; unknown and proprietary values keep their number |
| `BACnetError` | error class and code |
| `BACnetException` and its subclasses | sealed hierarchy of the failures a request can end with (table in the client's API document) |

## `com.monindo.protocol.bacnet.diagnostics`

`DiagnosticListener` receives `DiagnosticEvent`s (time, kind, severity, peer, detail). Without a listener, the
client and the server send events to `System.Logger` "com.monindo.protocol.bacnet". Details are bounded (256
characters) and escaped; each kind is rate-limited.

## `com.monindo.protocol.bacnet.json`

| Type | What it is |
|---|---|
| `BACnetJson` | writes and reads the JSON form of generic and typed values ([json-form.md](json-form.md)) |
| `JsonLimits` | bounds of the reader (`DEFAULT`) |
| `JsonFormatException` | a refused document, with the place of the error; no text of the document in the message |

## `com.monindo.protocol.bacnet.ede`

The column layout is not verified against the BIG-EU EDE specification ([ede-format.md](ede-format.md)).

| Type | What it is |
|---|---|
| `Ede` | reads and writes EDE point lists ([../how-to/read-and-write-ede-files.md](../how-to/read-and-write-ede-files.md)) |
| `EdeDocument`, `EdeHeader`, `EdePoint` | the content of a file |
| `EdeLimits` | bounds of the reader (`DEFAULT`) |
| `EdeFormatException` | a refused file, with row and column; no text of the file in the message |

## Not part of the API

The packages `codec`, `network`, `transport`, `transport.sc`, `apdu`, `tsm`, `support` and `node.internal` are exported
only to the client and server modules (`ModuleDescriptorTest`); applications cannot use them.
