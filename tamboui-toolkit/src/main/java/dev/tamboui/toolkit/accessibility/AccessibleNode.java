/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
package dev.tamboui.toolkit.accessibility;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import dev.tamboui.layout.Rect;
import dev.tamboui.text.CharWidth;

import io.github.osc508.ActionName;
import io.github.osc508.ActionRequest;
import io.github.osc508.Bounds;
import io.github.osc508.Element;
import io.github.osc508.Role;

/**
 * An element that was rendered in a frame, and how it is described to assistive technology.
 * <p>
 * An element describes itself in {@link dev.tamboui.toolkit.element.Element#describe(AccessibleNode)}, right
 * after it was rendered. One that does not is left out, and what was rendered in it takes its place. If
 * nothing was rendered in it, the text that it drew on the screen is used.
 *
 * <pre>{@code
 * public void describe(AccessibleNode node) {
 *     node.describe(Role.LISTBOX).label("Colors");
 *     for (int i = 0; i < colors.size(); i++) {
 *         node.part(Role.OPTION, "color" + i, rowArea(i))
 *             .label(colors.get(i))
 *             .selected(i == selected);
 *     }
 * }
 * }</pre>
 */
public final class AccessibleNode {

    private final Object source;
    private final Rect area;
    private final Rect screen;
    private final String key;
    private final String elementId;
    private final List<AccessibleNode> children = new ArrayList<>();
    private final Map<String, Integer> childCounts = new LinkedHashMap<>();
    private final List<Element> parts = new ArrayList<>();
    private final Map<Element, Map<ActionName, Consumer<ActionRequest>>> actions = new IdentityHashMap<>();
    private final Map<Element, Runnable> selections = new IdentityHashMap<>();
    private final Map<Object, String> groups = new IdentityHashMap<>();
    private final List<Element> trailing = new ArrayList<>();
    private Element description;
    private String text;
    private boolean hidden;

    AccessibleNode(Object source, String key, String elementId, Rect area, Rect screen) {
        this.source = source;
        this.key = key;
        this.elementId = elementId;
        this.area = area;
        this.screen = screen;
    }

    /**
     * Describes the element with a role.
     *
     * @param role what the element is
     * @return the description, to set its label and so on
     */
    public Element describe(Role role) {
        return describe(role, area);
    }

    /**
     * Describes the element with a role, for an element that only draws in a part of its area.
     *
     * @param role what the element is
     * @param area where it is on the screen
     * @return the description, to set its label and so on
     */
    public Element describe(Role role, Rect area) {
        description = new Element(role, key).bounds(boundsOf(area));
        return description;
    }

    /**
     * Describes a part of the element that is no element of its own, such as a row of a table. Parts take the
     * place of whatever was rendered in the element.
     *
     * @param role what the part is
     * @param key  tells the part from the others, and stays the same from frame to frame
     * @param area where the part is on the screen
     * @return the description, to set its label and so on
     */
    public Element part(Role role, String key, Rect area) {
        Element part = new Element(role, partKey(key)).bounds(boundsOf(area));
        parts.add(part);
        return part;
    }

    /**
     * Returns the key of something inside the element, for the elements inside a part.
     *
     * @param key tells it from the others
     * @return the key
     */
    public String partKey(String key) {
        return this.key + "/" + key;
    }

    /**
     * Describes the element as text.
     *
     * @param text the text
     */
    public void text(String text) {
        this.text = text;
    }

    /**
     * Leaves the element out, along with whatever was rendered in it. For decoration.
     */
    public void hide() {
        hidden = true;
    }

    /**
     * Lets assistive technology act on the element or on one of its parts.
     *
     * @param target  what {@link #describe(Role)} or {@link #part(Role, String, Rect)} returned
     * @param action  the action, such as a click
     * @param handler carries out the action, on the render thread
     */
    public void onAction(Element target, ActionName action, Consumer<ActionRequest> handler) {
        actions.computeIfAbsent(target, t -> new LinkedHashMap<>()).put(action, handler);
        Set<ActionName> names = new LinkedHashSet<>(target.actions());
        names.add(action);
        target.actions(names);
    }

    /**
     * Makes a part something that can be selected, such as an option of a list.
     * <p>
     * Moving to the part focuses the element and runs {@code select}. A click also presses Enter, because
     * that is what an application acts on.
     *
     * @param part   what {@link #part(Role, String, Rect)} returned
     * @param select selects the part
     */
    public void onSelect(Element part, Runnable select) {
        selections.put(part, select);
    }

    /**
     * Describes elements that were rendered in this one as a group with a name.
     *
     * @param label   the group's name
     * @param members the elements in it, which were rendered one after the other
     */
    public void group(String label, Collection<? extends dev.tamboui.toolkit.element.Element> members) {
        for (dev.tamboui.toolkit.element.Element member : members) {
            groups.put(member, label);
        }
    }

    /**
     * Adds text that is on the screen after everything that was rendered in the element, such as a title in
     * the bottom border.
     *
     * @param key  tells the text from the element's other parts
     * @param text the text
     */
    public void trailingText(String key, String text) {
        String cleaned = clean(text);
        if (!cleaned.isEmpty()) {
            trailing.add(new Element(Role.TEXT, partKey(key)).value(cleaned));
        }
    }

    /**
     * Returns the text that describes the element and what was rendered in it, on one line.
     *
     * @return the text, which may be empty
     */
    public String text() {
        return clean(rawText()).replace('\n', ' ');
    }

    /**
     * Returns what was rendered for an element inside this one.
     *
     * @param element the element
     * @return its node, or null if it was not rendered
     */
    public AccessibleNode child(dev.tamboui.toolkit.element.Element element) {
        for (AccessibleNode child : children) {
            if (child.source == element) {
                return child;
            }
        }
        return null;
    }

    /**
     * Returns where the element was rendered.
     *
     * @return the area
     */
    public Rect area() {
        return area;
    }

    // What the tree is built from

    void addChild(AccessibleNode child) {
        children.add(child);
    }

    void removeChild(AccessibleNode child) {
        children.remove(child);
    }

    String keyFor(Object child, String childId) {
        // Generated ids are new for every new element, and most applications make new elements for each frame
        if (childId != null && !childId.startsWith("_auto_")) {
            return "#" + childId;
        }
        String type = child.getClass().getSimpleName();
        int count = childCounts.merge(type, 1, Integer::sum);
        return key + "/" + type + count;
    }

    Object source() {
        return source;
    }

    String key() {
        return key;
    }

    String elementId() {
        return elementId;
    }

    boolean isHidden() {
        return hidden;
    }

    boolean hasText() {
        return text != null;
    }

    Element description() {
        return description;
    }

    List<Element> parts() {
        return parts;
    }

    List<Element> trailing() {
        return trailing;
    }

    Map<Element, Runnable> selections() {
        return selections;
    }

    String groupOf(AccessibleNode child) {
        return groups.get(child.source);
    }

    List<AccessibleNode> children() {
        return children;
    }

    Map<Element, Map<ActionName, Consumer<ActionRequest>>> actions() {
        return actions;
    }

    /**
     * The text of the element, with the spaces it has on the screen. Rendered elements next to each other
     * only have a space between them if there is a gap.
     */
    String rawText() {
        if (hidden) {
            return "";
        }
        if (text != null) {
            return text;
        }
        if (description != null && description.label() != null) {
            return description.value() == null ? description.label() : description.label() + " " + description.value();
        }
        if (description != null && description.value() != null) {
            return description.value();
        }
        StringBuilder sb = new StringBuilder();
        AccessibleNode previous = null;
        String previousText = "";
        for (AccessibleNode child : children) {
            String childText = child.rawText();
            if (childText.isEmpty()) {
                continue;
            }
            if (previous != null && (previous.area.y() != child.area.y()
                    || child.area.x() > previous.area.x() + CharWidth.of(previousText))) {
                sb.append(' ');
            }
            sb.append(childText);
            previous = child;
            previousText = childText;
        }
        return sb.toString();
    }

    /** Bounds have to be on the screen, and an element can be partly or completely off it. */
    Bounds boundsOf(Rect rect) {
        if (rect == null) {
            return null;
        }
        Rect visible = rect.intersection(screen);
        return visible.isEmpty() ? null
                : new Bounds(visible.x() - screen.x(), visible.y() - screen.y(), visible.width(), visible.height());
    }

    /**
     * Takes out what only means something to the eye: spaces that line things up, and the characters that
     * draw borders, bars and spinners.
     */
    static String clean(String text) {
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            StringBuilder cleaned = new StringBuilder();
            boolean space = false;
            for (int i = 0; i < line.length(); ) {
                int c = line.codePointAt(i);
                i += Character.charCount(c);
                if (Character.isWhitespace(c) || Character.isSpaceChar(c) || isDrawing(c)) {
                    space = true;
                } else {
                    if (space && cleaned.length() > 0) {
                        cleaned.append(' ');
                    }
                    space = false;
                    cleaned.appendCodePoint(c);
                }
            }
            if (cleaned.length() > 0) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(cleaned);
            }
        }
        return sb.toString();
    }

    private static boolean isDrawing(int c) {
        return (c >= 0x2500 && c <= 0x259F)    // box drawing and block elements
                || (c >= 0x2800 && c <= 0x28FF)    // braille patterns, which draw spinners and charts
                || (c >= 0x1FB00 && c <= 0x1FBFF)  // symbols for legacy computing
                || Character.getType(c) == Character.PRIVATE_USE;
    }
}
