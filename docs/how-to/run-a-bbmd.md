# Run a BBMD

A BACnet broadcast does not cross an IP router. A BBMD (BACnet Broadcast Management Device) sends the broadcasts of
its subnet to the BBMDs of the other subnets, and to foreign devices. Use this page when your node must be the BBMD of
its subnet. Do not run two BBMDs on one subnet.

You need the address and UDP port of every BBMD of the BACnet network. The examples use IPv4. For IPv6, see
[Use BACnet/IPv6](use-bacnet-ipv6.md).

## Steps

1. Give each BBMD the same Broadcast Distribution Table. Include the node itself.

```java
InetSocketAddress own = new InetSocketAddress("192.168.10.1", 47808);
InetSocketAddress other = new InetSocketAddress("192.168.20.1", 47808);
BbmdSettings bbmd = BbmdSettings.builder()
        .entry(BroadcastDistributionEntry.unicast(own))
        .entry(BroadcastDistributionEntry.unicast(other))
        .build();
```

2. Build a node with `bbmd(..)`. Bind it to one address.

```java
BACnetNode node = BACnetNode.builder()
        .bindAddress(own.getAddress())
        .device(1234, "gateway")
        .vendor(vendorId, "My company")
        .bbmd(bbmd)
        .anomalyReports(true)
        .build();
```

3. Start the node, or connect a client or a server that uses it.

## Accept foreign devices

A BBMD registers no foreign device by default.

1. Set how many can register at once, at most 128.
2. Restrict who can register.

```java
BbmdSettings.builder()
        .acceptForeignDevices(16)
        .foreignDeviceFilter(sender -> sender.getAddress().getHostAddress().startsWith("10.8."));
```

The filter runs on a receive thread. Do not block in it.

## Run it behind a NAT

Use this when the BBMD is on a private subnet, and the other BBMDs are on the other side of a NAT.

1. On the NAT, forward one public UDP address and port to the node, in both directions.
2. Give the public address to the node. Use it for the node in the table of every BBMD.

```java
InetSocketAddress publicAddress = new InetSocketAddress("203.0.113.7", 47808);
BbmdSettings.builder()
        .natAddress(publicAddress)
        .entry(BroadcastDistributionEntry.unicast(publicAddress))
        .entry(BroadcastDistributionEntry.unicast(new InetSocketAddress("198.51.100.9", 47808)));
```

3. On the NAT or a firewall, admit only the addresses of your BBMDs and foreign devices. BACnet/IP has no
   authentication.

Only the node itself is reachable from outside. It reads and subscribes to remote devices, and they read the node.
The other devices of its subnet are not announced outside. To reach them, you need a BACnet router, or a VPN instead
of the NAT.

A foreign device behind a NAT needs no setting.

## Check the tables

`node.foreignDeviceTable()` lists the registered devices and the time that each has left.
`node.broadcastDistributionTable()` returns the table that you set.

## Settings

| Setting | Default | Meaning |
|---|---|---|
| `entry(..)` | none | one BBMD of the network; at most 128 |
| `acceptForeignDevices(max)` | off | registers foreign devices, 1 to 128 |
| `foreignDeviceFilter(..)` | every sender | which senders can register |
| `allowRemoteDeletion()` | off | a peer can delete an entry of the Foreign Device Table |
| `natAddress(..)` | none | the public address of the NAT that the BBMD is behind |
| `maxBroadcastsPerSecond(..)` | 100 | broadcasts distributed per second; one sender gets at most a quarter |

## What the BBMD does not do

- Nobody can write its Broadcast Distribution Table over the network. It refuses the request.
- It forwards a broadcast of another subnet only when a BBMD of the table sent it.
- It answers at most 10 table reads a second.
- It keeps forwarding while DeviceCommunicationControl disables communication.
- A mask other than 255.255.255.255 needs routers that forward directed broadcasts.
- It does not route between BACnet networks.

## Protect the network

BACnet/IP has no authentication. Anybody who can reach the BBMD can read both tables. A BBMD multiplies each broadcast.
Keep it on a protected network, and let a firewall admit only your subnets and VPN.
