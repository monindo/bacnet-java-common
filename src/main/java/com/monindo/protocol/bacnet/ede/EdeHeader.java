package com.monindo.protocol.bacnet.ede;

import java.util.Objects;

/**
 * The header of an EDE file: its first rows.
 *
 * @param projectName      the name of the project; can be empty
 * @param referenceVersion the version of the point list; can be empty
 * @param lastChanged      the time of the last change, as free text; can be empty
 * @param author           the author of the last change; can be empty
 * @param layoutVersion    the layout of the columns: 2, 3 or 4. Only layout 4 has the notification class.
 */
public record EdeHeader(String projectName, String referenceVersion, String lastChanged, String author,
                        int layoutVersion) {

    /** The first layout version that has a column for the notification class. */
    static final int NOTIFICATION_CLASS_LAYOUT = 4;

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if a text is {@code null}
     * @throws IllegalArgumentException if {@code layoutVersion} is not 2, 3 or 4
     */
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
