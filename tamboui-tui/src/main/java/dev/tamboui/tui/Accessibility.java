/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
package dev.tamboui.tui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import dev.tamboui.terminal.Backend;
import dev.tamboui.tui.bindings.Bindings;
import dev.tamboui.tui.event.EventParser;

import io.github.osc508.ActionRequest;
import io.github.osc508.Client;
import io.github.osc508.Element;
import io.github.osc508.Role;
import io.github.osc508.Tree;

/**
 * Describes an application to screen readers and other assistive technology.
 * <p>
 * After each frame, the runner sends the terminal a tree of what is on screen, with
 * <a href="https://osc508.github.io">OSC 508</a>. A terminal without support for it is asked once,
 * and gets nothing more. Trees are only built while something reads them.
 * <p>
 * Applications built with the TamboUI Toolkit get their trees from their elements. Others can describe
 * themselves with {@link #source(Supplier)}:
 *
 * <pre>{@code
 * runner.accessibility()
 *     .name("Counter")
 *     .source(() -> new Tree(new Element(Role.GROUP).children(
 *         new Element(Role.STATUS).value("Count: " + count))));
 * }</pre>
 * <p>
 * Without a source, nothing is sent at all. Set everything up before the runner starts.
 */
public final class Accessibility {

    private static final Duration CLOSE_TIMEOUT = Duration.ofMillis(250);
    private static final int READ_TIMEOUT_MS = 10;

    private final Backend backend;
    private final Bindings bindings;
    private final boolean enabled;

    /** What the terminal sent, from the input thread to the render thread. */
    private final Queue<String> received = new ConcurrentLinkedQueue<>();

    private String name;
    private Supplier<Tree> source;
    private Consumer<ActionRequest> onAction;
    private Runnable redraw;
    private volatile Client client;
    private boolean redrawNeeded;

    Accessibility(Backend backend, Bindings bindings, boolean enabled) {
        this.backend = backend;
        this.bindings = bindings;
        this.enabled = enabled;
    }

    /**
     * Sets the name of the application, which is the first thing a screen reader says about it.
     * <p>
     * By default, it is made from the name of the main class.
     *
     * @param name the application's name
     * @return this object
     */
    public Accessibility name(String name) {
        this.name = name;
        return this;
    }

    /**
     * Returns the name of the application.
     *
     * @return the name
     */
    public String name() {
        if (name == null) {
            name = nameOf(System.getProperty("sun.java.command"));
        }
        return name;
    }

    /**
     * Sets what describes the application. It is called on the render thread after a frame, and only
     * while something reads the trees.
     *
     * @param source returns what is on screen now
     * @return this object
     */
    public Accessibility source(Supplier<Tree> source) {
        this.source = source;
        return this;
    }

    /**
     * Sets what carries out the actions that assistive technology asks for, such as a click. It is
     * called on the render thread, and the application is drawn again afterwards.
     *
     * @param onAction carries out an action
     * @return this object
     */
    public Accessibility onAction(Consumer<ActionRequest> onAction) {
        this.onAction = onAction;
        return this;
    }

    /**
     * Returns whether anything reads the trees.
     *
     * @return true if the next frame's tree will be asked for
     */
    public boolean isWanted() {
        Client c = client;
        return c != null && c.wanted();
    }

    /**
     * Has a screen reader say something that is not on screen, such as "Copied to clipboard".
     * <p>
     * Something that is on screen is better described as an element with {@link Role#STATUS}.
     *
     * @param text what to say
     */
    public void announce(String text) {
        Client c = client;
        if (c != null) {
            c.announce(text);
        }
    }

    /**
     * Asks the terminal whether it supports OSC 508, if there is a source to describe the application.
     *
     * @param redraw draws a frame, and calls {@link #publish()}
     */
    void start(Runnable redraw) {
        if (!enabled || source == null || client != null) {
            return;
        }
        this.redraw = redraw;
        Client c = new Client(name(), this::write)
                .textActions(true)
                .onDemand(() -> redrawNeeded = true);
        if (onAction != null) {
            c.onAction(action -> {
                redrawNeeded = true;
                onAction.accept(action);
            });
        }
        client = c;
        try {
            c.start();
        } catch (UnsupportedOperationException e) {
            // The backend has no raw output, so nothing can be sent
            client = null;
        }
    }

    /** Sends what the source says is on screen now. */
    void publish() {
        if (isWanted()) {
            publish(source.get());
        }
    }

    /** Sends the error that is on screen in place of the application. */
    void publishError(String message) {
        if (isWanted()) {
            publish(new Tree(new Element(Role.GROUP, "error").label(name()).children(
                    new Element(Role.ALERT, "error/message").value("Error: " + message),
                    new Element(Role.TEXT, "error/keys").value("Press 'q' to quit, arrows to scroll"))));
        }
    }

    private void publish(Tree tree) {
        if (tree != null) {
            client.publish(tree);
        }
    }

    /**
     * Keeps a sequence that the terminal sent, until {@link #receive()}. Called on the input thread.
     */
    void offer(String sequence) {
        received.add(sequence);
    }

    /** Handles what the terminal sent. Called on the render thread. */
    void receive() {
        feed();
        if (redrawNeeded && redraw != null) {
            redrawNeeded = false;
            redraw.run();
        }
    }

    private void feed() {
        String sequence;
        while ((sequence = received.poll()) != null) {
            Client c = client;
            if (c != null) {
                c.feed(sequence);
            }
        }
    }

    /**
     * Takes the tree down, and waits until the terminal has sent its last reply, which the next program
     * to read the terminal would otherwise get as typing.
     *
     * @param reader reads the terminal, or did until it was stopped
     */
    void close(TerminalInputReader reader) {
        Client c = client;
        if (c == null) {
            return;
        }
        c.onAction(null);
        feed();
        c.close(Duration.ZERO);
        long start = System.nanoTime();
        try {
            while (!c.drained() && System.nanoTime() - start < CLOSE_TIMEOUT.toNanos()) {
                if (reader.isAlive()) {
                    TimeUnit.MILLISECONDS.sleep(READ_TIMEOUT_MS);
                } else {
                    long readStart = System.nanoTime();
                    EventParser.readEvent(backend, READ_TIMEOUT_MS, bindings, this::offer);
                    if (received.isEmpty()
                            && System.nanoTime() - readStart < TimeUnit.MILLISECONDS.toNanos(1)) {
                        // A backend may return early; avoid spinning
                        TimeUnit.MILLISECONDS.sleep(1);
                    }
                }
                feed();
            }
        } catch (IOException e) {
            // The terminal is gone, so there is no reply to wait for
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        client = null;
    }

    private void write(String text) {
        try {
            backend.writeRaw(text.getBytes(StandardCharsets.US_ASCII));
            backend.flush();
        } catch (IOException e) {
            // Drawing the next frame fails in the same way, and reports it
        }
    }

    /** Makes a name like "File Manager Demo" from a command like "com.example.FileManagerDemo --all". */
    static String nameOf(String command) {
        String main = command == null ? "" : command.trim().split("\\s", 2)[0];
        if (main.endsWith(".jar")) {
            main = main.substring(0, main.length() - ".jar".length());
        }
        main = main.substring(Math.max(main.lastIndexOf('/'), Math.max(main.lastIndexOf('\\'), main.lastIndexOf('.'))) + 1);
        main = main.substring(main.lastIndexOf('$') + 1);
        String words = main.replaceAll("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])", " ")
                .replaceAll("[-_]+", " ").trim();
        return words.isEmpty() ? "Application" : words;
    }
}
