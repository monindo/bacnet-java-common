package com.monindo.protocol.bacnet.ede;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One row of the state-text file of an EDE set. The record is immutable.
 *
 * <p>The row does not say whether it is for binary or for multi-state objects: the object types of the points that
 * refer to it decide. For a binary object the first text is the Inactive_Text and the second the Active_Text; for a
 * multi-state object text <i>n</i> is the text of state <i>n</i>, from 1. {@link EdeSet#stateTexts(EdePoint)} applies
 * this rule.
 *
 * @param reference the reference number that points use, 0 or more; unique in the file
 * @param texts     the texts in the order of the columns. An empty text is an unused state. The record keeps an
 *                  unmodifiable copy without the empty texts at the end.
 */
public record EdeStateText(int reference, List<String> texts) {

    /**
     * Checks the components, and copies the texts.
     *
     * @throws NullPointerException     if {@code texts} or one of its texts is {@code null}
     * @throws IllegalArgumentException if {@code reference} is negative
     */
    public EdeStateText {
        if (reference < 0) {
            throw new IllegalArgumentException("state-text reference must be 0 or more: " + reference);
        }
        List<String> kept = new ArrayList<>(Objects.requireNonNull(texts, "texts"));
        for (String text : kept) {
            Objects.requireNonNull(text, "text");
        }
        int end = kept.size();
        while (end > 0 && kept.get(end - 1).isEmpty()) {
            end--;
        }
        texts = List.copyOf(kept.subList(0, end));
    }
}
