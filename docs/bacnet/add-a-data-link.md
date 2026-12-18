# How to add a data link

Use this guide to run a client or a server on a transport of your own, or without a network in tests. A data link
carries NPDUs between devices. The library builds and decodes everything inside them.

## Test without a network

`InMemoryNetwork` connects links inside one process.

```java
try (InMemoryNetwork network = new InMemoryNetwork()) {
    BACnetNode plant = BACnetNode.builder()
            .dataLink(network.link(new byte[] {1}))
            .device(2000, "plant").vendor(999, "example")
            .anomalyReports(true)
            .build();
    BACnetNode operator = BACnetNode.builder()
            .dataLink(network.link(new byte[] {2}))
            .anomalyReports(true)
            .build();

    BACnetServer server = BACnetServer.builder().node(plant).build();
    BACnetClient client = BACnetClient.builder().node(operator).build();
    server.start();
    client.connect();
}
```

A full receive queue drops the NPDU. `network.dropped()` counts the NPDUs that were not delivered.

## Write your own transport

1. Implement `DataLink`.
2. Give each device a MAC address of 1 to 8 octets.
3. In `start`, keep the receiver and start your own reader thread.
4. For each NPDU that arrives, call `receiver.receive(npdu, BACnetAddress.link(mac))`.
5. In `send`, send the NPDU to `destination.linkMac()`.
6. In `broadcast`, send the NPDU to every other device.
7. Pass the link to `BACnetNode.builder().dataLink(..)`.

## Rules for your transport

- Do not call the receiver on the thread that calls `send` or `broadcast`.
- Do not block for long in `send` or `broadcast`. Put a bound on every queue.
- Copy what you keep. The library overwrites the array after the call, because it can hold a password.
- Carry NPDUs of up to 1497 octets.

## Security

A data link adds no authentication and no encryption. Every device that can reach your transport can send requests.
The server refuses writes until you install a `WritePolicy`. An address-based policy and a `peerFilter` work with IP
addresses only, so they do not permit data-link devices.
