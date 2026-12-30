package dev.tamboui.docs.snippets;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.Size;
import dev.tamboui.toolkit.accessibility.AccessibleNode;
import dev.tamboui.toolkit.app.ToolkitRunner;
import dev.tamboui.toolkit.element.Element;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.toolkit.element.StyledElement;
import dev.tamboui.toolkit.event.EventResult;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.widgets.input.TextInputState;
import io.github.osc508.Role;
import io.github.osc508.Tree;

import java.nio.file.Path;
import java.util.List;

import static dev.tamboui.toolkit.Toolkit.*;

/**
 * Code snippets for accessibility.adoc documentation.
 * Each method contains tagged regions that are included in the documentation.
 */
@SuppressWarnings({"unused", "UnnecessaryLocalVariable"})
public class AccessibilitySnippets {

    TextInputState query = new TextInputState();
    List<Path> files = List.of();
    int current;
    int stars;

    void label() {
        // tag::label[]
        textInput(query).accessible(input -> input.label("Search"));
        // end::label[]
    }

    void roles() {
        // tag::roles[]
        Element[] rows = new Element[files.size()];
        for (int i = 0; i < rows.length; i++) {
            int index = i;
            rows[i] = row(text(files.get(i)), text(files.get(i).toFile().length()))
                .accessible(Role.OPTION, option -> option
                    .selected(index == current)
                    .pos(index + 1)
                    .size(rows.length));
        }
        column(rows).accessible(Role.LISTBOX, list -> list.label("Files"));
        // end::roles[]
    }

    // tag::describe[]
    class Rating extends StyledElement<Rating> {

        @Override
        public Size preferredSize(int availableWidth, int availableHeight, RenderContext context) {
            return Size.of(5, 1);
        }

        @Override
        protected void renderContent(Frame frame, Rect area, RenderContext context) {
            frame.buffer().setString(area.x(), area.y(), "★".repeat(stars), Style.EMPTY);
        }

        @Override
        public void describe(AccessibleNode node) {
            node.describe(Role.IMAGE).label(stars + " of 5 stars");
        }
    }
    // end::describe[]

    void runner() throws Exception {
        // tag::runner[]
        try (ToolkitRunner runner = ToolkitRunner.create()) {
            runner.accessibility().name("File Manager");
            runner.run(() -> text("Press c to copy").focusable().onKeyEvent(event -> {
                runner.accessibility().announce("Copied to clipboard");
                return EventResult.HANDLED;
            }));
        }
        // end::runner[]
    }

    void tuiRunner() throws Exception {
        // tag::tui-runner[]
        try (TuiRunner runner = TuiRunner.create()) {
            runner.accessibility().source(() -> new Tree(
                new io.github.osc508.Element(Role.GROUP).label("Greeter").children(
                    new io.github.osc508.Element(Role.TEXT).value("Hello"))));
            // ...
        }
        // end::tui-runner[]
    }

    void off() {
        // tag::off[]
        TuiConfig config = TuiConfig.builder()
            .accessibility(false)
            .build();
        // end::off[]
    }
}
