/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
package dev.tamboui.toolkit.accessibility;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.layout.Rect;
import dev.tamboui.toolkit.element.StyledElement;
import dev.tamboui.toolkit.elements.Row;
import dev.tamboui.toolkit.event.EventRouter;
import dev.tamboui.toolkit.focus.FocusManager;
import dev.tamboui.tui.bindings.Bindings;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;

import io.github.osc508.ActionName;
import io.github.osc508.ActionRequest;
import io.github.osc508.Element;
import io.github.osc508.Role;
import io.github.osc508.Tree;

/**
 * Builds the accessibility tree of a frame from the elements that are rendered in it.
 * <p>
 * <strong>INTERNAL USE ONLY</strong> - Elements describe themselves with
 * {@link dev.tamboui.toolkit.element.Element#describe(AccessibleNode)}.
 * <p>
 * The render context reports each element as it is rendered, so the tree has what is on the screen, whatever
 * the application puts together its elements from. Elements that only arrange others are left out.
 */
public final class AccessibilityTreeBuilder {

    private static final int MAX_LABEL_LENGTH = 200;

    /** Roles whose content is their value. */
    private static final Set<Role> TEXT_ROLES = EnumSet.of(Role.TEXT, Role.PARAGRAPH, Role.STATUS, Role.ALERT,
            Role.TIMER, Role.NOTE, Role.CODE);

    /** Roles that are named by their content, and have no elements in them. */
    private static final Set<Role> NAMED_BY_CONTENT = EnumSet.of(Role.HEADING, Role.BUTTON, Role.LINK,
            Role.CHECKBOX, Role.RADIO, Role.SWITCH, Role.OPTION, Role.LIST_ITEM, Role.MENU_ITEM,
            Role.MENU_ITEM_CHECKBOX, Role.MENU_ITEM_RADIO, Role.TAB, Role.TREE_ITEM, Role.CELL, Role.GRID_CELL,
            Role.COLUMN_HEADER, Role.ROW_HEADER, Role.TOOLTIP);

    /** Roles that respond to a click like they do to Enter. */
    private static final Set<Role> PRESSABLE = EnumSet.of(Role.BUTTON, Role.LINK, Role.CHECKBOX, Role.RADIO,
            Role.SWITCH, Role.MENU_ITEM, Role.MENU_ITEM_CHECKBOX, Role.MENU_ITEM_RADIO, Role.TAB, Role.OPTION);

    /** Roles where the user is on one of the elements inside. */
    private static final Set<Role> COMPOSITE = EnumSet.of(Role.LISTBOX, Role.TREE, Role.GRID, Role.MENU,
            Role.MENU_BAR, Role.RADIO_GROUP);

    /** Roles that a focused container passes its keys to. */
    private static final Set<Role> CONTROLS = EnumSet.of(Role.TEXTBOX, Role.SEARCHBOX, Role.COMBOBOX,
            Role.CHECKBOX, Role.SWITCH, Role.SLIDER, Role.SPIN_BUTTON);

    /** Roles that a panel's title is better as the name of than as a group around them. */
    private static final Set<Role> TAKES_TITLE = EnumSet.of(Role.LISTBOX, Role.LIST, Role.TREE, Role.GRID,
            Role.TABLE, Role.MENU, Role.TEXTBOX, Role.SEARCHBOX, Role.TAB_LIST, Role.PROGRESS_BAR, Role.IMAGE);

    private final FocusManager focusManager;
    private final EventRouter eventRouter;
    private final Deque<AccessibleNode> open = new ArrayDeque<>();
    private Rect screen;
    private AccessibleNode root;

    private Map<Element, Map<ActionName, Consumer<ActionRequest>>> handlers = new IdentityHashMap<>();
    private Map<String, Map<ActionName, Consumer<ActionRequest>>> handlersByKey = Collections.emptyMap();
    private Set<Element> plainTexts = Collections.newSetFromMap(new IdentityHashMap<>());
    private Bindings bindings;
    private Element focused;

    /**
     * Creates a builder.
     *
     * @param focusManager knows which element has the focus
     * @param eventRouter  gets the events that actions turn into
     */
    public AccessibilityTreeBuilder(FocusManager focusManager, EventRouter eventRouter) {
        this.focusManager = focusManager;
        this.eventRouter = eventRouter;
    }

    // While a frame is rendered

    /**
     * Starts a frame.
     *
     * @param screen the area that the application draws in
     */
    public void begin(Rect screen) {
        this.screen = screen;
        open.clear();
        root = new AccessibleNode(null, "root", null, screen, screen);
        open.push(root);
    }

    /**
     * Says that an element is about to be rendered.
     *
     * @param element the element
     * @param area    where it is rendered
     */
    public void enter(dev.tamboui.toolkit.element.Element element, Rect area) {
        AccessibleNode parent = open.peek();
        String id = element.id();
        AccessibleNode node = new AccessibleNode(element, parent.keyFor(element, id), id, area, screen);
        parent.addChild(node);
        open.push(node);
    }

    /**
     * Says that the element that was entered last is rendered, and describes it.
     *
     * @param buffer what it was rendered to
     */
    public void exit(Buffer buffer) {
        AccessibleNode node = open.pop();
        ((dev.tamboui.toolkit.element.Element) node.source()).describe(node);
        if (node.description() == null && !node.hasText() && node.children().isEmpty() && node.parts().isEmpty()) {
            // Nothing says what this is, but what it drew can be read as text
            node.text(textIn(buffer, node.area()));
        }
    }

    /**
     * Says that the element that was entered last failed to render.
     */
    public void fail() {
        AccessibleNode node = open.pop();
        open.peek().removeChild(node);
    }

    private static String textIn(Buffer buffer, Rect area) {
        Rect visible = area.intersection(buffer.area());
        StringBuilder sb = new StringBuilder();
        for (int y = visible.top(); y < visible.bottom(); y++) {
            if (y > visible.top()) {
                sb.append('\n');
            }
            for (int x = visible.left(); x < visible.right(); x++) {
                Cell cell = buffer.get(x, y);
                if (!cell.isContinuation()) {
                    sb.append(cell.symbol());
                }
            }
        }
        return sb.toString();
    }

    // After a frame

    /**
     * Builds the tree of the last frame.
     *
     * @param name     the application's name
     * @param bindings the bindings for the events that actions turn into
     * @return the tree
     */
    public Tree build(String name, Bindings bindings) {
        this.bindings = bindings;
        handlers = new IdentityHashMap<>();
        plainTexts = Collections.newSetFromMap(new IdentityHashMap<>());
        focused = null;

        Element top = new Element(Role.GROUP, "root").label(name);
        if (root != null) {
            top.children(childrenOf(root, null));
        }
        nameFields(top);

        // A dialog takes all keys, whatever has the focus behind it
        Element dialog = lastDialog(top);
        if (dialog != null) {
            if (dialog.description() == null) {
                dialog.description(textsIn(dialog));
            }
            if (focused == null || !contains(dialog, focused)) {
                focused = focusTarget(dialog.children());
                if (focused == null) {
                    focused = dialog;
                }
            }
        }
        if (focused == null) {
            // Without anything focusable, every element is offered the keys
            focused = focusTarget(top.children());
        }

        handlersByKey = new HashMap<>();
        index(top, new HashSet<>());
        return new Tree(top).focus(focused == null ? top.key() : focused.key());
    }

    /**
     * Carries out an action on an element of the last tree.
     *
     * @param request the action
     */
    public void perform(ActionRequest request) {
        Consumer<ActionRequest> handler =
                handlersByKey.getOrDefault(request.key(), Collections.emptyMap()).get(request.name());
        if (handler != null) {
            handler.accept(request);
        }
    }

    /**
     * Describes a node with no element, one, or with what is inside it.
     *
     * @param owner the id of the closest focusable element around it, or null
     */
    private List<Element> describe(AccessibleNode node, String owner) {
        if (node.isHidden()) {
            return Collections.emptyList();
        }
        dev.tamboui.toolkit.element.Element source = (dev.tamboui.toolkit.element.Element) node.source();
        StyledElement<?> styled = source instanceof StyledElement ? (StyledElement<?>) source : null;
        boolean focusable = source.isFocusable() && node.elementId() != null;
        String nodeOwner = focusable ? node.elementId() : owner;

        List<Element> children = childrenOf(node, nodeOwner);
        Element element = node.description();
        Role role = styled != null ? styled.accessibleRole() : null;
        AccessibleProperties properties = styled != null ? styled.accessibleProperties() : null;

        if (role != null && element != null) {
            element.role(role);
        } else if (role != null) {
            element = node.describe(role);
            if (TEXT_ROLES.contains(role)) {
                element.value(AccessibleNode.clean(node.rawText()));
                children = Collections.emptyList();
            } else if (NAMED_BY_CONTENT.contains(role)) {
                element.label(node.text());
                children = Collections.emptyList();
            }
        } else if (element == null) {
            element = describeUnknown(node, styled, children, focusable);
            if (element != null && children.size() > 1) {
                // A row of texts was put together to one
                children = Collections.emptyList();
            }
        }
        if (properties != null) {
            if (element == null) {
                element = node.describe(Role.GROUP);
            }
            properties.applyTo(element);
            plainTexts.remove(element);
        }

        boolean hasFocus = focusable && focusManager.isFocused(node.elementId()) && !hasNodeOf(node, node.elementId());
        if (element == null) {
            if (hasFocus) {
                focused = focusTarget(children);
                if (focused == null && node.key().length() > 0 && children != null && !children.isEmpty()) {
                    return Collections.singletonList(focusGroup(node, children));
                }
            }
            return children;
        }

        if (!children.isEmpty()) {
            element.children(children);
        }
        addActions(node, element, styled, focusable, nodeOwner);
        if (role == null && properties == null && element.role() == Role.GROUP && children.size() == 1
                && children.get(0).label() == null && TAKES_TITLE.contains(children.get(0).role())) {
            element = children.get(0).label(element.label());
        }
        if (hasFocus) {
            focused = focusTarget(Collections.singletonList(element));
            if (focused == null) {
                focused = element;
            }
        }
        return Collections.singletonList(element);
    }

    /** Describes an element that says nothing about itself, if it has any text of its own. */
    private Element describeUnknown(AccessibleNode node, StyledElement<?> styled, List<Element> children,
            boolean focusable) {
        boolean leaf = children.isEmpty() && node.children().isEmpty();
        boolean clickable = styled != null && styled.mouseEventHandler() != null;
        if (leaf || (node.source() instanceof Row && children.size() > 1 && plainTexts.containsAll(children))) {
            String text = leaf ? AccessibleNode.clean(node.rawText()) : node.text();
            if (text.isEmpty()) {
                return null;
            }
            if (clickable) {
                return node.describe(Role.BUTTON).label(node.text());
            }
            if (focusable) {
                return node.describe(Role.GROUP).label(node.text());
            }
            Element element = node.describe(Role.TEXT).value(text);
            plainTexts.add(element);
            return element;
        }
        return null;
    }

    /** The focus needs an element to be on, even if it is on something that only arranges others. */
    private Element focusGroup(AccessibleNode node, List<Element> children) {
        Element group = node.describe(Role.GROUP).children(children);
        String text = node.text();
        if (text.length() <= MAX_LABEL_LENGTH) {
            group.label(text);
        }
        focused = group;
        return group;
    }

    private List<Element> childrenOf(AccessibleNode node, String owner) {
        List<Element> elements = new ArrayList<>();
        if (!node.parts().isEmpty()) {
            for (Element part : node.parts()) {
                elements.add(part);
                addPartActions(node, part, owner);
            }
        } else {
            Element group = null;
            for (AccessibleNode child : inReadingOrder(node.children())) {
                List<Element> described = describe(child, owner);
                String label = node.groupOf(child);
                if (label == null || described.isEmpty()) {
                    group = null;
                    elements.addAll(described);
                    continue;
                }
                if (group == null || !label.equals(group.label())) {
                    group = new Element(Role.GROUP, node.key() + "/group/" + label).label(label);
                    elements.add(group);
                }
                List<Element> members = new ArrayList<>(group.children());
                members.addAll(described);
                group.children(members);
            }
        }
        elements.addAll(node.trailing());
        return elements;
    }

    /** From top to bottom and left to right, because some layouts render their middle or the focus last. */
    private static List<AccessibleNode> inReadingOrder(List<AccessibleNode> nodes) {
        List<AccessibleNode> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.<AccessibleNode>comparingInt(node -> node.area().y())
                .thenComparingInt(node -> node.area().x()));
        return sorted;
    }

    // Focus

    /**
     * Returns the element that keys go to when they go to something around these: a control, or the current
     * item of a list. A container that has the focus passes its keys on to what is in it.
     */
    private static Element focusTarget(List<Element> elements) {
        Element tab = null;
        for (Element element : elements) {
            Role role = element.role();
            if (CONTROLS.contains(role)) {
                return element;
            }
            if (COMPOSITE.contains(role)) {
                Element selected = selectedIn(element);
                return selected != null ? selected : element;
            }
            if (role == Role.TAB_LIST) {
                if (tab == null) {
                    tab = selectedIn(element);
                }
                continue;
            }
            Element target = focusTarget(element.children());
            if (target != null && target.role() == Role.TAB) {
                tab = tab == null ? target : tab;
            } else if (target != null) {
                return target;
            }
        }
        return tab;
    }

    private static Element selectedIn(Element element) {
        for (Element child : element.children()) {
            if (Boolean.TRUE.equals(child.selected())) {
                return child;
            }
            Element selected = selectedIn(child);
            if (selected != null) {
                return selected;
            }
        }
        return null;
    }

    /** Whether a node inside this one has the same id, like the element that a lazy element creates. */
    private static boolean hasNodeOf(AccessibleNode node, String id) {
        for (AccessibleNode child : node.children()) {
            if (id.equals(child.elementId()) || hasNodeOf(child, id)) {
                return true;
            }
        }
        return false;
    }

    private static Element lastDialog(Element element) {
        List<Element> children = element.children();
        for (int i = children.size() - 1; i >= 0; i--) {
            Element dialog = lastDialog(children.get(i));
            if (dialog != null) {
                return dialog;
            }
        }
        return element.role() == Role.DIALOG || element.role() == Role.ALERT_DIALOG ? element : null;
    }

    private static boolean contains(Element parent, Element element) {
        if (parent == element) {
            return true;
        }
        for (Element child : parent.children()) {
            if (contains(child, element)) {
                return true;
            }
        }
        return false;
    }

    private static String textsIn(Element dialog) {
        StringBuilder sb = new StringBuilder();
        for (Element child : dialog.children()) {
            if (child.role() == Role.TEXT && child.value() != null) {
                sb.append(sb.length() > 0 ? "\n" : "").append(child.value());
            }
        }
        return sb.length() == 0 || sb.length() > MAX_LABEL_LENGTH ? null : sb.toString();
    }

    /** A field without a name is named by the text right before it, which is how it is labelled on the screen. */
    private static void nameFields(Element parent) {
        Element previous = null;
        for (Element child : parent.children()) {
            if (CONTROLS.contains(child.role()) && child.label() == null && previous != null
                    && previous.role() == Role.TEXT && previous.value() != null
                    && previous.value().length() <= MAX_LABEL_LENGTH) {
                child.label(previous.value().replaceAll("\\s*:$", ""));
            }
            nameFields(child);
            previous = child;
        }
    }

    // Actions

    private void addActions(AccessibleNode node, Element element, StyledElement<?> styled, boolean focusable,
            String owner) {
        node.actions().getOrDefault(element, Collections.emptyMap()).forEach((name, handler) ->
                handle(element, name, request -> {
                    focus(owner);
                    handler.accept(request);
                }));
        if (focusable) {
            handle(element, ActionName.FOCUS, request -> focus(node.elementId()));
        }
        if (element.actions().contains(ActionName.CLICK)) {
            return;
        }
        if (styled != null && styled.mouseEventHandler() != null && NAMED_BY_CONTENT.contains(element.role())) {
            handle(element, ActionName.CLICK, request -> {
                int x = node.area().x() + node.area().width() / 2;
                int y = node.area().y() + node.area().height() / 2;
                eventRouter.route(MouseEvent.press(MouseButton.LEFT, x, y, bindings));
                eventRouter.route(MouseEvent.release(MouseButton.LEFT, x, y));
            });
        } else if (focusable && PRESSABLE.contains(element.role())) {
            handle(element, ActionName.CLICK, request -> {
                focus(node.elementId());
                pressEnter();
            });
        }
    }

    private void addPartActions(AccessibleNode node, Element part, String owner) {
        node.actions().getOrDefault(part, Collections.emptyMap()).forEach((name, handler) ->
                handle(part, name, request -> {
                    focus(owner);
                    handler.accept(request);
                }));
        Runnable select = node.selections().get(part);
        if (select != null) {
            handle(part, ActionName.FOCUS, request -> {
                focus(owner);
                select.run();
            });
            handle(part, ActionName.CLICK, request -> {
                focus(owner);
                select.run();
                pressEnter();
            });
        }
    }

    private void focus(String id) {
        if (id != null) {
            focusManager.setFocus(id);
        }
    }

    private void pressEnter() {
        eventRouter.route(KeyEvent.ofKey(KeyCode.ENTER, bindings));
    }

    private void handle(Element element, ActionName name, Consumer<ActionRequest> handler) {
        handlers.computeIfAbsent(element, e -> new HashMap<>()).put(name, handler);
        Set<ActionName> names = new LinkedHashSet<>(element.actions());
        names.add(name);
        element.actions(names);
    }

    /** Makes keys unique, which ids given by the application may not be, and looks up actions by them. */
    private void index(Element element, Set<String> used) {
        String key = element.key();
        if (key == null || !used.add(key)) {
            int n = 2;
            while (!used.add(key + "~" + n)) {
                n++;
            }
            key = key + "~" + n;
            element.key(key);
        }
        Map<ActionName, Consumer<ActionRequest>> elementHandlers = handlers.get(element);
        if (elementHandlers != null) {
            handlersByKey.put(key, elementHandlers);
        }
        for (Element child : element.children()) {
            index(child, used);
        }
    }
}
