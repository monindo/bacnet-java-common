# EDE file layout

The layout 2.3 of the EDE (engineering data exchange) files that `Ede` reads and writes. The BACnet Interest Group
Europe publishes this layout. The separator and the character set are not part of it: the people who exchange the
files agree on them.

## File set

| File | Content | Type |
|---|---|---|
| `<prefix>_EDE.csv` | the header and one row for each data point | `EdeDocument` |
| `<prefix>_StateTexts.csv` | the texts of the states of binary and multi-state objects | `EdeStateText` |
| `<prefix>_Units.csv` | the engineering units that the points use | `EdeCodeText` |
| `<prefix>_ObjTypes.csv` | the object types that the points use | `EdeCodeText` |

The prefix has 1 to 128 characters. It cannot be `.` or `..`, and cannot hold a control character or one of
`/ \ : * ? " < > |`. `EdeFile.fileName(prefix)` gives the name of each file.

`Ede.readSet` needs the EDE file. A missing state-text, unit or object-type file is read as an empty file.

## Text form

| Item | Rule |
|---|---|
| Field separator | `;` (default), `,`, tab or `\|`, from `EdeReadOptions` and `EdeWriteOptions` |
| Quoting and escaping | none: a double quote is text |
| Character set | from `EdeReadOptions`; the reader refuses bytes that are not valid in it |
| Byte order mark | the reader ignores one at the start of a file |
| Line end | the reader takes CR LF, LF or CR; the writer writes CR LF |
| Decimal mark | the reader takes a point, or a comma unless the separator is the comma; the writer writes a point |
| Comment line | its first character that is not a space is `#`; skipped in every file, at any place |
| Empty line | only separators and spaces; skipped in every file, at any place |

Comment lines and empty lines count as rows: `EdeFormatException.row()`, `EdeWarning.row()` and `EdeLimits.maxRows`
include them.

Some tools write the header rows of the EDE file at the top of the other files too. Before the first row of the
state-text, unit and object-type files, the reader skips each row whose first field is a header label.

## EDE file

### Header

| Label | Value | Member of `EdeHeader` |
|---|---|---|
| `PROJECT_NAME` | name and place of the project | `projectName` |
| `VERSION_OF_REFERENCEFILE` | version of the point list | `referenceVersion` |
| `TIMESTAMP_OF_LAST_CHANGE` | date and time of the last change, free text | `lastChanged` |
| `AUTHOR_OF_LAST_CHANGE` | author of the last change | `author` |
| `VERSION_OF_LAYOUT` | `2.3`; the reader also reads `2.0`, `2.1` and `2.2` | `layout` |

A header row has the label in its first field and the value in its second field. The reader finds the rows by label,
before the first data row, in any order. It compares labels without regard to case, underscores and spaces.

| Header problem | Result |
|---|---|
| no `VERSION_OF_LAYOUT` row | refused |
| a layout version other than `2.0`, `2.1`, `2.2` or `2.3` (also `4`) | refused, at the row of the label, column 2 |
| a label given twice | refused |
| another label missing | an empty value and a warning |
| a row of column titles that starts with `keyname` but not with `#` | skipped, with a warning |

### Columns

Columns are counted from 1, as in `EdeFormatException.column()`.

| Column | Title | Member of `EdePoint` | Value |
|---|---|---|---|
| 1 | keyname | `keyName` | text, unique in the system |
| 2 | device obj.-instance | `deviceInstance` | 0 to 4194302, required |
| 3 | object-name | `objectName` | text |
| 4 | object-type | `object` type | 0 to 1023, required |
| 5 | object-instance | `object` instance | 0 to 4194302, required |
| 6 | description | `description` | text |
| 7 | present-value-default | `presentValueDefault` | decimal number |
| 8 | min-present-value | `minPresentValue` | decimal number |
| 9 | max-present-value | `maxPresentValue` | decimal number |
| 10 | settable | `settable` | flag |
| 11 | supports COV | `supportsCov` | flag |
| 12 | hi-limit | `highLimit` | decimal number |
| 13 | low-limit | `lowLimit` | decimal number |
| 14 | state-text-reference | `stateTextReference` | 0 to 2147483647: a row of the state-text file |
| 15 | unit-code | `unitCode` | 0 to 65535: an engineering unit |
| 16 | vendor-specific-address | `vendorAddress` | text, kept as written |
| 17 | notification-class | `notificationClass` | 0 to 4194303; layout 2.3 only |

An empty field means no value. Missing fields at the end of a line are empty. The reader ignores the columns after
the last column of the layout: 16 for layouts 2.0 to 2.2, 17 for layout 2.3.

### Flags

| Field | `settable` | `supportsCov` |
|---|---|---|
| `Y` | a client may set the present value | the object supports COV |
| `N` | a process of the device sets the present value | the object does not support COV |
| empty | a client may set the present value; a refused write gives an error | the object supports COV |
| other text | read as empty, with a warning | read as empty, with a warning |

`EdePoint.isSettable()` and `EdePoint.isCovSupported()` give this meaning. The flags keep an empty field apart from
`Y`.

## State-text file

One row for each reference. The first field is the reference number: 0 to 2147483647, required, unique in the file.
The other fields are the texts, in order. An empty text in the middle is an unused state; the reader drops the empty
texts at the end of a row.

| Object type of the point | Texts |
|---|---|
| binary-input, binary-output, binary-value | text 1 is the Inactive_Text, text 2 the Active_Text |
| every other type | text *n* is the text of state *n* |

`EdeSet.stateTexts(point)` applies this table.

## Unit and object-type files

One row for each code: the code in the first field, its text in the second field. The code is required and unique in
the file: 0 to 65535 for units, 0 to 1023 for object types. The reader ignores further fields.

`EdeSet.of` fills both files from the codes that the points use. The texts are the names of the standard, such as
`degrees-celsius` and `analog-input`. A code without a name has the text `proprietary-`*n* in a proprietary range,
else `unknown-`*n*.

## Refused files and sets

The reader refuses the whole file or set for any of these:

- a problem of the header that the header table marks as refused;
- a missing required number, a number outside its range, or a number that is not finite;
- a number longer than 64 characters;
- two rows of the EDE file with the same device instance, object type and instance;
- two rows of the state-text file with the same reference, or two rows of the unit or object-type file with the same
  code;
- a point that refers to a state-text row that the set does not have;
- one state-text row used by a binary point and by a point of another type;
- a binary point that refers to a state-text row of more than two texts;
- a set without an EDE file;
- bytes that are not valid in the character set;
- a limit of `EdeLimits`.

`EdeFormatException.file()` names the file. With `EdeReadOptions.strict()`, the reader also refuses each warning of
the next table.

## Warnings

| Warning | Where |
|---|---|
| a keyname used twice | EDE file, column 1 |
| an empty keyname or object-name | EDE file, column 1 or 3 |
| a flag other than `Y` or `N` | EDE file, column 10 or 11 |
| a header label missing | EDE file, row 0 |
| a row of column titles without `#` | EDE file |
| a unit code that the unit file does not list | EDE file, column 15 |
| a proprietary object type that the object-type file does not list | EDE file, column 4 |

## Limits

The limits apply to each file of a set.

| Limit | Default |
|---|---|
| `maxBytes` | 8 MiB |
| `maxRows` | 50 000, comment and empty lines included |
| `maxLineLength` | 8192 characters |
| `maxFieldLength` | 1024 characters |
| `maxColumns` | 256 |

## What the writer writes

| Line | Content |
|---|---|
| 1 | a comment line with a title |
| 2 to 6 | the five header rows, in the order of the header table, with `VERSION_OF_LAYOUT` `2.3` |
| 7 | a comment line with `mandatory` or `optional` for each column |
| 8 | a comment line with the column titles |
| 9 and more | one row for each point, 17 fields |

The writer pads the header and comment lines to 17 fields. The state-text file has a title comment, a comment line
with titles, then one row for each reference, padded to the widest row. The unit and object-type files have a title
comment, a comment line with titles, then one row for each code.

## Changes that the writer makes to texts

| In a text | Written as |
|---|---|
| the separator | `;` becomes `,`; `,` becomes `;`; tab becomes a space; `\|` becomes `/` |
| control character or line break | space |
| first character `=`, `+`, `-`, `@` or `"`, or a full-width form of the first four, after any spaces | the text with an apostrophe before it (not with `Formulas.KEEP`) |
| a keyname that starts with `#`, or that is equal to a header label or to `keyname` | the keyname with an apostrophe before it, in both formula modes |

## Other tools

Some tools read an older form of this layout, with a whole number as layout version. For example, the EDE reader of
Apache PLC4X accepts only `2`, `3` and `4`, and finds the header rows by position: it refuses a file of layout 2.3.
`Ede` refuses the layout `4` that such tools, and version 0.1 of this library, write.
