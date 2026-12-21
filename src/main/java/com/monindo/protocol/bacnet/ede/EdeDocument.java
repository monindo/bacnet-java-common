package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The content of an EDE file: its header and its data points. The record is immutable.
 *
 * <p>Equality includes the warnings: a document that the application builds has none, so a document that reads back
 * equal to it read back without a warning.
 *
 * @param header   the header
 * @param points   the data points, in the order of the file; each pair of device and object is there once. The record
 *                 keeps an unmodifiable copy.
 * @param warnings what the reader reported about the file, in the order of the file; empty for a document that the
 *                 application builds. The record keeps an unmodifiable copy.
 */
public record EdeDocument(EdeHeader header, List<EdePoint> points, List<EdeWarning> warnings) {

    /** What makes two points the same one. */
    record Key(int deviceInstance, ObjectIdentifier object) {
    }

    /**
     * Checks the points, and copies the lists.
     *
     * @throws NullPointerException     if a component, a point or a warning is {@code null}
     * @throws IllegalArgumentException if a pair of device and object is there twice
     */
    public EdeDocument {
        Objects.requireNonNull(header, "header");
        points = List.copyOf(points);
        warnings = List.copyOf(warnings);
        Set<Key> seen = new HashSet<>();
        for (EdePoint point : points) {
            if (!seen.add(new Key(point.deviceInstance(), point.object()))) {
                throw new IllegalArgumentException("object " + point.object() + " of device "
                        + point.deviceInstance() + " appears twice");
            }
        }
    }

    /**
     * A document without warnings.
     *
     * @param header the header
     * @param points the data points; each pair of device and object is there once
     * @throws NullPointerException     if {@code header}, {@code points} or a point is {@code null}
     * @throws IllegalArgumentException if a pair of device and object is there twice
     */
    public EdeDocument(EdeHeader header, List<EdePoint> points) {
        this(header, points, List.of());
    }
}
