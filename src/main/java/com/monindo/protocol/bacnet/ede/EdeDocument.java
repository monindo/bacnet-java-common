package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The content of an EDE file: its header and its data points.
 *
 * @param header the header
 * @param points the data points, in the order of the file; each pair of device and object is there once. The record
 *               keeps an unmodifiable copy.
 */
public record EdeDocument(EdeHeader header, List<EdePoint> points) {

    /** What makes two points the same one. */
    record Key(int deviceInstance, ObjectIdentifier object) {
    }

    /**
     * Checks the points, and copies the list.
     *
     * @throws NullPointerException     if {@code header}, {@code points} or a point is {@code null}
     * @throws IllegalArgumentException if a pair of device and object is there twice, or if a point has a
     *                                  notification class and the layout version is not 4
     */
    public EdeDocument {
        Objects.requireNonNull(header, "header");
        points = List.copyOf(points);
        Set<Key> seen = new HashSet<>();
        for (EdePoint point : points) {
            if (!seen.add(new Key(point.deviceInstance(), point.object()))) {
                throw new IllegalArgumentException("object " + point.object() + " of device "
                        + point.deviceInstance() + " appears twice");
            }
            if (header.layoutVersion() < EdeHeader.NOTIFICATION_CLASS_LAYOUT
                    && point.notificationClass().isPresent()) {
                throw new IllegalArgumentException("only layout version 4 holds a notification class");
            }
        }
    }
}
