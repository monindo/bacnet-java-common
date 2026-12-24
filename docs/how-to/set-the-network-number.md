# Set the network number

Each BACnet network of an installation has a number. Other devices can ask for it (What-Is-Network-Number). Use this
page when your node must tell them.

## Set it

Give the number of the network the node is on. Take it from the installer: a wrong number misleads other devices.

```java
BACnetNode node = BACnetNode.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .device(1234, "gateway")
        .vendor(vendorId, "My company")
        .networkNumber(5)
        .anomalyReports(true)
        .build();
```

## Without the setting

The node learns the number when a device announces it. `node.networkNumber()` gives the value, and tells whether its
source had it configured. Until then the node does not answer the question.

BACnet has no authentication. Any host on the network can announce a number. A configured number is never replaced.

## Limits

- The node answers at most 10 times a second.
- The node forwards messages between networks only when it is the gateway of a
  [virtual network](../reference/virtual-network.md) (`routeTo(..)`). It never forwards between two real networks.
- A gateway node needs this setting: it is the number of its own network.
