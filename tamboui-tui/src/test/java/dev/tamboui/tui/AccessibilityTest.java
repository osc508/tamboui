/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
package dev.tamboui.tui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.tamboui.terminal.TestBackend;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.widgets.paragraph.Paragraph;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.osc508.Element;
import io.github.osc508.Role;
import io.github.osc508.Tree;

@Timeout(20)
class AccessibilityTest {

    private static final String QUERY = "\033[?2508$p";

    @Test
    @DisplayName("the name is made from the main class or the jar")
    void nameOfCommand() {
        assertThat(Accessibility.nameOf("com.example.FileManagerDemo --all")).isEqualTo("File Manager Demo");
        assertThat(Accessibility.nameOf("/opt/my_app/log-viewer.jar x")).isEqualTo("log viewer");
        assertThat(Accessibility.nameOf("com.example.Outer$HTTPClient")).isEqualTo("HTTP Client");
        assertThat(Accessibility.nameOf(null)).isEqualTo("Application");
        assertThat(Accessibility.nameOf("")).isEqualTo("Application");
    }

    @Test
    @DisplayName("an app without a source sends nothing")
    void nothingWithoutSource() throws Exception {
        Terminal terminal = new Terminal(true);
        run(terminal, builder -> { }, runner -> { });

        assertThat(terminal.rawOutput()).doesNotContain("2508");
    }

    @Test
    @DisplayName("nothing is sent when accessibility is turned off")
    void nothingWhenTurnedOff() throws Exception {
        Terminal terminal = new Terminal(true);
        run(terminal, builder -> builder.accessibility(false), runner -> runner.accessibility().source(this::tree));

        assertThat(terminal.rawOutput()).doesNotContain("2508");
    }

    @Test
    @DisplayName("a terminal without support gets one question and no tree")
    void questionOnlyWithoutSupport() throws Exception {
        Terminal terminal = new Terminal(false);
        run(terminal, builder -> { }, runner -> runner.accessibility().source(this::tree));

        assertThat(terminal.rawOutput()).containsOnlyOnce(QUERY).doesNotContain("\033]508");
    }

    @Test
    @DisplayName("a terminal with support gets the tree, and it is taken down before the screen is left")
    void treeWithSupport() throws Exception {
        Terminal terminal = new Terminal(true);
        run(terminal, builder -> { }, runner -> runner.accessibility().name("Greeter").source(this::tree));

        assertThat(terminal.rawOutput()).containsOnlyOnce(QUERY).contains("\033]508;t=update")
                .contains("\033[?2508h").contains("\033[?2508l");
        assertThat(terminal.input).as("replies left for the next program").isEmpty();
    }

    @Test
    @DisplayName("an inline app sends its tree too")
    void inlineTree() throws Exception {
        Terminal terminal = new Terminal(true);
        InlineTuiConfig config = InlineTuiConfig.builder(3)
                .pollTimeout(Duration.ofMillis(10)).build();
        try (InlineTuiRunner runner = InlineTuiRunner.create(terminal, config)) {
            runner.accessibility().source(this::tree);
            runner.scheduler().schedule(() -> terminal.type("x"), 300, TimeUnit.MILLISECONDS);
            runner.run((event, r) -> {
                if (event instanceof KeyEvent) {
                    r.quit();
                    return false;
                }
                return true;
            }, frame -> frame.renderWidget(Paragraph.from("Hello"), frame.area()));
        }

        assertThat(terminal.rawOutput()).containsOnlyOnce(QUERY).contains("\033]508;t=update").contains("\033[?2508l");
    }

    private Tree tree() {
        return new Tree(new Element(Role.GROUP).label("Greeter").children(new Element(Role.TEXT).value("Hello")));
    }

    private void run(Terminal terminal, Consumer<TuiConfig.Builder> configure, Consumer<TuiRunner> prepare)
            throws Exception {
        List<String> keys = new ArrayList<>();
        TuiConfig.Builder builder = TuiConfig.builder().backend(terminal).pollTimeout(Duration.ofMillis(10));
        configure.accept(builder);
        try (TuiRunner runner = TuiRunner.create(builder.build())) {
            prepare.accept(runner);
            runner.scheduler().schedule(() -> terminal.type("x"), 300, TimeUnit.MILLISECONDS);
            runner.run((event, r) -> {
                if (event instanceof KeyEvent) {
                    keys.add(((KeyEvent) event).string());
                    r.quit();
                    return false;
                }
                return true;
            }, frame -> frame.renderWidget(Paragraph.from("Hello"), frame.area()));
        }
        assertThat(keys).as("only the key that was pressed").containsExactly("x");
    }

    /** Answers the question for device attributes as a terminal does, and OSC 508's own if it supports it. */
    private static final class Terminal extends TestBackend {
        private final BlockingQueue<Integer> input = new LinkedBlockingQueue<>();
        private final boolean support;

        private Terminal(boolean support) {
            super(40, 5);
            this.support = support;
        }

        @Override
        public void writeRaw(byte[] data) throws IOException {
            super.writeRaw(data);
            String text = new String(data, StandardCharsets.UTF_8);
            if (support && text.contains(QUERY)) {
                type("\033[?2508;2$y");
            }
            if (support && text.contains("\033[?2508h")) {
                type("\033[?508;1;1;4;1024;10000;7y\033[?508;2y");
            }
            if (text.contains("\033[c")) {
                type("\033[?62c");
            }
        }

        private void type(String text) {
            text.codePoints().forEach(input::add);
        }

        @Override
        public int read(int timeoutMs) {
            try {
                Integer c = input.poll(timeoutMs, TimeUnit.MILLISECONDS);
                return c != null ? c : -2;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return -2;
            }
        }

        @Override
        public int peek(int timeoutMs) {
            long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            Integer c;
            while ((c = input.peek()) == null && System.nanoTime() < end) {
                Thread.yield();
            }
            return c != null ? c : -2;
        }
    }
}
