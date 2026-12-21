package com.monindo.protocol.bacnet.ede;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.List;

/**
 * The lines of one file, split into fields. Every bound is checked before the text that exceeds it is kept. A comment
 * line (its first character that is not a space is {@code #}) and a line of only separators and spaces are skipped:
 * {@link #next()} never returns them, but they count as rows.
 */
final class EdeLines {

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
    private final EdeFile file;
    private final char separator;
    private final char[] buffer = new char[4096];
    private int position;
    private int end;
    private boolean afterCarriageReturn;
    private int row;

    EdeLines(InputStream in, EdeReadOptions options, EdeFile file) {
        this.in = new InputStreamReader(new Bounded(in, options.limits().maxBytes()), options.charset().newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
        this.limits = options.limits();
        this.file = file;
        this.separator = options.separator();
    }

    /** The row of the line that {@link #next()} returned last, from 1. */
    int row() {
        return row;
    }

    EdeFormatException failure(String reason, int column) {
        return new EdeFormatException(file, reason, row, column);
    }

    /** The fields of the next line that is neither a comment nor empty, or {@code null} at the end of the input. */
    List<String> next() throws IOException, EdeFormatException {
        try {
            while (true) {
                String line = nextLine();
                if (line == null) {
                    return null;
                }
                if (!line.isBlank() && line.strip().charAt(0) == '#') {
                    continue;
                }
                List<String> fields = fields(line);
                if (!fields.stream().allMatch(String::isBlank)) {
                    return fields;
                }
            }
        } catch (TooLong e) {
            throw new EdeFormatException(file, "input longer than " + limits.maxBytes() + " bytes", 0, 0);
        } catch (CharacterCodingException e) {
            throw new EdeFormatException(file, "input is not valid in the character set", row, 0);
        }
    }

    private List<String> fields(String line) throws EdeFormatException {
        List<String> fields = new ArrayList<>();
        int from = 0;
        while (true) {
            int to = line.indexOf(separator, from);
            int stop = to < 0 ? line.length() : to;
            if (fields.size() == limits.maxColumns()) {
                throw failure("more than " + limits.maxColumns() + " columns", 0);
            }
            if (stop - from > limits.maxFieldLength()) {
                throw failure("field longer than " + limits.maxFieldLength() + " characters", fields.size() + 1);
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
                    row++;
                    throw failure("more than " + limits.maxRows() + " rows", 0);
                }
                row++;
                if (row == 1 && c == '\uFEFF') {
                    continue;
                }
            }
            if (c == '\n' || c == '\r') {
                return line.toString();
            }
            if (line.length() == limits.maxLineLength()) {
                throw failure("line longer than " + limits.maxLineLength() + " characters", 0);
            }
            line.append(c);
        }
    }
}
