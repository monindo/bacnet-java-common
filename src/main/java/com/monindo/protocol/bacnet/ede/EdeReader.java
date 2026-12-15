package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Pattern;

/** One read of one file. Every bound is checked before the text that exceeds it is kept. */
final class EdeReader {

    private static final int HEADER_ROWS = 8;
    private static final int LAYOUT_ROW = 6;
    private static final int MAX_NUMBER_LENGTH = 64;
    private static final Pattern INTEGER = Pattern.compile("[0-9]{1,10}");
    private static final String DECIMAL_CHARACTERS = "0123456789+-.eE";

    /** The input is longer than the byte limit. */
    private static final class TooLong extends IOException {
        private static final long serialVersionUID = 1L;
    }

    /** Counts the bytes taken from the input and stops past the limit. */
    private static final class Bounded extends FilterInputStream {
        private long left;

        Bounded(InputStream in, long max) {
            super(in);
            this.left = max;
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        private void count(int n) throws TooLong {
            left -= n;
            if (left < 0) {
                throw new TooLong();
            }
        }
    }

    private final Reader in;
    private final EdeLimits limits;
    private final char[] buffer = new char[4096];
    private int position;
    private int end;
    private boolean afterCarriageReturn;
    private int row;

    EdeReader(InputStream in, Charset charset, EdeLimits limits) {
        this.in = new InputStreamReader(new Bounded(in, limits.maxBytes()), charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
        this.limits = limits;
    }

    EdeDocument read() throws IOException, EdeFormatException {
        try {
            return document();
        } catch (TooLong e) {
            throw new EdeFormatException("input longer than " + limits.maxBytes() + " bytes", 0, 0);
        } catch (CharacterCodingException e) {
            throw new EdeFormatException("input is not valid in the character set", 0, 0);
        }
    }

    private EdeDocument document() throws IOException, EdeFormatException {
        List<String> header = new ArrayList<>(4);
        int layout = 0;
        for (int i = 1; i <= HEADER_ROWS; i++) {
            List<String> fields = nextRow();
            if (fields == null) {
                throw new EdeFormatException("file ends inside the first " + HEADER_ROWS + " rows", row, 0);
            }
            if (i == LAYOUT_ROW) {
                layout = layout(field(fields, 1).strip());
            } else if (i >= 2 && i < LAYOUT_ROW) {
                header.add(field(fields, 1));
            }
        }
        List<EdePoint> points = new ArrayList<>();
        Set<EdeDocument.Key> seen = new HashSet<>();
        for (List<String> fields = nextRow(); fields != null; fields = nextRow()) {
            if (fields.stream().allMatch(String::isBlank)) {
                continue;
            }
            EdePoint point = point(fields, layout);
            if (!seen.add(new EdeDocument.Key(point.deviceInstance(), point.object()))) {
                throw new EdeFormatException("same device and object as an earlier row", row, 0);
            }
            points.add(point);
        }
        return new EdeDocument(new EdeHeader(header.get(0), header.get(1), header.get(2), header.get(3), layout),
                points);
    }

    private int layout(String text) throws EdeFormatException {
        return switch (text) {
            case "2" -> 2;
            case "3" -> 3;
            case "4" -> 4;
            default -> throw new EdeFormatException("layout version is not 2, 3 or 4", row, 2);
        };
    }

    private EdePoint point(List<String> f, int layout) throws EdeFormatException {
        int device = required(f, 1, EdePoint.MAX_INSTANCE);
        int type = required(f, 3, (int) ObjectType.MAX_VALUE);
        int instance = required(f, 4, EdePoint.MAX_INSTANCE);
        OptionalInt notificationClass = layout >= EdeHeader.NOTIFICATION_CLASS_LAYOUT
                ? integer(f, 16, EdePoint.MAX_NOTIFICATION_CLASS) : OptionalInt.empty();
        return new EdePoint(field(f, 0), device, field(f, 2),
                new ObjectIdentifier(ObjectType.of(type), instance), Optional.of(field(f, 5)),
                decimal(f, 6), decimal(f, 7), decimal(f, 8), flag(f, 9), flag(f, 10), decimal(f, 11),
                decimal(f, 12), Optional.of(field(f, 13)), integer(f, 14, EdePoint.MAX_UNIT_CODE),
                Optional.of(field(f, 15)), notificationClass);
    }

    private static String field(List<String> fields, int index) {
        return index < fields.size() ? fields.get(index) : "";
    }

    private int required(List<String> fields, int index, int max) throws EdeFormatException {
        OptionalInt value = integer(fields, index, max);
        if (value.isEmpty()) {
            throw new EdeFormatException("required number is missing", row, index + 1);
        }
        return value.getAsInt();
    }

    private OptionalInt integer(List<String> fields, int index, int max) throws EdeFormatException {
        String text = field(fields, index).strip();
        if (text.isEmpty()) {
            return OptionalInt.empty();
        }
        if (!INTEGER.matcher(text).matches() || Long.parseLong(text) > max) {
            throw new EdeFormatException("not a whole number in 0.." + max, row, index + 1);
        }
        return OptionalInt.of(Integer.parseInt(text));
    }

    private Optional<Double> decimal(List<String> fields, int index) throws EdeFormatException {
        // The decimal mark is normalised first: what is checked is what is parsed.
        String text = field(fields, index).strip().replace(',', '.');
        if (text.isEmpty()) {
            return Optional.empty();
        }
        if (isDecimal(text)) {
            double value = Double.parseDouble(text);
            if (Double.isFinite(value)) {
                return Optional.of(value);
            }
        }
        throw new EdeFormatException("not a finite decimal number", row, index + 1);
    }

    /** ASCII sign, digits, point and exponent only: no name, hexadecimal form or type suffix. */
    private static boolean isDecimal(String text) {
        if (text.length() > MAX_NUMBER_LENGTH
                || !text.chars().allMatch(c -> DECIMAL_CHARACTERS.indexOf(c) >= 0)) {
            return false;
        }
        try {
            new BigDecimal(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static Optional<Boolean> flag(List<String> fields, int index) {
        return switch (field(fields, index).strip()) {
            case "Y" -> Optional.of(true);
            case "N" -> Optional.of(false);
            default -> Optional.empty();
        };
    }

    /** The fields of the next line, or {@code null} at the end of the input. */
    private List<String> nextRow() throws IOException, EdeFormatException {
        String line = nextLine();
        if (line == null) {
            return null;
        }
        List<String> fields = new ArrayList<>();
        int from = 0;
        while (true) {
            int to = line.indexOf(';', from);
            int stop = to < 0 ? line.length() : to;
            if (fields.size() == limits.maxColumns()) {
                throw new EdeFormatException("more than " + limits.maxColumns() + " columns", row, 0);
            }
            if (stop - from > limits.maxFieldLength()) {
                throw new EdeFormatException("field longer than " + limits.maxFieldLength() + " characters", row,
                        fields.size() + 1);
            }
            fields.add(line.substring(from, stop));
            if (to < 0) {
                return fields;
            }
            from = to + 1;
        }
    }

    private String nextLine() throws IOException, EdeFormatException {
        StringBuilder line = new StringBuilder();
        boolean started = false;
        while (true) {
            if (position == end) {
                int n = in.read(buffer);
                if (n < 0) {
                    return started ? line.toString() : null;
                }
                position = 0;
                end = n;
                continue;
            }
            char c = buffer[position++];
            boolean secondOfPair = afterCarriageReturn && c == '\n';
            afterCarriageReturn = c == '\r';
            if (secondOfPair) {
                continue;
            }
            if (!started) {
                started = true;
                if (row == limits.maxRows()) {
                    throw new EdeFormatException("more than " + limits.maxRows() + " rows", row + 1, 0);
                }
                row++;
                if (row == 1 && c == '﻿') {
                    continue;
                }
            }
            if (c == '\n' || c == '\r') {
                return line.toString();
            }
            if (line.length() == limits.maxLineLength()) {
                throw new EdeFormatException("line longer than " + limits.maxLineLength() + " characters", row, 0);
            }
            line.append(c);
        }
    }
}
