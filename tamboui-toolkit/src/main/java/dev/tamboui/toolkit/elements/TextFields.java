/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
package dev.tamboui.toolkit.elements;

import dev.tamboui.toolkit.accessibility.AccessibleNode;
import dev.tamboui.widgets.input.TextInputState;

import io.github.osc508.ActionName;
import io.github.osc508.Element;
import io.github.osc508.Role;
import io.github.osc508.Selection;

/**
 * Describes single-line text inputs to assistive technology.
 */
final class TextFields {

    private TextFields() {
    }

    /**
     * Describes an input, and lets assistive technology change its text and move its cursor.
     *
     * @param onChange runs after the text was changed
     */
    static Element describe(AccessibleNode node, Role role, TextInputState state, Runnable onChange) {
        String text = state.text();
        Element element = node.describe(role)
                .value(text)
                .selection(Selection.fromIndexes(text, state.cursorPosition(), state.cursorPosition()));
        node.onAction(element, ActionName.SET_VALUE, request -> {
            if (request.value() != null) {
                state.setText(request.value());
                state.moveCursorToEnd();
                onChange.run();
            }
        });
        node.onAction(element, ActionName.SET_SELECTION, request -> {
            if (request.selection() != null) {
                int index = request.selection().focusIndex(state.text());
                state.moveCursorToStart();
                while (state.cursorPosition() < index) {
                    state.moveCursorRight();
                }
            }
        });
        return element;
    }
}
