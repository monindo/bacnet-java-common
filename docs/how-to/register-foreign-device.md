# Register as a foreign device

Use this page when your node is on a subnet without a BBMD, and the BACnet network is on another subnet: a VPN, a
container network or a remote site. The node registers with a BBMD of that network. It then sends and receives
broadcasts through that BBMD.

You need the address and UDP port of a BBMD that accepts foreign devices. The example uses IPv4. For IPv6, see
[Use BACnet/IPv6](use-bacnet-ipv6.md).

## Steps

1. Build a node with `foreignDevice(..)`.

```java
BACnetNode node = BACnetNode.builder()
        .bindAddress(InetAddress.getByName("10.8.0.6"))
        .device(1234, "gateway")
        .vendor(vendorId, "My company")
        .foreignDevice(new ForeignDevice(new InetSocketAddress("192.168.10.1", 47808), Duration.ofMinutes(5)))
        .anomalyReports(true)
        .build();
```

2. Give the node to your client and your server.

```java
BACnetClient client = BACnetClient.builder().node(node).build();
client.connect();
```

3. Check the registration.

```java
ForeignDeviceStatus status = node.foreignDeviceStatus().orElseThrow();
boolean registered = status.state() == ForeignDeviceStatus.State.REGISTERED;
```

The node registers when it starts. It renews at half the time-to-live. You do not call anything to renew.

## If the node does not register

| State | Meaning | Action |
|---|---|---|
| `PENDING` | no answer yet, or the node is stopped | wait, or start the node |
| `REFUSED` | the device answered that it does not accept the registration | check that the address is a BBMD and that it accepts foreign devices |
| `NO_ANSWER` | nothing came back | check the address, the port, the route and the firewall |

The node tries again by itself. The wait grows to one minute at most. It reports each change of state as a
`STATE_CHANGED` diagnostic event. The event goes to the listener of the
server on the node. Without a server it goes to the client, then to the node.

## Limits

- A firewall must let UDP pass in both directions between the node and the BBMD, and between the node and the
  devices it reads.
- The node takes forwarded broadcasts and registration answers only from the address of the BBMD.
- The node does not remove its registration when it closes. The BBMD removes it after the time-to-live.
- BACnet/IP has no authentication. Use a VPN or a protected network between the sites.
