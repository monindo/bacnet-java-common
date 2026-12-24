# Read and write EDE files

Use `Ede` in `com.monindo.protocol.bacnet.ede` to exchange point lists as EDE (engineering data exchange) files of
layout 2.3. A set has four CSV files: the EDE file with the points, the state texts, the units and the object types.
The layout is described in [../reference/ede-format.md](../reference/ede-format.md).

## Agree the separator and the character set

No document fixes them. Ask the person who sends or reads the files. The semicolon is usual. A tool on Windows often
writes windows-1252.

```java
EdeReadOptions options = EdeReadOptions.of(Charset.forName("windows-1252"));
EdeReadOptions tabs = options.withSeparator('\t');
```

## Read a set

Give the directory and the prefix of the file names. For `Plant_EDE.csv`, the prefix is `Plant`.

```java
EdeSet set = Ede.readSet(directory, "Plant", EdeReadOptions.of(StandardCharsets.UTF_8));
for (EdePoint point : set.document().points()) {
    register(point.deviceInstance(), point.object(), point.objectName());
    List<String> texts = set.stateTexts(point).orElse(List.of());
}
```

For a binary object, `stateTexts` gives the Inactive_Text and the Active_Text. For a multi-state object, it gives
the text of each state, from state 1.

Reading only builds values. It writes no property and registers no device.

To read the files from an archive or from memory, give an `EdeSource`. It opens each file, or returns `null` when
the set has no such file.

## Read one EDE file

```java
try (InputStream in = Files.newInputStream(path)) {
    EdeDocument document = Ede.read(in, EdeReadOptions.of(StandardCharsets.UTF_8));
}
```

## Look at the warnings

The reader accepts some problems that plant files often have, and reports them. Examples: a keyname used twice, a
header label that is missing, a unit code that the unit file does not list.

```java
for (EdeWarning warning : set.warnings()) {
    log.warn(warning.toString());
}
```

A warning holds no text of the file, so you can log it. To refuse such a file, read it strictly:

```java
EdeSet set = Ede.readSet(directory, "Plant", EdeReadOptions.of(StandardCharsets.UTF_8).withStrict(true));
```

## Write a set

Build the points, then let `EdeSet.of` fill the unit and object-type files from the codes that the points use.

```java
EdePoint fan = EdePoint.builder(1001, ObjectIdentifier.of(ObjectType.BINARY_OUTPUT, 1))
        .keyName("AHU1.Fan").objectName("Supply fan").settable(true).stateTextReference(1).build();
EdeDocument document = new EdeDocument(new EdeHeader("Plant room", "1", "2026-12-19", "J. Doe"), List.of(fan));
EdeSet set = EdeSet.of(document, List.of(new EdeStateText(1, List.of("Off", "On"))));
Ede.writeSet(set, directory, "Plant", EdeWriteOptions.DEFAULT);
```

`writeSet` writes the four files and replaces files of the same names. The default is semicolons and UTF-8. To write
windows-1252:

```java
Ede.writeSet(set, directory, "Plant", EdeWriteOptions.DEFAULT.withCharset(Charset.forName("windows-1252")));
```

A text that the character set cannot hold fails the write. A failure can leave some of the files written.

To write one file only, use `Ede.write(set, EdeFile.UNITS, out, options)`, or `Ede.write(document, out)` for the
EDE file.

## Handle a refused file

`read` and `readSet` throw `EdeFormatException`. `file()` names the file of the set. `row()` and `column()` give the
place, counted from 1; 0 means that the failure has no such place. The message contains no text of the file, so you
can log it. No row is left out: one bad row refuses the whole file.

## Protect the people who open the files

Names and descriptions often come from devices. A spreadsheet program can run a text that starts with `=`, `+`, `-`
or `@` as a formula. The writer puts an apostrophe before such a text. The text then reads back with the apostrophe.

Import the files with the agreed separator as the only separator. A program that also splits on other characters can
turn a part of a text into a cell of its own, which the apostrophe does not protect.

When no spreadsheet program opens the files, keep the texts as they are:

```java
Ede.writeSet(set, directory, "Plant", EdeWriteOptions.DEFAULT.withFormulas(Ede.Formulas.KEEP));
```

## Convert a file of version 0.1

Version 0.1 of this library wrote layout `4`, which the reader now refuses. To convert such a file by hand:

1. Open the file in a text editor.
2. Put `#` at the start of row 1, the title row.
3. In row 6, change `VERSION_OF_LAYOUT;4` to `VERSION_OF_LAYOUT;2.3`.
4. Put `#` at the start of row 8, the row of column titles. Without it, the reader skips the row with a warning.
5. Make sure that column 14 holds a whole number or nothing: it is now the number of a row of the state-text file.
6. Save the file with the same character set.

Then rename the file to `<prefix>_EDE.csv` if you read it as part of a set.

## Set your own limits

```java
EdeLimits limits = new EdeLimits(1 << 20, 5_000, 2_048, 256, 64);
EdeReadOptions options = EdeReadOptions.of(StandardCharsets.UTF_8).withLimits(limits);
```

The arguments are the bytes, the rows, the characters of one line, the characters of one field and the columns. Each
limit applies to each file of a set.

The writer has no limits. A name or a description longer than 1024 characters needs a larger field limit to read
the file again. A multi-state object with more than 255 states needs more than 256 columns.

## Related

- [EDE file layout](../reference/ede-format.md)
- To collect the set of a device, use `EdeCollector` of bacnet-java-client.
