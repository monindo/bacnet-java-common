# Use BACnet/IPv6

Use this page when your BACnet network runs on IPv6. An IPv6 bind address makes a BACnet/IPv6 node. A node uses IPv4
or IPv6, not both.

You need the IPv6 address of your computer on the BACnet network, and the multicast group of that network.

## Steps

1. Build a node with an IPv6 bind address.

```java
BACnetNode node = BACnetNode.builder()
        .bindAddress(InetAddress.getByName("fd00:10::5"))
        .device(1234, "gateway")
        .vendor(vendorId, "My company")
        .anomalyReports(true)
        .build();
```

2. If your network does not use `ff02::bac0`, add its group to the builder.

```java
        .multicastGroup(InetAddress.getByName("ff05::bac0"))
```

3. Give the node to your client and your server.

A client or a server without a shared node has the same two builder methods.

## Choose the group

| Group | Reach |
|---|---|
| `ff02::bac0` (default) | one link |
| `ff05::bac0` | one site; some devices use it by default |

All devices of one network must use the same group. If a device does not answer discovery, check its group first.

## Reach another subnet

- [Register as a foreign device](register-foreign-device.md) with the IPv6 address of a BBMD.
- [Run a BBMD](run-a-bbmd.md) with the IPv6 addresses of the BBMDs. Use unicast entries only.

## What differs from IPv4

- `bindAllInterfaces()` uses IPv4 only. Give one IPv6 address.
- `broadcastAddress(..)` and `broadcastPort(..)` are refused. Use `multicastGroup(..)`.
- A BBMD has no `natAddress(..)`.
- The calls that read or change the tables of a remote BBMD work on IPv4 only.

## Protect the network

BACnet/IPv6 has no authentication. Another host on the link can claim the address of a device. Keep the network
protected, and let a firewall admit only your subnets and VPN.
