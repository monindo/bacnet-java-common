package com.monindo.protocol.bacnet.ede;

import java.util.Objects;

/**
 * The first rows of an EDE file.
 *
 * @param projectName      name of the project, may be empty
 * @param referenceVersion version of the point list, may be empty
 * @param lastChanged      time of the last change, free text, may be empty
 * @param author           author of the last change, may be empty
 * @param layoutVersion    column layout: 2, 3 or 4; only layout 4 has the notification class
 */
public record EdeHeader(String projectName, String referenceVersion, String lastChanged, String author,
                        int layoutVersion) {

    /** The first layout version that has a column for the notification class. */
    static final int NOTIFICATION_CLASS_LAYOUT = 4;

    public EdeHeader {
        Objects.requireNonNull(projectName, "projectName");
        Objects.requireNonNull(referenceVersion, "referenceVersion");
        Objects.requireNonNull(lastChanged, "lastChanged");
        Objects.requireNonNull(author, "author");
        if (layoutVersion < 2 || layoutVersion > NOTIFICATION_CLASS_LAYOUT) {
            throw new IllegalArgumentException("layout version must be 2, 3 or 4: " + layoutVersion);
        }
    }
}
