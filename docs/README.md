# Documentation of bacnet-java-common

Start with [Work with your first values](tutorials/first-values.md). Then use the how-to guides for a task, the
reference for exact names and defaults, and the explanation to understand the design.

## Tutorials

| Page | Content |
|---|---|
| [Work with your first values](tutorials/first-values.md) | Make a schedule, convert it to the generic form and to JSON, and see a refused value |

## How-to guides

| Page | Content |
|---|---|
| [Use typed values](how-to/use-typed-values.md) | Read and write constructed values as Java records |
| [Convert values to JSON](how-to/convert-values-to-json.md) | Store or exchange values as JSON |
| [Read and write EDE files](how-to/read-and-write-ede-files.md) | Exchange point lists as EDE files |
| [Use BACnet/IPv6](how-to/use-bacnet-ipv6.md) | Run the node on an IPv6 network |
| [Register as a foreign device](how-to/register-foreign-device.md) | Reach a BACnet network on another subnet |
| [Run a BBMD](how-to/run-a-bbmd.md) | Make the node the BBMD of its subnet |
| [Set the network number](how-to/set-the-network-number.md) | Tell other devices the number of the local network |
| [Add a data link](how-to/add-a-data-link.md) | A transport of your own, and tests without a network |

## Reference

| Page | Content |
|---|---|
| [API](reference/api-overview.md) | Values, identifiers, exceptions and diagnostics types |
| [Configuration](reference/configuration.md) | Settings and limits with defaults |
| [JSON form of values](reference/json-form.md) | The JSON form, its limits and what the reader refuses |
| [EDE file layout](reference/ede-format.md) | The EDE layout, what the reader refuses and its limits |
| [Node reference](reference/node.md) | The node that a client and a server share |
| [Anomaly reports](reference/anomaly-reports.md) | The report line of a protocol anomaly, its fields and what it leaves out |
| [Virtual network reference](reference/virtual-network.md) | A network inside the application, its gateway node and its virtual devices |
| [Dependency licences](reference/dependency-licenses.md) | Licences of dependencies and build plugins |

## Explanation

| Page | Content |
|---|---|
| [Architecture](explanation/architecture.md) | Codecs, transports, transaction state machine |

## Maintenance

Each page describes the current code. Update a page when the public API, a default or a behaviour that it describes
changes. `DocsConsistencyTest` checks that every page is in this index and that its links resolve.
