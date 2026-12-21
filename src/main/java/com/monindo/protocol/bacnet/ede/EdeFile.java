package com.monindo.protocol.bacnet.ede;

import java.util.Objects;

/**
 * One of the four files of an EDE set. A file name is a prefix that the parties agree on, an underscore, the suffix
 * of the file and {@code .csv}: for example {@code Plant_EDE.csv} and {@code Plant_StateTexts.csv}.
 */
public enum EdeFile {

    /** The project header and the data points: suffix {@code EDE}. */
    EDE("EDE", "EDE"),
    /** The state texts of binary and multi-state objects: suffix {@code StateTexts}. */
    STATE_TEXTS("StateTexts", "state-text"),
    /** The engineering units in use: suffix {@code Units}. */
    UNITS("Units", "unit"),
    /** The object types in use: suffix {@code ObjTypes}. */
    OBJECT_TYPES("ObjTypes", "object-type");

    /** Most characters of a prefix. */
    static final int MAX_PREFIX_LENGTH = 128;
    /** Characters that a file name cannot hold on common systems, the path separators included. */
    private static final String FORBIDDEN = "/\\:*?\"<>|";

    private final String suffix;
    private final String label;

    EdeFile(String suffix, String label) {
        this.suffix = suffix;
        this.label = label;
    }

    /**
     * The suffix of the file name, without the underscore and the extension.
     *
     * @return {@code EDE}, {@code StateTexts}, {@code Units} or {@code ObjTypes}
     */
    public String suffix() {
        return suffix;
    }

    /**
     * The name of this file in the set with this prefix.
     *
     * @param prefix the prefix of the set, such as a project name: 1 to 128 characters, not {@code .} or
     *               {@code ..}, with no control character and none of {@code / \ : * ? " < > |}
     * @return the prefix, an underscore, the suffix and {@code .csv}
     * @throws IllegalArgumentException if the prefix breaks one of these rules
     */
    public String fileName(String prefix) {
        checkPrefix(prefix);
        return prefix + "_" + suffix + ".csv";
    }

    /** The name of the file in messages: "the EDE file", "the state-text file". */
    String label() {
        return label;
    }

    static void checkPrefix(String prefix) {
        Objects.requireNonNull(prefix, "prefix");
        if (prefix.isEmpty() || prefix.length() > MAX_PREFIX_LENGTH || prefix.equals(".") || prefix.equals("..")) {
            throw new IllegalArgumentException("prefix must have 1 to " + MAX_PREFIX_LENGTH
                    + " characters and must not be . or ..");
        }
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            if (Character.isISOControl(c) || FORBIDDEN.indexOf(c) >= 0) {
                throw new IllegalArgumentException("prefix holds a character that a file name cannot hold");
            }
        }
    }
}
