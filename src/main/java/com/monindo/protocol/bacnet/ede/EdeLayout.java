package com.monindo.protocol.bacnet.ede;

import java.util.Objects;
import java.util.Optional;

/**
 * The layout version of an EDE file: the value of its {@code VERSION_OF_LAYOUT} row, which decides the columns.
 *
 * <p>Layout 2.3 has 17 columns; layouts 2.0, 2.1 and 2.2 have 16, without the notification class. The reader refuses
 * every other version. The writer always writes 2.3.
 */
public enum EdeLayout {

    /** Layout 2.0: 16 columns. */
    V2_0("2.0", 16),
    /** Layout 2.1: 16 columns; the column "writable" became "settable". */
    V2_1("2.1", 16),
    /** Layout 2.2: 16 columns. */
    V2_2("2.2", 16),
    /** Layout 2.3: 17 columns, the last one the notification class. The writer writes this layout. */
    V2_3("2.3", 17);

    private final String text;
    private final int columns;

    EdeLayout(String text, int columns) {
        this.text = text;
        this.columns = columns;
    }

    /**
     * The version as the {@code VERSION_OF_LAYOUT} row writes it.
     *
     * @return the text, such as {@code 2.3}
     */
    public String text() {
        return text;
    }

    /**
     * The number of columns of a data row in this layout. A file may have more: the reader ignores them.
     *
     * @return 16 for layouts 2.0 to 2.2, 17 for layout 2.3
     */
    public int columns() {
        return columns;
    }

    /**
     * Whether a data row of this layout has the notification-class column.
     *
     * @return {@code true} for layout 2.3 only
     */
    public boolean hasNotificationClass() {
        return columns > 16;
    }

    /**
     * The layout of a version text. Spaces around the text are ignored, and a decimal comma counts as a decimal
     * point: a spreadsheet with a German country setting writes {@code 2,3}.
     *
     * @param text the value of a {@code VERSION_OF_LAYOUT} row
     * @return the layout, or empty for any other text, such as {@code 4} or {@code 2.30}
     */
    public static Optional<EdeLayout> of(String text) {
        String version = Objects.requireNonNull(text, "text").strip().replace(',', '.');
        for (EdeLayout layout : values()) {
            if (layout.text.equals(version)) {
                return Optional.of(layout);
            }
        }
        return Optional.empty();
    }
}
