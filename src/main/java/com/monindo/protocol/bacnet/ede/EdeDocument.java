package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The content of an EDE file.
 *
 * @param header the first rows
 * @param points the data points in file order; a device and object appear once
 */
public record EdeDocument(EdeHeader header, List<EdePoint> points) {

    /** What makes two points the same one. */
    record Key(int deviceInstance, ObjectIdentifier object) {
    }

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
