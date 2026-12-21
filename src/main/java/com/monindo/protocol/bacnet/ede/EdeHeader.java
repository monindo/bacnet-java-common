package com.monindo.protocol.bacnet.ede;

import java.util.Objects;

/**
 * The project header of an EDE file: the values of its labelled header rows. The record is immutable.
 *
 * @param projectName      the name of the project and its location ({@code PROJECT_NAME}); can be empty
 * @param referenceVersion the version of the point list ({@code VERSION_OF_REFERENCEFILE}); can be empty
 * @param lastChanged      the date and time of the last change, as free text ({@code TIMESTAMP_OF_LAST_CHANGE}); can
 *                         be empty
 * @param author           the author of the last change ({@code AUTHOR_OF_LAST_CHANGE}); can be empty
 * @param layout           the layout of the file that was read ({@code VERSION_OF_LAYOUT}). The writer always writes
 *                         layout 2.3, whatever this value is.
 */
public record EdeHeader(String projectName, String referenceVersion, String lastChanged, String author,
                        EdeLayout layout) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public EdeHeader {
        Objects.requireNonNull(projectName, "projectName");
        Objects.requireNonNull(referenceVersion, "referenceVersion");
        Objects.requireNonNull(lastChanged, "lastChanged");
        Objects.requireNonNull(author, "author");
        Objects.requireNonNull(layout, "layout");
    }

    /**
     * A header of layout 2.3, the layout that the writer writes.
     *
     * @param projectName      the name of the project and its location; can be empty
     * @param referenceVersion the version of the point list; can be empty
     * @param lastChanged      the date and time of the last change, as free text; can be empty
     * @param author           the author of the last change; can be empty
     * @throws NullPointerException if a text is {@code null}
     */
    public EdeHeader(String projectName, String referenceVersion, String lastChanged, String author) {
        this(projectName, referenceVersion, lastChanged, author, EdeLayout.V2_3);
    }
}
