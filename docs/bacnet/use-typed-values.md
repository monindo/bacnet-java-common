# How to use typed values

A constructed property value, for example a schedule or a recipient list, arrives as a tree of generic
`BACnetValue` elements. The package `com.monindo.protocol.bacnet.type` converts that tree to and from Java records.
You do not read or write tags.

## Decode a value

1. Get the datatype of the property.
2. Call `decode` with the value that you read.

```java
Datatype<List<Destination>> recipients = Datatypes.listOf(Destination.TYPE);
List<Destination> list = recipients.decode(value);
```

`decode` throws `BACnetProtocolException` when the value does not match the datatype. You still have the generic value.

## Encode a value

```java
BACnetValue value = recipients.encode(list);
```

## Find the datatype of a standard property

Use this when you only know the object type and the property at run time.

```java
Optional<Datatype<?>> type = PropertyDatatypes.of(ObjectType.SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE);
```

Pass the array index as a third argument when you read one element of an array. The result is empty for a proprietary
property and for a property that has no defined datatype.

## Handle alternatives that the library does not know

A choice is a sealed interface. A value that matches no known alternative decodes to its `Unknown` alternative, which
keeps the generic value. When you encode it, you get the same value back.

## Add the datatype of a proprietary property

Implement `Datatype<T>` and use it like a standard datatype.
