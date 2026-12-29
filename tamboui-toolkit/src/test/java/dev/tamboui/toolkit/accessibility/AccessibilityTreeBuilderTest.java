/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
package dev.tamboui.toolkit.accessibility;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Constraint;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.Toolkit;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.toolkit.element.ElementRegistry;
import dev.tamboui.toolkit.elements.ListElement;
import dev.tamboui.toolkit.event.EventRouter;
import dev.tamboui.toolkit.focus.FocusManager;
import dev.tamboui.tui.bindings.BindingSets;
import dev.tamboui.widgets.form.BooleanFieldState;
import dev.tamboui.widgets.form.FieldType;
import dev.tamboui.widgets.input.TextAreaState;
import dev.tamboui.widgets.input.TextInputState;
import dev.tamboui.widgets.table.TableState;
import dev.tamboui.widgets.tree.TreeNode;

import static dev.tamboui.toolkit.Toolkit.*;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.osc508.ActionName;
import io.github.osc508.ActionRequest;
import io.github.osc508.Role;
import io.github.osc508.Selection;
import io.github.osc508.Tree;

class AccessibilityTreeBuilderTest {

    private final FocusManager focusManager = new FocusManager();
    private final EventRouter eventRouter = new EventRouter(focusManager, new ElementRegistry());
    private final AccessibilityTreeBuilder builder = new AccessibilityTreeBuilder(focusManager, eventRouter);
    private Tree tree;

    @Test
    @DisplayName("text before a field names it, and the panel is a group")
    void fieldNamedByTextBeforeIt() {
        TextInputState name = new TextInputState("👩‍👩‍👧 日本 🇸🇪");

        assertThat(describe(panel("Profile", row(text("Name: "), textInput(name).id("name"))))).isEqualTo(lines(
                "group \"App\"",
                "  group \"Profile\"",
                "    text value=\"Name:\"",
                "    textbox \"Name\" value=\"👩‍👩‍👧 日本 🇸🇪\" caret=11 [set_value, set_selection, focus] *"));
    }

    @Test
    @DisplayName("elements are read from top to bottom, whatever order they are rendered in")
    void readingOrder() {
        assertThat(describe(dock().top(text("Top")).bottom(text("Bottom")).center(text("Middle")))).isEqualTo(lines(
                "group \"App\" *",
                "  text value=\"Top\"",
                "  text value=\"Middle\"",
                "  text value=\"Bottom\""));
    }

    @Test
    @DisplayName("a dialog takes the focus from what is behind it")
    void dialogHasFocus() {
        assertThat(describe(column(list("a").focusable().id("list"), dialog("Delete?", text("Really")))))
                .contains("  dialog \"Delete?\" (Really) *").contains("option \"a\"").doesNotContain("option \"a\" *");
    }

    @Test
    @DisplayName("the selected option of a focused list has the focus, and a click selects another")
    void listOptions() throws Exception {
        ListElement<?> list = list("a", "日本", "c").selected(1).id("list").focusable().title("Files");

        String tree = describe(list);
        assertThat(tree).isEqualTo(lines(
                "group \"App\"",
                "  listbox \"Files\" [focus]",
                "    option \"a\" 1/3 [focus, click]",
                "    option \"日本\" selected 2/3 [focus, click] *",
                "    option \"c\" 3/3 [focus, click]"));

        perform("c", ActionName.CLICK);
        assertThat(describe(list)).contains("option \"c\" selected 3/3 [focus, click] *");
    }

    @Test
    @DisplayName("an item without any text in view is left out")
    void blankItemLeftOut() {
        assertThat(describe(list("a", "", "c").selected(0))).doesNotContain("option \"\"").contains("\"c\" 3/3");
    }

    @Test
    @DisplayName("assistive technology can type in a field and move its cursor")
    void textActions() {
        TextInputState state = new TextInputState("old");
        Element field = textInput(state).id("field").title("Search");
        describe(field);

        builder.perform(ActionRequest.setValue(keyOf("Search"), "👩‍👩‍👧 日本"));
        assertThat(state.text()).isEqualTo("👩‍👩‍👧 日本");
        describe(field);
        builder.perform(ActionRequest.setSelection(keyOf("Search"), new Selection(6, 6)));
        state.insert('x');
        assertThat(state.text()).isEqualTo("👩‍👩‍👧 x日本");
    }

    @Test
    @DisplayName("what is typed in a masked field is not sent")
    void maskedFieldIsSecret() {
        assertThat(describe(formField("Password", new TextInputState("hunter2")).masked()))
                .contains("textbox \"Password\"").doesNotContain("hunter2").doesNotContain("*******");
    }

    @Test
    @DisplayName("a toggle is a switch that a click changes")
    void toggle() {
        BooleanFieldState state = new BooleanFieldState(true);
        Element toggle = formField("Dark mode", state).type(FieldType.TOGGLE).id("dark");
        assertThat(describe(toggle)).contains("switch \"Dark mode\" checked=true [click, focus] *");

        perform("Dark mode", ActionName.CLICK);
        assertThat(state.value()).isFalse();
    }

    @Test
    @DisplayName("a table has rows, headers and cells")
    void table() {
        assertThat(describe(Toolkit.table().header("Name", "Size").row("a", "1").row("b", "2")
                .widths(Constraint.length(5), Constraint.length(5)).state(new TableState()).title("Files")))
                .isEqualTo(lines(
                        "group \"App\" *",
                        "  table \"Files\"",
                        "    row \"Name, Size\"",
                        "      columnheader \"Name\"",
                        "      columnheader \"Size\"",
                        "    row \"a, 1\"",
                        "      cell \"a\"",
                        "      cell \"1\"",
                        "    row \"b, 2\"",
                        "      cell \"b\"",
                        "      cell \"2\""));
    }

    @Test
    @DisplayName("a tree tells the level and what is expanded")
    void tree() {
        TreeNode<String> src = TreeNode.of("src", "src").add(TreeNode.of("A.java", "A.java").leaf()).expanded();

        assertThat(describe(Toolkit.tree(src).title("Project").id("tree")))
                .contains("tree \"Project\"").contains("treeitem \"src\" selected expanded").contains("treeitem \"A.java\" level=2");
    }

    @Test
    @DisplayName("tabs, text areas and gauges have their own roles")
    void otherElements() {
        assertThat(describe(tabs("One", "Two").selected(1))).contains("tab \"One\" 1/2").contains("tab \"Two\" selected 2/2");
        assertThat(describe(textArea(new TextAreaState("a\nb")).title("Notes")))
                .contains("textbox \"Notes\" value=\"a\\nb\"");
        assertThat(describe(gauge(0.35).title("Copy").label("35%"))).contains("progressbar \"Copy\" value=\"35%\" num=35");
        assertThat(describe(lineGauge(0.35).label("Copying: "))).contains("progressbar \"Copying\" num=35");
    }

    @Test
    @DisplayName("an app can give an element another role and label")
    void accessibleOverrides() {
        assertThat(describe(text(" OK ").focusable().id("ok").accessible(Role.BUTTON)))
                .contains("button \"OK\" [focus, click] *");
        assertThat(describe(column(text("a.txt")).accessible(Role.OPTION, option -> option.label("a, text").selected(true))))
                .contains("option \"a, text\" selected");
    }

    private static String lines(String... lines) {
        return String.join("\n", lines);
    }

    private void perform(String label, ActionName action) {
        builder.perform(new ActionRequest(keyOf(label), action));
    }

    private String keyOf(String label) {
        return find(tree.root(), label).key();
    }

    private static io.github.osc508.Element find(io.github.osc508.Element element, String label) {
        if (label.equals(element.label())) {
            return element;
        }
        for (io.github.osc508.Element child : element.children()) {
            io.github.osc508.Element found = find(child, label);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private String describe(Element root) {
        return describe(root, 40, 10);
    }

    private String describe(Element root, int width, int height) {
        Rect area = new Rect(0, 0, width, height);
        focusManager.clearFocusables();
        eventRouter.clear();
        DefaultRenderContext context = new DefaultRenderContext(focusManager, eventRouter);
        context.setAccessibility(builder);
        builder.begin(area);
        context.renderDescribed(root, Frame.forTesting(Buffer.empty(area)), area);
        context.registerElement(root, area);
        if (focusManager.focusedId() == null && !focusManager.focusOrder().isEmpty()) {
            focusManager.setFocus(focusManager.focusOrder().get(0)); // as the runner does
        }
        tree = builder.build("App", BindingSets.defaults());
        return tree.format().trim();
    }
}
