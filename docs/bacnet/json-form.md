# JSON form of values

The form that `BACnetJson` writes and reads. It is the form of this library. It is not the JSON format of BACnet web
services.

## Generic values

A `BACnetValue` is an object with a `type` member.

| `type` | Other members |
|---|---|
| `null` | none |
| `boolean` | `value`: `true` or `false` |
| `unsigned`, `signed`, `enumerated` | `value`: integer |
| `real`, `double` | `value`: number, `"NaN"`, `"Infinity"` or `"-Infinity"` |
| `octet-string` | `value`: hexadecimal string |
| `character-string` | `value`: text; `charset`: number, absent for UTF-8 (0). Or `charset` and `octets` (hexadecimal) |
| `bit-string` | `value`: string of `0` and `1`, first bit first |
| `date` | `value`: `year`, `month`, `day`, `dayOfWeek` |
| `time` | `value`: `hour`, `minute`, `second`, `hundredths` |
| `object-identifier` | `value`: `type`, `instance` |
| `context` | `tag`: number; `value`: hexadecimal string |
| `constructed` | `tag`: number; `value`: array of generic values |
| `list` | `value`: array of generic values |

Example:

```json
{"type":"real","value":21.5}
```

## Typed values

| Java type | JSON |
|---|---|
| record | object; the member names are the component names |
| sealed interface | object with one member, named after the alternative: `ofReal` for `OfReal`, or `unknown` |
| `Optional` component | member absent when empty |
| `List`, `Set` | array |
| `boolean` | `true` or `false` |
| `long`, `float`, `double` | as in the generic values |
| `BACnetValue` | generic form |
| `BACnetValue.Null` | `null` |
| `OctetString`, `BitString` | string, as in the generic values |
| `CharacterString` | string when it is UTF-8 text; otherwise an object with `value` and `charset`, or `charset` and `octets` |
| `Date`, `Time` | object, as in the generic values |
| `ObjectIdentifier` | object with `type` and `instance` |
| `ObjectType`, `PropertyIdentifier`, `EventState`, `EventType`, `ErrorClass`, `ErrorCode` | name, or number for a value without a name |
| `NotifyType`, `Segmentation` | name in lower case, for example `"ack-notification"` |
| `PropertyReference` | `property`, and `arrayIndex` when present |
| `PropertyValue` | `reference`, `value`, and `priority` when present |

An enumeration that a record holds as a `long`, for example engineering units, stays a number.

## Numbers

- An integer with a magnitude above 2^53 - 1 is written as a string. The reader accepts a number or a string for
  every integer.
- An `unsigned` or `enumerated` value uses the full range of 64 bits without a sign.
- A date or time field that is unspecified is `null`. Special values, for example month 13, stay numbers.
- The payload bits of a NaN are not kept.

## What the reader refuses

The reader accepts RFC 8259 JSON only. Member order and white space are free. It refuses:

- a duplicate member, an unknown member or a missing member
- content after the value, and a byte order mark
- a lone surrogate
- a fraction or an exponent where an integer is expected
- a number outside the range of its type
- a document above a limit

## Limits

| Limit | Default (`JsonLimits.DEFAULT`) |
|---|---|
| `maxChars`: characters of the document | 1 048 576 |
| `maxDepth`: nested objects and arrays (at most 512) | 80 |
| `maxNodes`: JSON values | 100 000 |
| `maxStringLength`: characters of one string | 131 072 |
| Characters of one number (fixed) | 64 |
| Nested `constructed` values in a document (fixed) | 32 |
| Generic BACnet values in a document (fixed) | 10 000 |

`write` throws `IllegalArgumentException` for a value that nests deeper than 80 JSON levels. It applies no other
limit. A very large value can give a document that `DEFAULT` refuses.
