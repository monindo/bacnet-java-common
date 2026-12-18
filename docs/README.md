# bacnet-java-common documentation

| Page | Content |
|---|---|
| [bacnet/api.md](bacnet/api.md) | values, identifiers, exceptions and diagnostics types |
| [bacnet/configuration.md](bacnet/configuration.md) | settings and limits with defaults |
| [bacnet/use-typed-values.md](bacnet/use-typed-values.md) | read and write constructed values as Java records |
| [bacnet/convert-values-to-json.md](bacnet/convert-values-to-json.md) | store or exchange values as JSON |
| [bacnet/json-form.md](bacnet/json-form.md) | the JSON form, its limits and what the reader refuses |
| [bacnet/read-and-write-ede-files.md](bacnet/read-and-write-ede-files.md) | exchange point lists as EDE files |
| [bacnet/ede-format.md](bacnet/ede-format.md) | the EDE layout, what the reader refuses and its limits |
| [bacnet/node.md](bacnet/node.md) | the node that a client and a server share |
| [bacnet/anomaly-reports.md](bacnet/anomaly-reports.md) | the report line of a protocol anomaly, its fields and what it leaves out |
| [bacnet/use-bacnet-ipv6.md](bacnet/use-bacnet-ipv6.md) | run the node on an IPv6 network |
| [bacnet/register-foreign-device.md](bacnet/register-foreign-device.md) | reach a BACnet network on another subnet |
| [bacnet/run-a-bbmd.md](bacnet/run-a-bbmd.md) | make the node the BBMD of its subnet |
| [bacnet/set-the-network-number.md](bacnet/set-the-network-number.md) | tell other devices the number of the local network |
| [bacnet/virtual-network.md](bacnet/virtual-network.md) | a network inside the application, its gateway node and its virtual devices |
| [bacnet/add-a-data-link.md](bacnet/add-a-data-link.md) | a transport of your own, and tests without a network |
| [bacnet/architecture.md](bacnet/architecture.md) | codecs, transports, transaction state machine |
| [bacnet/dependency-licenses.md](bacnet/dependency-licenses.md) | licences of dependencies and build plugins |

Maintenance: each page describes the current code. Update a page when the public API, a default or a behaviour that
it describes changes. `DocsConsistencyTest` checks that every page is indexed here and that its links resolve.
