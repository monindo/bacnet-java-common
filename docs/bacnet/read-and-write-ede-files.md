# How to read and write EDE files

Use `Ede` in `com.monindo.protocol.bacnet.ede` to exchange point lists as EDE (Engineering Data Exchange) CSV files.

**The column layout of this library is not verified against the BIG-EU EDE specification. A file may not
interoperate with other tools.** Check a file with the other tool before you rely on it. State-text files are not
supported. The layout is described in [ede-format.md](ede-format.md).

## Read a file

Pass the character set of the file. Files are often UTF-8. A tool on Windows may write windows-1252.

```java
try (InputStream in = Files.newInputStream(path)) {
    EdeDocument document = Ede.read(in, StandardCharsets.UTF_8, EdeLimits.DEFAULT);
    for (EdePoint point : document.points()) {
        register(point.deviceInstance(), point.object(), point.objectName());
    }
}
```

Reading a file only builds values. It writes no property and registers no device.

## Write a file

```java
EdeHeader header = new EdeHeader("Plant room", "1", "2026-12-14", "J. Doe", 4);
try (Writer out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
    Ede.write(new EdeDocument(header, points), out);
}
```

Use layout version 4 when a point has a notification class. Layouts 2 and 3 have no column for it.

## Handle a refused file

`read` throws `EdeFormatException`. Its `row()` and `column()` give the place, counted from 1; 0 means that the
failure has no such place. The message contains no text of the file, so you can log it. No row is left out: one bad
row refuses the whole file.

## Protect the people who open the file

Names and descriptions often come from devices. A spreadsheet program can run a text that starts with `=`, `+`, `-`
or `@` as a formula. The writer puts an apostrophe before such a text. The text then reads back with the apostrophe.

Import the file with the semicolon as the only separator. A program that also splits on commas can turn a part of a
text into a cell of its own, which the apostrophe does not protect.

When no spreadsheet program opens the file, keep the texts as they are:

```java
Ede.write(document, out, Ede.Formulas.KEEP);
```

## Set your own limits

```java
EdeLimits limits = new EdeLimits(1 << 20, 5_000, 2_048, 256, 20);
```

The arguments are the bytes, the rows, the characters of one line, the characters of one field and the columns.

The writer has no limits. A name or a description longer than 1024 characters needs a larger field limit to read
the file again.

## Related

- [EDE file layout](ede-format.md)
- To collect the points of a device, use `EdeCollector` of bacnet-java-client.
