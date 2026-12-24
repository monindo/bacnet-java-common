# Convert values to JSON

Use `BACnetJson` in `com.monindo.protocol.bacnet.json` to store BACnet values or to send them to another program.
The module needs no JSON library. The form is described in [../reference/json-form.md](../reference/json-form.md).

## Write and read a generic value

Call `write` with any `BACnetValue`. Call `readValue` to get an equal value back.

```java
String json = BACnetJson.write(value);
BACnetValue copy = BACnetJson.readValue(json, JsonLimits.DEFAULT);
```

## Write and read a typed value

Pass the datatype together with the value. Records become objects with named members.

```java
Datatype<List<Destination>> recipients = Datatypes.listOf(Destination.TYPE);
String json = BACnetJson.write(recipients, list);
List<Destination> copy = BACnetJson.read(recipients, json, JsonLimits.DEFAULT);
```

The document does not name its datatype. Store the object type and the property with the document, and find the
datatype again with `PropertyDatatypes.of`. See [use-typed-values.md](use-typed-values.md).

For a datatype that you implement, the library writes the generic form of `encode(value)`.

## Handle a refused document

`readValue` and `read` throw `JsonFormatException`. Its `offset()` gives the place of the error. The message contains
no text of the document, so you can log it.

## Set your own limits

Use lower limits when the documents come from a source that you do not trust and your values are small.

```java
JsonLimits limits = new JsonLimits(64 * 1024, 32, 5_000, 4 * 1024);
```

The arguments are the characters of the document, the nesting depth, the number of JSON values and the characters of
one string.

## Protect key material

The library writes every part of a value. A `SessionKey`, a `SecurityKeySet` or an access credential contains keys or
credential data. Protect such a document as you protect the keys. Do not write it to a log. The library never logs
JSON.
