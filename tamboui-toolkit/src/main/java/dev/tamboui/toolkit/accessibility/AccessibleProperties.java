/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
package dev.tamboui.toolkit.accessibility;

import io.github.osc508.Element;

/**
 * Sets what assistive technology is told about an element, such as its label.
 * <p>
 * The {@link Element} is OSC 508's description of an element, not the TamboUI element itself.
 */
@FunctionalInterface
public interface AccessibleProperties {

    /**
     * Sets properties on the description of an element.
     *
     * @param description the description
     */
    void applyTo(Element description);
}
