# EDE file layout

The layout that `Ede` reads and writes.

**This layout is not verified against the BIG-EU EDE specification. A file may not interoperate with other tools.**

## Text form

| Item | Rule |
|---|---|
| Field separator | semicolon |
| Quoting and escaping | none |
| Character set | given by the caller of `read`; the writer writes characters and the caller encodes them |
| Byte order mark | the reader ignores one at the start |
| Line end | the reader takes CR LF, LF or CR; the writer writes CR LF |
| Decimal mark | the reader takes a point or a comma; the writer writes a point |
| Flags | `Y` or `N`; any other text means unknown |

## Rows

| Row | Content | Reader | Writer |
|---|---|---|---|
| 1 | title | not used | a title |
| 2 | `PROJECT_NAME`, value | value of the second field | label and `projectName` |
| 3 | `VERSION_OF_REFERENCEFILE`, value | value of the second field | label and `referenceVersion` |
| 4 | `TIMESTAMP_OF_LAST_CHANGE`, value | value of the second field | label and `lastChanged` |
| 5 | `AUTHOR_OF_LAST_CHANGE`, value | value of the second field | label and `author` |
| 6 | `VERSION_OF_LAYOUT`, 2, 3 or 4 | refuses another value | label and `layoutVersion` |
| 7 | not used | not used | a separator |
| 8 | column titles | not used | titles |
| 9 and more | one data point each | a line without text is skipped | one line for each point |

The reader does not check the labels. It finds values by position.

## Columns

Columns are counted from 1, as in `EdeFormatException.column()`.

| Column | Member of `EdePoint` | Value | Layouts |
|---|---|---|---|
| 1 | `keyName` | text | 2, 3, 4 |
| 2 | `deviceInstance` | 0..4194302, required | 2, 3, 4 |
| 3 | `objectName` | text | 2, 3, 4 |
| 4 | `object` type | object type number 0..1023, required | 2, 3, 4 |
| 5 | `object` instance | 0..4194302, required | 2, 3, 4 |
| 6 | `description` | text | 2, 3, 4 |
| 7 | `presentValueDefault` | decimal number | 2, 3, 4 |
| 8 | `minPresentValue` | decimal number | 2, 3, 4 |
| 9 | `maxPresentValue` | decimal number | 2, 3, 4 |
| 10 | `commandable` | flag | 2, 3, 4 |
| 11 | `supportsCov` | flag | 2, 3, 4 |
| 12 | `highLimit` | decimal number | 2, 3, 4 |
| 13 | `lowLimit` | decimal number | 2, 3, 4 |
| 14 | `stateTextReference` | text | 2, 3, 4 |
| 15 | `unitCode` | 0..65535 | 2, 3, 4 |
| 16 | `vendorAddress` | text | 2, 3, 4 |
| 17 | `notificationClass` | 0..4194303 | 4 |

An empty field means no value. Missing fields at the end of a line are empty. The reader ignores further columns.

## Refused files

The reader refuses the whole file for any of these:

- fewer than eight rows;
- a layout version other than 2, 3 or 4;
- a missing required number, a number outside its range or a number that is not finite;
- a number longer than 64 characters;
- two rows with the same device instance and object;
- bytes that are not valid in the character set;
- a limit of `EdeLimits`.

## Limits

| Limit | Default |
|---|---|
| `maxBytes` | 8 MiB |
| `maxRows` | 50 000, header rows and empty lines included |
| `maxLineLength` | 8192 characters |
| `maxFieldLength` | 1024 characters |
| `maxColumns` | 32 |

## Changes that the writer makes to texts

| In a text | Written as |
|---|---|
| semicolon | comma |
| control character or line break | space |
| first character `=`, `+`, `-`, `@` or `"`, or a full-width form of the first four, after any spaces | the text with an apostrophe before it (not with `Formulas.KEEP`) |

## State-text files

Not supported. Column 14 is kept as written.
