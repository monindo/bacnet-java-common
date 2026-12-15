package com.monindo.protocol.bacnet.json;

import java.util.function.Function;

/** The JSON form of one Java type: how to build it and how to read it back. */
final class JsonForm<T> {

    @FunctionalInterface
    interface Reader<T> {
        T read(Json json, JsonReading reading) throws JsonFormatException;
    }

    private final String name;
    private final Function<T, Json> writer;
    private final Reader<T> reader;

    JsonForm(String name, Function<T, Json> writer, Reader<T> reader) {
        this.name = name;
        this.writer = writer;
        this.reader = reader;
    }

    Json write(T value) {
        return writer.apply(value);
    }

    /** Reads a value; a value that a constructor refuses is a format error, without the constructor's message. */
    T read(Json json, JsonReading reading) throws JsonFormatException {
        try {
            return reader.read(json, reading);
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new JsonFormatException("value refused by " + name, json.offset());
        }
    }
}
