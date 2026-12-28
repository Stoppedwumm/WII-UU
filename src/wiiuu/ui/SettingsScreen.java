package wiiuu.ui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.event.KeyEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import wiiuu.core.AudioOutput;
import wiiuu.core.Changelog;
import wiiuu.core.Config;
import wiiuu.core.GameSystem;
import wiiuu.core.Systems;
import wiiuu.core.Updater;
import wiiuu.core.ReleaseArchive;
import wiiuu.input.KeyMap;
import wiiuu.input.PadButton;

/**
 * WII-UU's settings, drawn on the TV like the rest of the menu (no window of the operating
 * system's): categories down the left, their settings on the right, pages for each console and
 * for the keyboard keys, all steered with a phone, a controller, the keyboard or the mouse.
 * Every change applies (and is saved) straight away.
 *
 * <p>Text is typed on an on-screen keyboard (or a real one, which also pastes with Ctrl+V);
 * folders and programs are picked in a built-in file browser. The list scrolls smoothly to
 * whatever is chosen, and with the mouse wheel.
 */
public final class SettingsScreen {

    /** What the settings can do beyond the config file; Main fills it in. */
    public record Services(Config config, wiiuu.core.OpenBased openBased, Supplier<String> gamepadBase,
                    Runnable showGuide, Runnable restartIntoGuide, Runnable restartForUser,
                    Updater updater, Runnable exitForUpgrade,
                    Runnable onClosed, wiiuu.core.Scraper scraper, Runnable findCovers,
                    wiiuu.core.Achievements achievements, Consumer<String> askPhone, BooleanSupplier phoneAsked,
                    BooleanSupplier phonesConnected, Supplier<wiiuu.net.GamepadServer> gamepad,
                    Supplier<wiiuu.core.RaConnect> ra) {}

    // ---- rows -----------------------------------------------------------------------------------

    /** One line of a page. */
    private abstract static class Row {
        final String label, help;
        Rectangle2D rect;                                  // where it was drawn (for the mouse)
        float knob = -1;                                   // switches: knob position, animated

        Row(String label, String help) {
            this.label = label;
            this.help = help;
        }

        boolean focusable() {
            return true;
        }

        /** What is shown on the right (null: nothing). */
        String value() {
            return null;
        }

        /** Left / right on the row: true if it used them (else they move between the columns). */
        boolean adjust(int dir) {
            return false;
        }

        void activate() {
        }

        /** How tall, in rows. */
        float height() {
            return 1;
        }
    }

    private final class Toggle extends Row {
        final BooleanSupplier get;
        final Consumer<Boolean> set;

        Toggle(String label, String help, BooleanSupplier get, Consumer<Boolean> set) {
            super(label, help);
            this.get = get;
            this.set = set;
        }

        @Override
        boolean adjust(int dir) {
            if (get.getAsBoolean() != dir > 0) activate();
            else Sfx.bump();
            return true;
        }

        @Override
        void activate() {
            boolean on = !get.getAsBoolean();
            set.accept(on);
            Sfx.select();
            mascotToggled(label, on);
        }
    }

    private final class Choice extends Row {
        final Supplier<List<String>> names;
        final IntSupplier index;
        final IntConsumer set;

        Choice(String label, String help, Supplier<List<String>> names, IntSupplier index, IntConsumer set) {
            super(label, help);
            this.names = names;
            this.index = index;
            this.set = set;
        }

        @Override
        String value() {
            List<String> n = names.get();
            int i = index.getAsInt();
            return i >= 0 && i < n.size() ? n.get(i) : "";
        }

        @Override
        boolean adjust(int dir) {
            int n = names.get().size();
            if (n == 0) return true;
            set.accept(Math.floorMod(index.getAsInt() + dir, n));
            Sfx.move();
            return true;
        }

        @Override
        void activate() {
            adjust(1);
        }
    }

    private final class NumberRow extends Row {
        final int min, max;
        final IntSupplier get;
        final IntConsumer set;

        NumberRow(String label, String help, int min, int max, IntSupplier get, IntConsumer set) {
            super(label, help);
            this.min = min;
            this.max = max;
            this.get = get;
            this.set = set;
        }

        @Override
        String value() {
            return Integer.toString(get.getAsInt());
        }

        @Override
        boolean adjust(int dir) {
            int v = Math.max(min, Math.min(max, get.getAsInt() + dir));
            if (v == get.getAsInt()) Sfx.bump();
            else {
                set.accept(v);
                Sfx.move();
            }
            return true;
        }

        @Override
        void activate() {
            edit(label, Integer.toString(get.getAsInt()), false, s -> {
                try {
                    set.accept(Math.max(min, Math.min(max, Integer.parseInt(s.trim()))));
                } catch (NumberFormatException e) {
                    note = "That isn't a number";
                }
            });
        }
    }

    private final class Text extends Row {
        final Supplier<String> get;
        final Consumer<String> set;
        final boolean secret;
        final String empty;

        Text(String label, String help, Supplier<String> get, Consumer<String> set, boolean secret, String empty) {
            super(label, help);
            this.get = get;
            this.set = set;
            this.secret = secret;
            this.empty = empty;
        }

        @Override
        String value() {
            String v = get.get();
            if (v == null || v.isEmpty()) return empty;
            return secret ? "•".repeat(Math.min(12, v.length())) : v;
        }

        @Override
        void activate() {
            Sfx.select();
            edit(label, secret ? "" : get.get(), secret, set);
        }
    }

    private final class Action extends Row {
        final Runnable run;
        final Supplier<String> status;
        final String confirm;                              // non-null: A twice
        long armed;

        Action(String label, String help, Runnable run, Supplier<String> status, String confirm) {
            super(label, help);
            this.run = run;
            this.status = status;
            this.confirm = confirm;
        }

        @Override
        String value() {
            if (armed != 0 && System.currentTimeMillis() - armed < 4000) return confirm;
            return status == null ? null : status.get();
        }

        @Override
        void activate() {
            if (confirm != null && (armed == 0 || System.currentTimeMillis() - armed > 4000)) {
                armed = System.currentTimeMillis();
                Sfx.select();
                return;
            }
            armed = 0;
            Sfx.select();
            run.run();
        }
    }

    /** Opens another page. */
    private final class Link extends Row {
        final Supplier<Page> page;
        final Supplier<String> status;

        Link(String label, String help, Supplier<String> status, Supplier<Page> page) {
            super(label, help);
            this.page = page;
            this.status = status;
        }

        @Override
        String value() {
            return status == null ? null : status.get();
        }

        @Override
        void activate() {
            Sfx.select();
            push(page.get());
        }
    }

    /** A key on the keyboard for a GamePad button: left / right go through the keys, A waits for one. */
    private final class KeyRow extends Row {
        final int player;
        final PadButton button;

        KeyRow(int player, PadButton button) {
            super(buttonLabel(button), "A, then press the key on the keyboard (or ◀ ▶ to go through them). "
                    + "Emulators get this key while a game runs.");
            this.player = player;
            this.button = button;
        }

        @Override
        String value() {
            if (capturing == this) return "Press a key… (Esc: cancel)";
            String k = new KeyMap(config).keyName(player, button);
            return k == null || k.isBlank() ? "(none)" : k;
        }

        @Override
        boolean adjust(int dir) {
            List<String> all = new ArrayList<>(KeyMap.allNames());
            java.util.Collections.sort(all);
            all.add(0, "");
            int at = Math.max(0, all.indexOf(new KeyMap(config).keyName(player, button)));
            setKey(all.get(Math.floorMod(at + dir, all.size())));
            Sfx.move();
            return true;
        }

        void setKey(String name) {
            config.set("keys.p" + player + "." + button.name(), name.equals(KeyMap.defaultKey(player, button)) ? null : name);
            config.save();
        }

        @Override
        void activate() {
            capturing = this;
            Sfx.select();
        }
    }

    /** A GamePad button on a controller's page: A waits for the controller button that should be it. */
    private final class PadMapRow extends Row {
        final String id, controller;
        final PadButton target;
        long since;

        PadMapRow(String id, String controller, PadButton target) {
            super(buttonLabel(target), "A, then press the button on the controller that should be " + buttonLabel(target)
                    + ". The button that was it gets the other one's job (they swap).");
            this.id = id;
            this.controller = controller;
            this.target = target;
        }

        @Override
        String value() {
            wiiuu.net.GamepadServer g = sv.gamepad().get();
            if (waiting == this) {
                if (System.currentTimeMillis() - since < 10_000) return "Press it on the controller… (Esc: cancel)";
                stopWaiting();
            }
            if (g == null) return "";
            List<String> from = g.remaps().sources(controller, target);
            if (from.isEmpty()) return "(none)";
            List<String> names = new ArrayList<>();
            for (String f : from) names.add(wiiuu.input.PadRemap.describe(f));
            String v = String.join(" + ", names);
            return from.size() == 1 && from.get(0).equals(target.name()) ? v : "▸ " + v;
        }

        @Override
        void activate() {
            wiiuu.net.GamepadServer g = sv.gamepad().get();
            if (g == null) return;
            stopWaiting();
            waiting = this;
            since = System.currentTimeMillis();
            Sfx.select();
            g.captureButton(id, physical -> javax.swing.SwingUtilities.invokeLater(() -> {
                if (waiting != this) return;
                waiting = null;
                g.remaps().assign(controller, target, physical);
                g.releaseController(id);
                say(wiiuu.input.PadRemap.describe(physical) + " is " + buttonLabel(target) + " now");
                Sfx.select();
                view.repaint();
            }));
        }
    }

    private void stopWaiting() {
        if (waiting == null) return;
        waiting = null;
        wiiuu.net.GamepadServer g = sv.gamepad().get();
        if (g != null) g.captureButton(null, null);
    }

    private final class Info extends Row {
        Info(String text) {
            super(text, null);
        }

        @Override
        boolean focusable() {
            return false;
        }

        @Override
        float height() {
            return -1;                                     // as tall as its wrapped text
        }
    }

    private final class Header extends Row {
        Header(String text) {
            super(text, null);
        }

        @Override
        boolean focusable() {
            return false;
        }

        @Override
        float height() {
            return 0.8f;
        }
    }

    /** A page: a title and its rows (made again whenever it is shown, so they're up to date). */
    private record Page(String title, Supplier<List<Row>> rows) {}

    // ---- state ------------------------------------------------------------------------------------

    private final MenuView view;
    private final Services sv;
    private final Config config;
    private final boolean achievementsOnly;
    private final long opened = System.currentTimeMillis();
    private long closing;

    private final List<String> categories = new ArrayList<>(List.of("Look & sound", "Games", "GamePad & players", "OpenBased", "System"));
    private int category;
    private boolean inSidebar = true;

    /** pages opened from a category (systems, keys, folders, ...); empty: the category itself */
    private final List<Page> stack = new ArrayList<>();
    private final List<Integer> focusStack = new ArrayList<>();
    private Page page;
    private List<Row> rows = List.of();
    private int focus;
    private float scroll, scrollGoal;                       // content offset in pixels
    private float contentHeight, viewHeight;
    private final float[] frame = new float[4];
    private float[] frameGoal;
    private boolean frameSet;
    private long changed = System.currentTimeMillis();
    private int slideDir = 1;
    private String note;                                    // a passing message at the bottom
    private long noteAt;
    private KeyRow capturing;
    /** a controller button row waiting for the button to be pressed on that controller */
    private PadMapRow waiting;
    private Editor editor;
    private LinuxNetworkPicker networkPreview;

    /** Keep the developer preview modal without letting input reach the settings underneath. */
    private void dismissNetworkPreviewIfClosed() {
        if (networkPreview != null && networkPreview.closed()) networkPreview = null;
    }

    SettingsScreen(MenuView view, Services services) {
        this(view, services, false, null);
    }

    SettingsScreen(MenuView view, Services services, boolean achievementsOnly, wiiuu.core.Game game) {
        this.view = view;
        this.sv = services;
        this.config = services.config();
        this.achievementsOnly = achievementsOnly;
        if (config.getBool("dev.unlocked", false)) categories.add("Developer");
        if (achievementsOnly) {
            category = 1;
            page = game == null ? achievementViewerPage() : localGameAchievementsPage(game);
            inSidebar = false;
            reload(true);
        } else showCategory(0);
        Sfx.select();
    }

    private void showCategory(int c) {
        if (c != category || page == null) mascotCategory(c);
        category = c;
        stack.clear();
        focusStack.clear();
        page = categoryPage(c);
        reload(true);
    }

    /** Makes the rows again (after a change that adds or removes some). */
    private void reload(boolean toTop) {
        rows = page.rows().get();
        if (toTop) {
            focus = firstFocusable();
            scroll = scrollGoal = 0;
            changed = System.currentTimeMillis();
        }
        focus = Math.max(0, Math.min(focus, rows.size() - 1));
        if (!rows.isEmpty() && !rows.get(focus).focusable()) focus = firstFocusable();
    }

    private int firstFocusable() {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).focusable()) return i;
        return 0;
    }

    private void push(Page p) {
        stack.add(page);
        focusStack.add(focus);
        page = p;
        slideDir = 1;
        reload(true);
        inSidebar = false;
    }

    private void pop() {
        page = stack.remove(stack.size() - 1);
        int f = focusStack.remove(focusStack.size() - 1);
        slideDir = -1;
        reload(true);
        focus = Math.min(f, rows.size() - 1);
    }

    void close() {
        if (networkPreview != null) {
            networkPreview = null; // preview contains only synthetic networks
        }
        if (closing != 0) return;
        closing = System.currentTimeMillis();
        Sfx.back();
    }

    boolean isClosing() {
        return closing != 0;
    }

    // ---- input ------------------------------------------------------------------------------------

    void navigate(int dx, int dy) {
        if (closing != 0) return;
        if (networkPreview != null) {
            networkPreview.navigate(dx, dy);
            return;
        }
        if (editor != null) {
            editor.navigate(dx, dy);
            return;
        }
        capturing = null;
        stopWaiting();
        if (inSidebar) {
            if (dy != 0) {
                int c = category + dy;
                if (c < 0 || c >= categories.size()) Sfx.bump();
                else {
                    slideDir = dy;
                    showCategory(c);
                    Sfx.move();
                }
            } else if (dx > 0 && hasFocusable()) {
                inSidebar = false;
                Sfx.move();
            } else Sfx.bump();
            return;
        }
        if (dy != 0) {
            int i = focus;
            do i += dy; while (i >= 0 && i < rows.size() && !rows.get(i).focusable());
            if (i < 0 || i >= rows.size()) {
                Sfx.bump();
                if (dy < 0) scrollGoal = 0;               // show the text above the first setting
                return;
            }
            focus = i;
            Sfx.move();
            return;
        }
        Row r = rows.isEmpty() ? null : rows.get(focus);
        if (r != null && r.adjust(dx)) return;
        if (dx < 0) {
            if (!stack.isEmpty()) {
                pop();
                Sfx.back();
            } else if (achievementsOnly) {
                close();
            } else {
                inSidebar = true;
                Sfx.move();
            }
        } else Sfx.bump();
    }

    private boolean hasFocusable() {
        for (Row r : rows) if (r.focusable()) return true;
        return false;
    }

    void activate() {
        if (closing != 0) return;
        if (networkPreview != null) {
            networkPreview.activate();
            dismissNetworkPreviewIfClosed();
            return;
        }
        if (editor != null) {
            editor.press();
            return;
        }
        if (inSidebar) {
            if (hasFocusable()) {
                inSidebar = false;
                Sfx.select();
            }
            return;
        }
        if (!rows.isEmpty() && rows.get(focus).focusable()) rows.get(focus).activate();
    }

    void back() {
        if (closing != 0) return;
        if (networkPreview != null) {
            networkPreview.back();
            dismissNetworkPreviewIfClosed();
            return;
        }
        if (editor != null) {
            editor.backspace();
            return;
        }
        if (capturing != null) {
            capturing = null;
            Sfx.back();
            return;
        }
        if (waiting != null) {
            stopWaiting();
            Sfx.back();
            return;
        }
        if (!stack.isEmpty()) {
            pop();
            Sfx.back();
        } else if (achievementsOnly) {
            close();
        } else if (!inSidebar) {
            inSidebar = true;
            Sfx.back();
        } else {
            close();
        }
    }

    /** L / R: the category before / after (in the editor: moves the cursor). */
    void page(int delta) {
        if (closing != 0) return;
        if (networkPreview != null) {
            networkPreview.navigate(0, delta);
            return;
        }
        if (editor != null) {
            editor.moveCaret(delta);
            return;
        }
        if (achievementsOnly) {
            navigate(0, Integer.signum(delta));
            return;
        }
        int c = category + delta;
        if (c < 0 || c >= categories.size()) {
            Sfx.bump();
            return;
        }
        slideDir = delta;
        showCategory(c);
        inSidebar = false;
        if (!hasFocusable()) inSidebar = true;
        Sfx.move();
    }

    /** + on a GamePad: finishes typing. */
    void plus() {
        if (networkPreview != null) {
            if (networkPreview.typing()) networkPreview.keyPressed(new KeyEvent(view,
                    KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, KeyEvent.VK_ENTER, '\n'));
            else networkPreview.activate();
            dismissNetworkPreviewIfClosed();
            return;
        }
        if (editor != null) editor.done();
    }

    /** Whether the keyboard's keys should come here as they are (typing, or waiting for a key). */
    boolean wantsKeys() {
        return networkPreview != null || editor != null || capturing != null || waiting != null;
    }

    void keyPressed(KeyEvent e) {
        if (networkPreview != null) {
            if (networkPreview.typing()) networkPreview.keyPressed(e);
            else switch (e.getKeyCode()) {
                case KeyEvent.VK_ESCAPE, KeyEvent.VK_BACK_SPACE -> networkPreview.back();
                case KeyEvent.VK_UP -> networkPreview.navigate(0, -1);
                case KeyEvent.VK_DOWN -> networkPreview.navigate(0, 1);
                case KeyEvent.VK_LEFT -> networkPreview.navigate(-1, 0);
                case KeyEvent.VK_RIGHT -> networkPreview.navigate(1, 0);
                case KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> networkPreview.activate();
                default -> { }
            }
            dismissNetworkPreviewIfClosed();
            return;
        }
        if (waiting != null) {
            if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {         // the controller's button is awaited, not a key
                stopWaiting();
                Sfx.back();
            }
            return;
        }
        if (capturing != null) {
            if (e.getKeyCode() != KeyEvent.VK_ESCAPE) {
                String name = KeyMap.nameOf(e.getKeyCode());
                if (!name.isEmpty()) capturing.setKey(name);
                Sfx.select();
            } else Sfx.back();
            capturing = null;
            return;
        }
        if (editor != null) editor.key(e);
    }

    void keyTyped(char c) {
        if (networkPreview != null) {
            networkPreview.keyTyped(c);
            return;
        }
        if (editor != null) editor.typed(c);
    }

    void wheel(int notches) {
        if (networkPreview != null) {
            networkPreview.navigate(0, Integer.signum(notches));
            return;
        }
        if (editor != null) return;
        scrollGoal = clampScroll(scrollGoal + notches * viewHeight * 0.12f);
        wheelAt = System.currentTimeMillis();
    }

    private long wheelAt;

    void click(double x, double y) {
        if (closing != 0) return;
        if (networkPreview != null) {
            networkPreview.click(x, y);
            dismissNetworkPreviewIfClosed();
            return;
        }
        if (editor != null) {
            editor.click(x, y);
            return;
        }
        if (closeRect != null && closeRect.contains(x, y)) {
            close();
            return;
        }
        if (backRect != null && backRect.contains(x, y) && !stack.isEmpty()) {
            pop();
            Sfx.back();
            return;
        }
        for (int i = 0; !achievementsOnly && i < categories.size(); i++) {
            if (categoryRects[i] != null && categoryRects[i].contains(x, y)) {
                if (i != category || !stack.isEmpty()) {
                    slideDir = i > category ? 1 : -1;
                    showCategory(i);
                }
                inSidebar = true;
                Sfx.move();
                return;
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.rect == null || !r.focusable() || !r.rect.contains(x, y)) continue;
            focus = i;
            inSidebar = false;
            capturing = null;
            // choices: the arrows on the right go back and forth
            if ((r instanceof Choice || r instanceof NumberRow || r instanceof KeyRow) && x > r.rect.getMaxX() - r.rect.getHeight() * 1.2) r.adjust(1);
            else if ((r instanceof Choice || r instanceof NumberRow || r instanceof KeyRow) && arrowLeft(r, x)) r.adjust(-1);
            else r.activate();
            return;
        }
    }

    private boolean arrowLeft(Row r, double x) {
        Float at = leftArrowX.get(r);
        return at != null && Math.abs(x - at) < r.rect.getHeight() * 0.6;
    }

    private final java.util.Map<Row, Float> leftArrowX = new java.util.IdentityHashMap<>();

    private void say(String text) {
        note = text;
        noteAt = System.currentTimeMillis();
    }

    // ---- the pages ----------------------------------------------------------------------------------

    private Page categoryPage(int c) {
        return switch (c) {
            case 0 -> new Page("Look & sound", this::lookRows);
            case 1 -> new Page("Games", this::gameRows);
            case 2 -> new Page("GamePad & players", this::padRows);
            case 3 -> new Page("OpenBased", this::openBasedRows);
            case 4 -> new Page("System", this::systemRows);
            default -> new Page("Developer", this::devRows);
        };
    }

    private Toggle toggle(String label, String help, String key, boolean def, Runnable after) {
        return new Toggle(label, help, () -> config.getBool(key, def), on -> {
            config.set(key, Boolean.toString(on));
            config.save();
            if (after != null) after.run();
        });
    }

    private List<AudioOutput.Device> audioDevices = List.of(new AudioOutput.Device(AudioOutput.DEFAULT, "System default"));

    private Page audioOutputPage() {
        return new Page("Audio output device", () -> {
            List<Row> r = new ArrayList<>();
            audioDevices = AudioOutput.devices();
            r.add(new Info("Menu music and sounds switch now. Choccy Milk and other built-in playback use the chosen device when started. External players use their own or the system output."));
            String selected = config.get(AudioOutput.KEY, AudioOutput.DEFAULT);
            if (audioDevices.stream().noneMatch(d -> d.id().equals(selected)))
                r.add(new Info("The saved device is unavailable. WII-UU falls back to the system default until it can open it again."));
            for (AudioOutput.Device device : audioDevices) {
                r.add(new Action(device.label(), "Select this output.", () -> {
                    config.set(AudioOutput.KEY, device.id().isEmpty() ? null : device.id());
                    config.save();
                    MenuAudio.get().setOutput(device.id());
                    say("Audio output: " + device.label());
                }, () -> device.id().equals(config.get(AudioOutput.KEY, AudioOutput.DEFAULT)) ? "Selected" : null, null));
            }
            r.add(new Action("Refresh devices", "Scan again after connecting headphones, HDMI or USB audio.", () -> {
                MenuAudio.get().setOutput(config.get(AudioOutput.KEY, AudioOutput.DEFAULT));
                reload(false);
            }, null, null));
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) {
                r.add(new Link("Linux system output", "Change the system-wide PulseAudio / PipeWire output for external games and apps.",
                        null, this::linuxAudioPage));
            }
            return r;
        });
    }

    private Page linuxAudioPage() {
        return new Page("Linux system output", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("This changes the operating system's default audio output, including other apps. External games may need restarting. WII-UU follows it when its own output is set to System default."));
            List<LinuxAudioOutput.Sink> sinks = LinuxAudioOutput.sinks();
            String current = LinuxAudioOutput.current();
            if (sinks.isEmpty()) r.add(new Info("No PulseAudio / PipeWire outputs found. Install pactl or check your audio service."));
            for (LinuxAudioOutput.Sink sink : sinks) {
                r.add(new Action(sink.label(), "Make this the system-wide default output.", () -> {
                    if (!LinuxAudioOutput.select(sink.id())) { say("Could not change system output"); return; }
                    MenuAudio.get().setOutput(config.get(AudioOutput.KEY, AudioOutput.DEFAULT));
                    say("System output: " + sink.label());
                    reload(false);
                }, () -> sink.id().equals(current) ? "Selected" : null, null));
            }
            r.add(new Action("Refresh devices", "Scan system audio outputs again.", () -> reload(false), null, null));
            return r;
        });
    }

    private List<Row> lookRows() {
        audioDevices = AudioOutput.devices();
        List<Row> r = new ArrayList<>();
        r.add(new Header("Look"));
        List<String> themeIds = new ArrayList<>(List.of("auto", "light", "dark"));
        List<String> themeNames = new ArrayList<>(List.of("Follow the system", "Light", "Dark"));
        for (Themes.Entry e : Themes.list(config)) {
            themeIds.add(e.id());
            themeNames.add(e.name() + (e.builtIn() ? "" : " (yours)"));
        }
        r.add(new Choice("Theme", "The menu's colours. Themes are text files you can write yourself (below).",
                () -> themeNames,
                () -> Math.max(0, themeIds.indexOf(config.get("ui.theme", "auto").trim().toLowerCase(Locale.ROOT))),
                i -> {
                    config.set("ui.theme", themeIds.get(i));
                    config.save();
                    view.setThemeMode(themeIds.get(i));
                }));
        r.add(new Action("Make your own theme", "Makes ~/.wiiuu/themes with a theme to start from and the theme language's "
                + "reference. Edit it with any text editor: WII-UU redraws as soon as you save.", () -> {
            try {
                Path dir = Themes.prepareFolder(config);
                openFolder(dir);
                reload(false);
            } catch (IOException e) {
                say("Could not make the themes folder: " + e.getMessage());
            }
        }, () -> Themes.folder(config).toString(), null));
        r.add(toggle("Start-up animation", "The console-style animation when WII-UU starts.", "ui.bootAnimation", true, null));
        List<Integer> idleMinutes = List.of(0, 1, 3, 5, 10);
        r.add(new Choice("Plays by itself when idle", "After this long without anyone using it, WII-UU plays Tetris and Pong "
                + "on the TV and talks about it on the GamePad. Any button takes over.",
                () -> idleMinutes.stream().map(m -> m == 0 ? "Never" : "After " + m + (m == 1 ? " minute" : " minutes")).toList(),
                () -> Math.max(0, idleMinutes.indexOf(config.getInt("ui.idleGames", 3))),
                i -> {
                    config.set("ui.idleGames", idleMinutes.get(i) == 3 ? null : Integer.toString(idleMinutes.get(i)));
                    config.save();
                }));
        r.add(toggle("Start in fullscreen", "From the next start (F11 switches now).", "ui.fullscreen", false, null));
        r.add(toggle("WII-UU helper", "The little WII-UU in the corner of the menu and of Settings (the setup guide always has it).",
                "ui.mascot", true, null));
        r.add(new Header("Sound"));
        r.add(new Link("Audio output device", "Choose where WII-UU plays sound. Menu sound switches immediately.",
                () -> AudioOutput.label(config.get(AudioOutput.KEY, AudioOutput.DEFAULT), audioDevices),
                this::audioOutputPage));
        r.add(toggle("Menu music", "Music in the menu; it fades out while a game runs.", "ui.music", true,
                () -> view.setMusicEnabled(config.getBool("ui.music", true))));
        List<MenuTracks.Track> tracks = new ArrayList<>(MenuTracks.all(musicFolder()));
        tracks.add(new MenuTracks.Track(ExtendedMix.ID, ExtendedMix.NAME));
        tracks.add(new MenuTracks.Track(MenuTracks.ALL, "All of them, taking turns"));
        r.add(new Choice("Menu music track", "Which music plays in the menu.",
                () -> tracks.stream().map(MenuTracks.Track::name).toList(),
                () -> {
                    String id = config.get("ui.musicTrack", MenuTracks.DEFAULT).trim();
                    for (int i = 0; i < tracks.size(); i++) if (tracks.get(i).id().equals(id)) return i;
                    return 0;
                },
                i -> {
                    String id = tracks.get(i).id();
                    config.set("ui.musicTrack", id.equals(MenuTracks.DEFAULT) ? null : id);
                    config.save();
                    view.setMusicEnabled(config.getBool("ui.music", true));
                }));
        r.add(new Action("Add your own music", "Opens the music folder: put WAV or AIFF files there (MP3 isn't supported). "
                + "They show up in the list above.", () -> {
            try {
                Files.createDirectories(musicFolder());
                openFolder(musicFolder());
            } catch (IOException e) {
                say("Could not make " + musicFolder());
            }
        }, () -> musicFolder().toString(), null));
        r.add(toggle("Menu sounds", "The clicks and chimes when you move around.", "ui.sounds", true,
                () -> view.setSoundsEnabled(config.getBool("ui.sounds", true))));
        r.add(new Toggle("Music visualizer", "Colours behind the menu that move with the music (V: full screen).",
                () -> config.getBool("ui.visualizer", true), on -> {
            config.set("ui.visualizer", on ? null : "false");
            config.save();
            view.setMusicEnabled(config.getBool("ui.music", true));
        }));
        return r;
    }

    private List<Row> gameRows() {
        List<Row> r = new ArrayList<>();
        r.add(new Text("Games folder", "Each console's games go in a folder of its own in here (nes, snes, n64, ...).",
                () -> config.romBase().toString(), v -> {
            config.set("roms.base", v.isBlank() ? null : v.trim());
            config.save();
        }, false, ""));
        r.add(new Link("Choose the games folder", "Pick the folder in a file browser.", null,
                () -> browser("Games folder", config.romBase(), true, p -> {
                    config.set("roms.base", p.toString());
                    config.save();
                })));
        r.add(new Header("Covers"));
        r.add(new Action("Find covers online", "Box art for the games that have none (from libretro's thumbnails, or "
                + "ScreenScraper when set up below). It never replaces a cover you have.", () -> {
            if (sv.scraper().running()) {
                say("Already looking");
                return;
            }
            sv.findCovers().run();
            say("Looking for covers... (WII-UU says when it's done)");
        }, () -> sv.scraper().running() ? "looking..." : null, null));
        r.add(new Toggle("Find covers by itself", "After finding new games, and in its idle time (it decorates the menu).",
                sv.scraper()::automatic, on -> {
            config.set("scraper.auto", on ? null : "false");
            config.save();
        }));
        r.add(new Link("ScreenScraper account", "ScreenScraper.fr knows games by their files (and has more pictures). "
                + "It needs a developer account for apps.", () -> config.get("scraper.ss.devid", "").isBlank() ? "not set" : "set",
                this::screenScraperPage));
        r.add(new Header("RetroAchievements"));
        r.add(new Link("RetroAchievements account", "Achievements in RetroArch mode, and your progress on your games' tiles.",
                () -> sv.achievements().configured() ? config.get("ra.user", "") : "not set", this::achievementsPage));
        r.add(new Link("Achievements viewer", "Browse your played games and individual achievements.",
                null, this::achievementViewerPage));
        if (sv.achievements().configured()) {
            r.add(toggle("Show progress on games", "How many of a game's achievements you have, on its tile.", "ra.enabled", true, null));
        }
        r.add(new Header("Consoles"));
        r.add(new Link("Consoles and emulators", "Which consoles show, where their games are, and the program that plays them.",
                () -> Systems.ALL.size() + " consoles", this::systemsPage));
        r.add(new Header("Playing"));
        r.add(toggle("Recomp mode", "Choose a compatible native port or your normal emulator when launching supported ROMs. Native ports and their default mods are installed automatically.", "recomp.enabled", true, null));
        r.add(toggle("RetroArch mode", "Runs every console that has a RetroArch core in RetroArch.", "retroarch.enabled", false, null));
        String choccyWhy = wiiuu.core.Choccy.unavailable();
        r.add(new Toggle("Play with Choccy Milk", choccyWhy != null ? choccyWhy
                : "WII-UU plays the games itself, in its own window, with libretro cores it downloads (no RetroArch needed). "
                + (wiiuu.core.Choccy.java() == null ? "The first game gets it its own Java (about 50 MB). " : "")
                + "Cores that need OpenGL still use RetroArch if it's there.", () -> wiiuu.core.Launcher.choccyOn(config), on -> {
            config.set("choccy.enabled", Boolean.toString(on));
            config.save();
        }));
        r.add(new Action("Choccy Milk cores", "Choose the core for each console, see installed cores, or download/reinstall one. Changes apply to the next game.",
                () -> wiiuu.engine.CoreManagerPanel.open(view, config, view::gameRunning), null, null));
        r.add(new Link("Bluetooth games & multiplayer", "Send and receive games or play compatible cores with a paired device.", null, this::bluetoothPage));
        r.add(new Link("DS online (WFC)", "Online settings shared with standalone Choccy Milk; uses the melonDS DS core.", null, this::dsOnlinePage));
        r.add(new Link("Choccy Milk picture", "Upscaling (also rounded xBR and a CRT TV look), blending frames and "
                + "widescreen, per console.", null, this::choccyPicturePage));
        r.add(new Link("Share the work", "Let a faster linked WII-UU run the game while this one shows it: each computer's "
                + "efficiency score per console, 1 to 10.", () -> config.getBool("choccy.split", false) ? "on" : "off", this::splitPage));
        List<String> n64Ids = List.of("auto", "opengl", "software");
        r.add(new Choice("N64 renderer", "In RetroArch mode. Software needs no OpenGL (slower); Automatic switches to it "
                + "by itself if the N64 core can't get OpenGL on this computer.",
                () -> List.of(config.getBool("retroarch.n64.glFailed", false) ? "Automatic (software: OpenGL failed here)"
                        : "Automatic (OpenGL)", "OpenGL (GLideN64)", "Software (Angrylion)"),
                () -> Math.max(0, n64Ids.indexOf(config.get("retroarch.n64.renderer", "auto"))), i -> {
            config.set("retroarch.n64.renderer", i == 0 ? null : n64Ids.get(i));
            if (i == 1) config.set("retroarch.n64.glFailed", null);     // trying OpenGL again: forget that it failed
            config.save();
        }));
        List<String> cpuIds = List.of("auto", "dynarec", "interpreter");
        r.add(new Choice("N64 processor", "In RetroArch mode and Choccy Milk. The recompiler is fast; the interpreter is "
                + "several times slower but works where the recompiler crashes (a Raspberry Pi 5 with its default kernel: "
                + "kernel=kernel8.img in config.txt fixes that). Automatic switches by itself.",
                () -> List.of(config.getBool("retroarch.n64.dynarecFailed", false) || config.getBool("choccy.n64.dynarecFailed", false)
                        ? "Automatic (interpreter: the recompiler crashed here)" : "Automatic (recompiler)",
                        "Recompiler (fast)", "Interpreter (safe)"),
                () -> Math.max(0, cpuIds.indexOf(config.get("retroarch.n64.cpu", "auto"))), i -> {
            config.set("retroarch.n64.cpu", i == 0 ? null : cpuIds.get(i));
            if (i == 1) {                                   // trying the recompiler again: forget that it crashed
                config.set("retroarch.n64.dynarecFailed", null);
                config.set("choccy.n64.dynarecFailed", null);
            }
            config.save();
        }));
        r.add(toggle("Split DS screens in Choccy Milk", "Upper screen in WII-UU; select Show touch screen on the GamePad for the lower screen. No virtual display needed.",
                "choccy.splitScreens", true, null));
        r.add(new Toggle("Split DS / 3DS screens", "In RetroArch mode: the top screen on the TV, the touch screen on the phone.",
                () -> config.getBool("screen.split", true), on -> {
            config.set("screen.split", on ? null : "false");
            config.save();
        }));
        r.add(toggle("Hide consoles without games", "Only consoles you have games for show on the home screen.", "ui.hideEmpty", false, null));
        r.add(toggle("Minimize the menu while a game runs", "So the emulator's window is in front.", "ui.minimizeOnLaunch", true, null));
        return r;
    }

    private Page systemsPage() {
        return new Page("Consoles and emulators", () -> {
            List<Row> r = new ArrayList<>();
            for (GameSystem s : Systems.ALL) {
                r.add(new Link(s.name(), s.maker() + ", " + s.year() + ". Played with " + s.emulator() + ".",
                        () -> config.hidden(s) ? "hidden" : s.emulator(), () -> systemPage(s)));
            }
            return r;
        });
    }

    private Page systemPage(GameSystem s) {
        return new Page(s.name(), () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Toggle("Show on the home screen", null, () -> !config.hidden(s), on -> {
                config.set("system." + s.id() + ".hidden", on ? null : "true");
                config.save();
            }));
            r.add(new Text("Command", "How the game starts: {rom} is the game's file, {dir} its folder, {name} its title. "
                    + "Put paths with spaces in quotes. macOS apps: open -W -a AppName --args {rom}",
                    () -> config.command(s), v -> setCommand(s, v), false, s.defaultCommand()));
            r.add(new Link("Choose the emulator program", "Pick the program in a file browser; the command keeps its options.", null,
                    () -> browser("Emulator for " + s.shortName(), Paths.get(System.getProperty("user.home")), false,
                            p -> setCommand(s, replaceProgram(config.command(s), p.toFile())))));
            r.add(new Action("Reset the command", "Back to " + s.defaultCommand(), () -> setCommand(s, s.defaultCommand()), null, null));
            r.add(new Text("Games folder", "Where this console's games are.", () -> config.romDir(s).toString(), v -> {
                String def = config.romBase().resolve(s.id()).toString();
                config.set("system." + s.id() + ".romdir", v.isBlank() || v.trim().equals(def) ? null : v.trim());
                config.save();
            }, false, ""));
            r.add(new Link("Choose its games folder", null, null, () -> browser(s.shortName() + " games", config.romDir(s), true, p -> {
                String def = config.romBase().resolve(s.id()).toString();
                config.set("system." + s.id() + ".romdir", p.toString().equals(def) ? null : p.toString());
                config.save();
            })));
            r.add(new Action("Open its games folder", "In the computer's file manager, to copy games in.", () -> {
                try {
                    Files.createDirectories(config.romDir(s));
                    openFolder(config.romDir(s));
                } catch (IOException e) {
                    say("Could not make " + config.romDir(s));
                }
            }, null, null));
            return r;
        });
    }

    /** The consoles Choccy Milk plays, each with its upscaling and widescreen. */
    private static final List<String> CHOCCY_CONSOLES = List.of("nes", "snes", "gb", "gba", "n64", "nds", "sms", "genesis", "ps1", "saturn");

    // ---- sharing the work (SplitPlay) ----

    private volatile String splitConsole = "n64";
    private volatile List<wiiuu.net.SplitPlay.Rating> splitScores;
    private volatile boolean splitMeasuring;

    private wiiuu.net.SplitPlay split() {
        wiiuu.net.GamepadServer g = sv.gamepad().get();
        return g == null ? null : g.split();
    }

    /** Works the scores out in the background (it asks the other computers and measures the network), then shows them. */
    private void measureSplit(boolean again) {
        wiiuu.net.SplitPlay sp = split();
        if (sp == null || splitMeasuring) return;
        splitMeasuring = true;
        String console = splitConsole;
        Thread t = new Thread(() -> {
            try {
                if (again) {
                    wiiuu.net.SplitPlay.measureAgain(config);
                    sp.forget();
                }
                List<wiiuu.net.SplitPlay.Rating> got = sp.all(console);
                if (console.equals(splitConsole)) splitScores = got;
            } finally {
                splitMeasuring = false;
                javax.swing.SwingUtilities.invokeLater(() -> reload(false));
            }
        }, "split-scores");
        t.setDaemon(true);
        t.start();
    }

    private Page splitPage() {
        splitScores = null;
        measureSplit(false);
        return new Page("Share the work", () -> {
            List<Row> r = new ArrayList<>();
            wiiuu.net.SplitPlay sp = split();
            r.add(new Info("A console can't be emulated by two computers at once (every frame needs the one before it, far "
                    + "faster than a network answers), so the work is split where it can be: the strongest linked WII-UU runs "
                    + "the game, this one shows it (with its own upscaling), plays the sound and reads the controllers. The "
                    + "game is copied there if it's missing, and its saves come back here after."));
            if (sp == null) {
                r.add(new Info("Needs the GamePad server (and linked WII-UUs: Settings > Other WII-UUs)."));
                return r;
            }
            r.add(new Toggle("Play on the best computer", "When a linked WII-UU scores at least 2 points better than this one "
                    + "(and 6 or more), Choccy Milk games start there. If that fails, they play here.",
                    () -> config.getBool("choccy.split", false), on -> {
                config.set("choccy.split", Boolean.toString(on));
                config.save();
            }));
            List<String> names = new ArrayList<>();
            for (String id : CHOCCY_CONSOLES) names.add(Systems.byId(id).map(GameSystem::name).orElse(id));
            r.add(new Choice("Console", "The scores are per console: an N64 needs far more than a NES.", () -> names,
                    () -> Math.max(0, CHOCCY_CONSOLES.indexOf(splitConsole)), i -> {
                splitConsole = CHOCCY_CONSOLES.get(i);
                splitScores = null;
                measureSplit(false);
            }));
            String last = config.get("choccy.split.last", "");
            if (!last.isEmpty()) r.add(new Info("Last game: " + last + "."));
            r.add(new Header("Efficiency score (1: horrible, 10: it would run GTA 6)"));
            List<wiiuu.net.SplitPlay.Rating> scores = splitScores;
            if (scores == null) {
                r.add(new Info(splitMeasuring ? "Measuring\u2026 (asking the linked WII-UUs, testing the network)" : "No scores yet."));
            } else {
                for (wiiuu.net.SplitPlay.Rating x : scores) {
                    r.add(new Action(x.name(), x.details(), () -> say(x.name() + ": " + x.label() + " \u00B7 " + x.details()),
                            x::label, null));
                }
                if (scores.size() == 1) r.add(new Info("No linked WII-UU online: link one in Settings > Other WII-UUs."));
            }
            r.add(new Action("Measure again", "Runs the processor test again (about a second) and asks the others anew.",
                    () -> {
                        splitScores = null;
                        measureSplit(true);
                        say("Measuring\u2026");
                    }, null, null));
            r.add(new Info("The score: how fast the computer runs that console (a processor test at first, then the real "
                    + "speed of games played there), and for another computer the ping (input lag) and whether the network has "
                    + "room for the picture. Wired networks score better than Wi-Fi."));
            return r;
        });
    }

    private volatile String bluetoothStatus = "";
    private volatile boolean bluetoothBusy;

    private Page bluetoothPage() {
        return new Page("Bluetooth games & multiplayer", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info(wiiuu.core.BluetoothLink.availability()));
            r.add(new Info("Either end can be WII-UU or Choccy Milk. Same-app and mixed-app connections use the same protocol."));
            if (!wiiuu.core.BluetoothLink.supported()) return r;
            r.add(new Text("Paired device MAC", "Enter the other device's Bluetooth address, not its Wi-Fi MAC.",
                    () -> wiiuu.core.BluetoothLink.peer(config), value -> {
                        String peer = value.trim();
                        if (!peer.isBlank() && !wiiuu.core.BluetoothLink.validAddress(peer)) {
                            say("Use a Bluetooth MAC such as AA:BB:CC:DD:EE:FF"); return;
                        }
                        config.set("choccy.bluetooth.peer", peer); config.save();
                    }, false, "not set"));
            r.add(new Header("Game transfer"));
            r.add(new Info("Start Receive on the other device first. Only selected single-file games are sent; existing files are never replaced."));
            r.add(new Link("Send game", "Select the console and game file.", null, this::bluetoothSendPage));
            r.add(new Action("Receive game", "Wait for the paired device to send a game.", () -> bluetoothTransfer(null, null),
                    () -> bluetoothStatus, null));
            r.add(new Header("Local multiplayer (experimental)"));
            List<String> roles = List.of("off", "host", "join");
            r.add(new Choice("Bluetooth role", "Choose Host on one device and Join on the other, then launch compatible games.", 
                    () -> List.of("Off", "Host", "Join"), () -> Math.max(0, roles.indexOf(wiiuu.core.BluetoothLink.role(config))), i -> {
                        if (view.gameRunning()) { say("Close the game before changing multiplayer"); return; }
                        config.set("choccy.bluetooth.ds", roles.get(i)); config.save();
                    }));
            r.add(toggle("Try other multiplayer cores", "Off uses melonDS DS only. On also tries any selected Choccy Milk core exposing libretro netpacket multiplayer; unsupported cores report an error.",
                    "choccy.bluetooth.allCores", false, null));
            r.add(new Info("Launch the host first. Both devices need matching core protocols. DS uses melonDS DS. Other cores must implement libretro netpacket; ordinary rollback netplay cores are not supported. Use the game's local multiplayer menu."));
            return r;
        });
    }

    private Page bluetoothSendPage() {
        return new Page("Send game by Bluetooth", () -> {
            List<Row> r = new ArrayList<>();
            for (GameSystem system : Systems.ALL) {
                if (system.extensions().isEmpty()) continue;
                r.add(new Link(system.name(), "Select a self-contained game file.", null,
                        () -> browser("Choose game to send", config.romDir(system), false,
                                path -> bluetoothTransfer(system, path))));
            }
            return r;
        });
    }

    private void bluetoothTransfer(GameSystem system, Path path) {
        if (bluetoothBusy || view.gameRunning()) { say("Finish the current game or Bluetooth transfer first."); return; }
        String peer = wiiuu.core.BluetoothLink.peer(config);
        if (!wiiuu.core.BluetoothLink.validAddress(peer)) { say("Set the paired Bluetooth device address first."); return; }
        if (path != null && !wiiuu.core.BluetoothGames.transferable(system, path.getFileName().toString())) {
            say("Choose a supported single-file game."); return;
        }
        bluetoothBusy = true;
        bluetoothStatus = path == null ? "Waiting for sender..." : "Connecting to receiver...";
        touch();
        Thread worker = new Thread(() -> {
            try {
                java.util.function.LongConsumer progress = n -> {
                    bluetoothStatus = (n / 1048576) + " MiB transferred";
                    SwingUtilities.invokeLater(this::touch);
                };
                if (path == null) {
                    Path received = wiiuu.core.BluetoothGames.receive(config, peer, progress);
                    bluetoothStatus = "Received " + received.getFileName();
                } else {
                    wiiuu.core.BluetoothGames.send(peer, system, path, progress);
                    bluetoothStatus = "Sent " + path.getFileName();
                }
            } catch (IOException e) { bluetoothStatus = "Bluetooth: " + e.getMessage(); }
            finally {
                bluetoothBusy = false;
                SwingUtilities.invokeLater(() -> { say(bluetoothStatus); touch(); });
            }
        }, "bluetooth-game-transfer");
        worker.setDaemon(true); worker.start();
    }

    private Page dsOnlinePage() {
        return new Page("DS online (WFC)", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("For Choccy Milk games in WII-UU: enable Play with Choccy Milk under Games. Shared with the standalone app; restart the game after changes."));
            r.add(toggle("Enable DS online", "Uses melonDS DS indirect networking and WFC replacement services. The required core is downloaded when available.", "choccy.nds.online", false, null));
            r.add(new Text("WFC DNS override", "IPv4 address from your replacement service. Blank uses the core's default service.",
                    () -> wiiuu.core.DsOnline.dns(config), value -> {
                        String dns = value.trim();
                        if (!wiiuu.core.DsOnline.validDns(dns)) { say("Enter an IPv4 DNS address, or leave it blank"); return; }
                        config.set("choccy.nds.dns", dns); config.save();
                    }, false, "core default"));
            r.add(new Text("DS profile name", "1–10 letters, digits, _ or -. Keep stable for existing online profiles.",
                    () -> wiiuu.core.DsOnline.username(config), value -> {
                        String name = value.trim();
                        if (!wiiuu.core.DsOnline.validName(name)) { say("Use 1–10 letters, digits, _ or -"); return; }
                        config.set("choccy.nds.username", name); config.save();
                    }, false, "profile name"));
            r.add(toggle("Derive MAC from profile", "Off preserves existing firmware/MAC. Changing MAC/profile may affect online identities and Pokémon save access.", "choccy.nds.online.uniqueMac", false, null));
            r.add(new Info("In the game's WFC setup connect to melonAP, then use its online or friend-code menu. Game support and SSL patches depend on the service."));
            r.add(new Info("WFC online play is separate from DS local wireless / Download Play and rollback netplay. The GamePad relay does not relay DS network packets."));
            return r;
        });
    }

    private Page choccyPicturePage() {
        return new Page("Choccy Milk picture", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("How Choccy Milk draws each console's games. Upscaling: pixel art 2x / 3x rounds off the stair steps of "
                    + "2D graphics and stays crisp; Rounded (xBR) follows edges at any angle; CRT TV looks like an old TV; Smooth softens; Internal resolution (PlayStation) has the emulator draw its 3D "
                    + "at a higher resolution itself. Widescreen shows more of the game where the emulator can (N64 on Windows/Linux, PlayStation 3D "
                    + "games, Mega Drive) and stretches the picture elsewhere. From the next game."));
            for (String id : CHOCCY_CONSOLES) {
                GameSystem sys = Systems.ALL.stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
                if (sys == null) continue;
                r.add(new Link(sys.name(), null, () -> wiiuu.core.ChoccyPicture.describe(config, id), () -> choccyConsolePage(sys)));
            }
            return r;
        });
    }

    private Page choccyConsolePage(GameSystem sys) {
        String id = sys.id();
        return new Page(sys.name(), () -> {
            List<Row> r = new ArrayList<>();
            List<String[]> ups = wiiuu.core.ChoccyPicture.upscalers(id);
            List<String> names = new ArrayList<>();
            for (String[] u : ups) names.add(u[1]);
            String hdHelp = id.equals("ps1") ? " Internal resolution: Beetle PSX draws the 3D at 2x / 4x (downloaded once; 4x needs a "
                    + "fast computer, too much for a Raspberry Pi)."
                    : wiiuu.core.ChoccyPicture.n64OpenGlAvailable(id)
                    ? " N64 HD uses Mupen64Plus-Next and OpenGL 3.3." : "";
            r.add(new Choice("Upscaling", "Pixel art: crisp. Rounded (xBR): round curves, 4x wants a fast computer. CRT TV: "
                    + "scanlines. All done by the computer showing the game." + hdHelp,
                    () -> names, () -> {
                        String u = wiiuu.core.ChoccyPicture.upscale(config, id);
                        for (int i = 0; i < ups.size(); i++) if (ups.get(i)[0].equals(u)) return i;
                        return 0;
                    }, i -> {
                config.set("choccy." + id + ".upscale", i == 0 ? null : ups.get(i)[0]);
                config.save();
            }));
            String wideHelp = switch (id) {
                case "n64" -> wiiuu.core.ChoccyPicture.n64OpenGlAvailable(id)
                        ? "GLideN64 draws a wider 3D view. Some scenes can show edge artifacts. Requires OpenGL 3.3."
                        : "Stretches the display to 16:9.";
                case "ps1" -> "3D games show more to the sides (SwanStation's or Beetle PSX's widescreen hack). 2D parts and "
                        + "pre-drawn backgrounds can look stretched or cut off.";
                case "genesis" -> "Genesis Plus GX Wide draws more of the level to the sides (downloaded once). Some games show "
                        + "glitches at the edges.";
                default -> "Stretched to 16:9: right for games with a widescreen mode of their own (some N64 ones), wide "
                        + "everywhere else.";
            };
            r.add(new Toggle("Blend frames", "Each frame half and half with the one before: games that flicker sprites "
                    + "on and off for see-through effects or to show more of them (common on the NES, Game Boy and Game Boy "
                    + "Advance) look as on the TVs and screens of the time. Fast motion gets a slight trail.",
                    () -> wiiuu.core.ChoccyPicture.blend(config, id), on -> {
                config.set("choccy." + id + ".blend", on ? "true" : null);
                config.save();
            }));
            r.add(new Toggle("Widescreen", wideHelp, () -> wiiuu.core.ChoccyPicture.widescreen(config, id), on -> {
                config.set("choccy." + id + ".widescreen", on ? "true" : null);
                config.save();
            }));
            return r;
        });
    }

    private static final int ACHIEVEMENT_PAGE_SIZE = 50;

    /** A page-owned async load; no network on the UI thread and no results leaked between pages. */
    private <T> Page asyncAchievementPage(String title, wiiuu.core.Achievements.Viewer viewer,
                                          java.util.concurrent.Callable<T> load,
                                          java.util.function.Function<T, List<Row>> render) {
        final class State {
            T data;
            boolean loading, attempted, failed;
            Page target;

            void fetch() {
                if (loading) return;
                attempted = true;
                loading = true;
                failed = false;
                data = null;
                Thread worker = new Thread(() -> {
                    T loaded = null;
                    boolean error = false;
                    try {
                        loaded = load.call();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        error = true;
                    } catch (Exception e) {
                        error = true;
                    }
                    final T result = loaded;
                    final boolean failure = error;
                    SwingUtilities.invokeLater(() -> {
                        data = result;
                        failed = failure;
                        loading = false;
                        if (page == target) {
                            reload(true);
                            touch();
                        }
                    });
                }, "achievement-viewer");
                worker.setDaemon(true);
                worker.start();
            }

            List<Row> rows() {
                List<Row> r = new ArrayList<>();
                if (!viewer.current()) {
                    r.add(new Info("The account changed. Reopen the viewer to see the current account."));
                    return r;
                }
                if (!viewer.configured()) {
                    r.add(new Info("Set your RetroAchievements username and Web API key first."));
                    r.add(new Link("RetroAchievements account", "Configure your own account.", null,
                            SettingsScreen.this::achievementsPage));
                    return r;
                }
                if (!attempted) fetch();
                if (loading) {
                    r.add(new Info("Loading achievements..."));
                } else {
                    r.add(new Action(failed ? "Retry" : "Refresh", "Fetch the latest progress.", () -> {
                        fetch();
                        reload(true);
                        touch();
                    }, null, null));
                    if (failed) r.add(new Info("Couldn't load achievements. Check your connection and API key, then retry."));
                    else if (attempted) r.addAll(render.apply(data));
                }
                return r;
            }
        }
        State state = new State();
        state.target = new Page(title, state::rows);
        return state.target;
    }

    private Page achievementViewerPage() {
        return achievementGamesPage(sv.achievements().viewer(), 0);
    }

    private Page achievementGamesPage(wiiuu.core.Achievements.Viewer viewer, int offset) {
        return asyncAchievementPage("Achievements viewer", viewer,
                () -> viewer.games(offset, ACHIEVEMENT_PAGE_SIZE), result -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("RetroAchievements: " + viewer.username() + " · " + result.total() + " played games"));
            if (result.games().isEmpty()) r.add(new Info("No game progress on this page."));
            if (offset > 0) r.add(new Action("Previous page", "Go to the previous games.", () -> {
                page = achievementGamesPage(viewer, Math.max(0, offset - ACHIEVEMENT_PAGE_SIZE));
                reload(true);
            }, null, null));
            for (var game : result.games()) {
                r.add(new Link(game.title(), game.console() + " · " + game.hardcore() + " hardcore",
                        () -> game.earned() + "/" + game.total(),
                        () -> achievementDetailsPage(viewer, game)));
            }
            if (offset + ACHIEVEMENT_PAGE_SIZE < result.total())
                r.add(new Action("Next page", "Browse more played games.", () -> {
                    page = achievementGamesPage(viewer, offset + ACHIEVEMENT_PAGE_SIZE);
                    reload(true);
                }, null, null));
            return r;
        });
    }

    private Page localGameAchievementsPage(wiiuu.core.Game game) {
        var viewer = sv.achievements().viewer();
        return asyncAchievementPage(game.name(), viewer, () -> viewer.details(game), achievements -> {
            if (achievements == null) return List.of(new Info("No RetroAchievements game found for this ROM."));
            return achievementDetailRows(game.system().name(), achievements);
        });
    }

    private Page achievementDetailsPage(wiiuu.core.Achievements.Viewer viewer,
                                        wiiuu.core.Achievements.PlayedGame game) {
        return asyncAchievementPage(game.title(), viewer, () -> viewer.details(game.id()),
                achievements -> achievementDetailRows(game.console(), achievements));
    }

    private List<Row> achievementDetailRows(String console, List<wiiuu.core.Achievements.AchievementDetail> achievements) {
            List<Row> r = new ArrayList<>();
            r.add(new Info(console + " · " + achievements.stream()
                    .filter(a -> !a.state().equals("Locked")).count() + "/" + achievements.size() + " unlocked"));
            if (achievements.isEmpty()) r.add(new Info("This game has no achievements."));
            for (var a : achievements) {
                r.add(new Link(a.title(), a.description(), () -> a.state() + " · " + a.points() + " pts",
                        () -> new Page(a.title(), () -> List.of(
                                new Info(a.description()),
                                new Info(a.state() + " · " + a.points() + " points"),
                                new Info(a.earned().isBlank() ? "Not unlocked in softcore" : "Unlocked: " + a.earned()),
                                new Info(a.hardcore().isBlank() ? "Not unlocked in hardcore" : "Hardcore: " + a.hardcore())))));
            }
            return r;
    }

    private String raCheck = "";

    private Page achievementsPage() {
        return new Page("RetroAchievements account", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("Make an account on retroachievements.org, then find your Web API key there under Settings > Keys. "
                    + "WII-UU uses it to show your progress. To unlock achievements, Choccy Milk and RetroArch sign in with your password."));
            r.add(phoneAction("ra"));
            r.add(text("User name", "ra.user", false, "not set"));
            r.add(text("Web API key", "ra.apikey", true, "not set"));
            r.add(text("Password (for unlocking)", "ra.password", true, "not set"));
            r.add(new Action("Check", "Signs in to see that the user name and key work.", () -> {
                raCheck = "checking...";
                Thread t = new Thread(() -> {
                    raCheck = sv.achievements().check();
                    say(raCheck);
                    touch();
                }, "achievements-check");
                t.setDaemon(true);
                t.start();
            }, () -> raCheck.isEmpty() ? null : raCheck, null));
            r.add(new Header("In Choccy Milk"));
            r.add(toggle("Achievements in Choccy Milk", "Choccy Milk unlocks achievements while you play (softcore). "
                    + "NES, SNES, Game Boy (Color / Advance), N64, DS, Master System and Mega Drive games.", "ra.choccy", true, null));
            r.add(new Action("Sign in for Choccy Milk", "Gets a sign-in token with your password (Choccy Milk keeps only the token).", () -> {
                choccyCheck = "signing in...";
                Thread t = new Thread(() -> {
                    wiiuu.core.RaConnect ra = sv.ra().get();
                    if (ra == null) {
                        choccyCheck = "not available";
                    } else {
                        ra.logout();
                        String why = ra.ensureSignedIn();
                        choccyCheck = why == null ? "signed in as " + ra.user() : why;
                    }
                    say(choccyCheck);
                    touch();
                }, "ra-signin");
                t.setDaemon(true);
                t.start();
            }, () -> {
                if (!choccyCheck.isEmpty()) return choccyCheck;
                wiiuu.core.RaConnect ra = sv.ra().get();
                return ra != null && ra.signedIn() ? "signed in as " + ra.user() : null;
            }, null));
            r.add(new Header("In RetroArch mode"));
            r.add(toggle("Achievements in RetroArch", "RetroArch signs in as you and unlocks achievements while you play.",
                    "ra.retroarch", true, null));
            r.add(toggle("Hardcore mode", "No save states, rewind or slow motion; achievements count double.", "ra.hardcore", false, null));
            r.add(new Info("Other emulators (Dolphin, DuckStation, PCSX2, PPSSPP...) have their own RetroAchievements sign-in "
                    + "in their settings."));
            return r;
        });
    }

    private volatile String choccyCheck = "";

    /** "Enter on your phone": the phones show the fields, with a real keyboard. Again: stop asking. */
    private Action phoneAction(String id) {
        return new Action("Enter on your phone", "Every connected phone shows these fields; type them there.", () -> {
            if (sv.phoneAsked().getAsBoolean()) {
                sv.askPhone().accept(null);
                say("Stopped asking the phones");
                return;
            }
            if (!sv.phonesConnected().getAsBoolean()) {
                say("Connect a phone first (Settings > GamePad & players, or + in the menu)");
                return;
            }
            sv.askPhone().accept(id);
            say("Look at your phone");
            mascot.say("Your phone has a real keyboard. Much better.");
        }, () -> sv.phoneAsked().getAsBoolean() ? "waiting for your phone... (A: stop)" : null, null);
    }

    private Page screenScraperPage() {
        return new Page("ScreenScraper account", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("ScreenScraper.fr only answers apps with a developer account (ask for one on screenscraper.fr, "
                    + "forum: \"Demande d'identifiants API\"). Your own user account on top gives you more requests a day. "
                    + "Without these, WII-UU uses libretro's thumbnails, which need no account."));
            r.add(phoneAction("ss"));
            r.add(text("Developer id", "scraper.ss.devid", false, "not set"));
            r.add(text("Developer password", "scraper.ss.devpassword", true, "not set"));
            r.add(text("Your user name", "scraper.ss.user", false, "optional"));
            r.add(text("Your password", "scraper.ss.password", true, "optional"));
            return r;
        });
    }

    private Text text(String label, String key, boolean secret, String empty) {
        return new Text(label, null, () -> config.get(key, ""), v -> {
            config.set(key, v.isBlank() ? null : v.trim());
            config.save();
        }, secret, empty);
    }

    private void setCommand(GameSystem s, String v) {
        String cmd = v == null ? "" : v.trim();
        config.set("system." + s.id() + ".command", cmd.isEmpty() || cmd.equals(s.defaultCommand()) ? null : cmd);
        config.save();
    }

    private List<Row> padRows() {
        List<Row> r = new ArrayList<>();
        r.add(new Header("Controller layouts"));
        r.add(new Action("Edit GamePad layouts", "Drag and resize controls on a canvas. Saved layouts are available on paired GamePads.",
                view::openGamepadLayoutEditor, null, null));
        r.add(new Header("Phones"));
        r.add(toggle("Phone GamePad server", "Phones become GamePads by opening WII-UU's page. From the next start.",
                "server.enabled", true, null));
        r.add(toggle("Pairing code", "Phones type the code from the TV before they can play.", "server.requireCode", true, null));
        r.add(new Text("Fixed pairing code", "Keeps the same code; phones stay paired. Change it to unpair them all.",
                () -> config.get("server.code", ""), v -> {
            config.set("server.code", v.isBlank() ? null : v.trim());
            config.save();
        }, false, "a new one each start"));
        r.add(new NumberRow("Server port", "The port of the GamePad page. From the next start.", 1024, 65535,
                config::port, v -> {
            config.set("server.port", Integer.toString(v));
            config.save();
        }));
        r.add(new Header("Restricted Wi-Fi relay"));
        r.add(new Action("Start internet relay", "For Wi-Fi that isolates devices. Routes GamePad controls and screen over Cloudflare. Requires internet; adds latency. Share the relay QR only with players.", () -> {
            var g = sv.gamepad().get();
            if (g == null) { say("Turn on the GamePad server and restart WII-UU first"); return; }
            g.startRelay();
            say("Starting relay. Open the pairing QR (+) once it is ready.");
        }, () -> { var g = sv.gamepad().get(); return g == null ? "GamePad server is off" : g.relayStatus(); }, null));
        r.add(new Action("Show relay pairing QR", "Shows the temporary internet link once the relay is ready.", () -> {
            var g = sv.gamepad().get();
            if (g == null || g.relayPairingUrl() == null) { say(g == null ? "GamePad server is off" : g.relayStatus()); return; }
            view.setRelay(g.relayPairingUrl(), g.relayActive());
            close(); view.showPadOverlay();
        }, null, null));
        r.add(new Action("Stop internet relay", "Closes the public link. Local GamePads continue to work.", () -> {
            var g = sv.gamepad().get(); if (g != null) g.stopRelay();
            view.setRelay(null, false); say("Relay stopped. The pairing QR uses local Wi-Fi again.");
        }, null, null));
        r.add(new Link("Player order", "Which phone or controller is player 1, 2, 3... Games read player 1's controller first.",
                () -> {
                    wiiuu.net.GamepadServer g = sv.gamepad().get();
                    List<wiiuu.net.GamepadServer.Pad> all = g == null ? List.of() : g.pads();
                    long pads = all.stream().filter(wiiuu.net.GamepadServer.Pad::controller).count(), phones = all.size() - pads;
                    String s = phones == 1 ? "1 phone" : phones + " phones";
                    return pads == 0 ? s : s + ", " + (pads == 1 ? "1 controller" : pads + " controllers");
                }, this::playerOrderPage));
        r.add(toggle("Controllers are players", "Controllers plugged into the PC play like phones: each one gets a player number "
                + "here and works in every emulator, nothing to set up (Linux; on a Mac in the menu and Choccy Milk, other "
                + "emulators read them themselves). Off: emulators read them themselves. "
                + "From the next start.", "input.controllersAsPlayers", true, null));
        r.add(new Link("Controller buttons", "Remap a controller plugged in here, button for button.", () -> {
                    wiiuu.net.GamepadServer g = sv.gamepad().get();
                    int n = g == null ? 0 : g.localControllers().size();
                    return n == 0 ? "none plugged in" : n == 1 ? "1 controller" : n + " controllers";
                }, this::controllersPage));
        r.add(new Link("Other WII-UUs", "Another WII-UU on this network: send it the controllers plugged in here, and keep "
                + "your saves the same on both.", () -> {
                    wiiuu.net.GamepadServer g = sv.gamepad().get();
                    wiiuu.net.Peers pr = g == null ? null : g.peers();
                    if (pr == null) return "off";
                    int n = pr.links().size();
                    return n == 0 ? (pr.nearby().isEmpty() ? "none linked" : pr.nearby().size() + " nearby") : n + " linked";
                }, this::peersPage));
        r.add(toggle("Phones choose their player", "A player menu on the phone (tap P1 at its top). Off: player numbers are only "
                + "changed here on the TV.", "pads.choosePlayer", true, null));
        r.add(new Toggle("8-player mode", "Up to 8 phones at once instead of 4. From the next start.",
                () -> config.getInt("server.maxPlayers", 4) > 4, on -> {
            config.set("server.maxPlayers", on ? "8" : null);
            config.save();
        }));
        r.add(new Toggle("Buzz! mode", "Phones become Buzz! buzzers in PS2 Buzz! games.",
                () -> config.getBool("buzz.enabled", true), on -> {
            config.set("buzz.enabled", on ? null : "false");
            config.save();
        }));
        r.add(new Link("Xbox keyboard / mouse mapper", "Map keyboard and mouse inputs to Xbox controller buttons.", null, this::xboxKeyboardPage));
        r.add(new Header("Keyboard keys"));
        r.add(new Info("While a game runs, GamePad buttons are typed as these keys into the emulator. "
                + "The defaults follow RetroArch (A=X, B=Z, X=S, Y=A, L=Q, R=W, + = Enter)."));
        for (int p = 1; p <= KeyMap.MAX_PLAYERS; p++) {
            int player = p;
            r.add(new Link("Player " + p, null, null, () -> keysPage(player)));
        }
        return r;
    }

    private Page xboxKeyboardPage() {
        return new Page("Xbox keyboard / mouse mapper", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("Choose an input for each Xbox control. F8 toggles the adapter in the Xbox player; Escape releases the mouse. Changes apply to the next stream."));
            List<String> inputs = XboxKeyboardMap.inputs();
            for (String target : XboxKeyboardMap.defaults().keySet()) {
                r.add(new Choice(XboxKeyboardMap.label(target), "Left / right or A changes the assigned input.",
                        () -> inputs, () -> Math.max(0, inputs.indexOf(XboxKeyboardMap.binding(config, target))),
                        i -> { config.set("xcloud.bind." + target, inputs.get(i)); config.save(); }));
            }
            r.add(new NumberRow("Mouse sensitivity", "Higher values move the right stick further for the same mouse movement.",
                    10, 300, () -> config.getInt("xcloud.mouseSensitivity", 100),
                    n -> { config.set("xcloud.mouseSensitivity", Integer.toString(n)); config.save(); }));
            r.add(new Action("Reset mappings", "Restore the default Xbox keyboard and mouse controls.", () -> {
                for (String target : XboxKeyboardMap.defaults().keySet()) config.set("xcloud.bind." + target, null);
                config.set("xcloud.mouseSensitivity", null);
                config.save();
                reload(false);
            }, null, null));
            return r;
        });
    }

    /** The controllers plugged in here, to remap. */
    private Page controllersPage() {
        return new Page("Controller buttons", () -> {
            List<Row> r = new ArrayList<>();
            wiiuu.net.GamepadServer g = sv.gamepad().get();
            List<String[]> list = g == null ? List.of() : g.localControllers();
            if (list.isEmpty()) {
                r.add(new Info("No controller is plugged in. Controllers can be remapped while they're players of their own "
                        + "(Controllers are players on; Linux: with the virtual controllers working, Mac: with the Xcode Command "
                        + "Line Tools, which build its controller helper)."));
                return r;
            }
            r.add(new Info("Each controller's buttons, button for button, for every game and emulator (and on another "
                    + "WII-UU it's sent to). Controllers of the same kind share their layout."));
            for (String[] c : list) {
                r.add(new Link(c[1], null, () -> g.remaps().changed(c[1]) ? "remapped" : "standard", () -> controllerPage(c[0], c[1])));
            }
            return r;
        });
    }

    private Page controllerPage(String id, String name) {
        return new Page(name, () -> {
            List<Row> r = new ArrayList<>();
            wiiuu.net.GamepadServer g = sv.gamepad().get();
            r.add(new Info("Choose a GamePad button, then press the button on " + name + " that should be it. The button "
                    + "that was it takes over the pressed one's old job, so nothing is lost. Extra buttons (paddles...) can "
                    + "be added too. Buttons go by place: A right, B bottom, X top, Y left."));
            for (PadButton b : wiiuu.input.PadRemap.TARGETS) r.add(new PadMapRow(id, name, b));
            r.add(new Action("Back to the standard layout", null, () -> {
                if (g != null) {
                    g.remaps().reset(name);
                    g.releaseController(id);
                }
                say(name + ": standard layout");
            }, null, "Press A again to reset"));
            return r;
        });
    }

    /** Other WII-UUs on the network: the ones nearby (to link with) and the linked ones. */
    private Page peersPage() {
        return new Page("Other WII-UUs", () -> {
            List<Row> r = new ArrayList<>();
            wiiuu.net.GamepadServer g = sv.gamepad().get();
            wiiuu.net.Peers pr = g == null ? null : g.peers();
            if (pr == null) {
                r.add(new Info("The GamePad server is off, so other WII-UUs can't find this one."));
                return r;
            }
            r.add(new Info("Link two WII-UUs on the same network once, with the pairing code of the other one (its "
                    + "Settings > GamePad & players). Then controllers plugged in here can play there, as players of "
                    + "their own, and Choccy Milk's saves stay the same on both."));
            r.add(new Info("This one: " + pr.myName() + " · " + g.url().replaceFirst("^http://", "").replaceFirst("/$", "")
                    + (g.requiresCode() ? " · code " + g.code() : " · no code needed")));
            List<wiiuu.net.Peers.Link> links = pr.links();
            if (!links.isEmpty()) r.add(new Header("Linked"));
            for (wiiuu.net.Peers.Link l : links) {
                r.add(new Link(l.name(), null, () -> (pr.online(l) ? "" : "not reached · ") + (l.forward() ? "gets controllers" : l.sync() ? "syncs saves" : "linked"),
                        () -> peerPage(pr, l)));
            }
            List<wiiuu.net.Peers.Seen> near = pr.nearby();
            r.add(new Header("Nearby"));
            if (near.isEmpty()) r.add(new Info("No other WII-UU heard on this network yet (they need 1.9.87 or newer, and "
                    + "their GamePad server on). You can also link one by its address below."));
            for (wiiuu.net.Peers.Seen n : near) {
                r.add(new Action("Link with " + n.name(), n.host() + " · WII-UU " + n.version(), () -> askCode(pr, n.name(), n.host() + ":" + n.port()),
                        null, null));
            }
            r.add(new Action("Link by address", "Its address and port, as its GamePad page shows them (like 192.168.1.20:8080).",
                    () -> edit("Address of the other WII-UU", "", false, a -> {
                        if (!a.isBlank()) askCode(pr, a.trim(), a.trim());
                    }), null, null));
            return r;
        });
    }

    /** Asks for the other WII-UU's pairing code, then links (in the background). */
    private void askCode(wiiuu.net.Peers pr, String name, String address) {
        edit("Pairing code on " + name + "'s TV", "", false, code -> {
            say("Linking with " + name + "…");
            Thread t = new Thread(() -> {
                String err = pr.link(address, config.port(), code);
                javax.swing.SwingUtilities.invokeLater(() -> {
                    say(err == null ? "Linked with " + name + ": saves sync from now on" : err);
                    reload(false);
                });
            }, "peers-link");
            t.setDaemon(true);
            t.start();
        });
    }

    private Page peerPage(wiiuu.net.Peers pr, wiiuu.net.Peers.Link l) {
        return new Page(l.name(), () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info(l.host() + (pr.online(l) ? "" : " · not reached lately (off, or on another network)")
                    + (l.state().isEmpty() ? "" : " · " + l.state())));
            r.add(new Toggle("Send my controllers there", "The controllers plugged in here play on " + l.name() + " instead, "
                    + "each as a player of its own (Linux with the virtual controllers, or a Mac). Only one WII-UU at a time.",
                    l::forward, on -> {
                pr.setForward(l, on);
                say(on ? "Controllers plugged in here now play on " + l.name() : "Controllers play here again");
            }));
            r.add(new Toggle("Sync saves", "Choccy Milk's saves and save states (~/.wiiuu/saves) both ways: the newer copy "
                    + "wins, the one it replaces is kept in saves/.backup. Never while a game runs on either.",
                    l::sync, on -> pr.setSync(l, on)));
            r.add(new Toggle("Copy its games", "Games " + l.name() + " has and this one doesn't are copied here, into the same "
                    + "console folders (resuming where a copy stopped, paused while a game runs). Nothing is replaced or deleted: "
                    + "a game deleted here comes back while this is on. Turn it on on both to have the same games on both.",
                    l::games, on -> {
                pr.setGames(l, on);
                say(on ? "Copying the games " + l.name() + " has and this one doesn't…" : "Games stay as they are");
            }));
            r.add(new Link("Which consoles", "Pick the consoles (and so the emulators) whose games are copied from "
                    + l.name() + ".", () -> {
                long off = wiiuu.net.Peers.gameSystems().stream().filter(sy -> !l.copies(sy.id())).count();
                return off == 0 ? "all" : (wiiuu.net.Peers.gameSystems().size() - off) + " of " + wiiuu.net.Peers.gameSystems().size();
            }, () -> peerConsolesPage(pr, l)));
            r.add(new Action("Copy games now", null, () -> {
                pr.gamesSoon(l);
                say("Looking at " + l.name() + "'s games…");
            }, () -> l.games() ? l.gameState() : "off", null));
            r.add(new Action("Sync now", null, () -> {
                pr.syncSoon(l);
                say("Syncing saves with " + l.name() + "…");
            }, l::state, null));
            r.add(new Action("Unlink", "Forget " + l.name() + " (it forgets this one too).", () -> {
                pr.unlink(l);
                say("Unlinked " + l.name());
                back();
            }, null, "Press A again to unlink"));
            return r;
        });
    }

    /** The consoles whose games are copied from a linked WII-UU: the ones it has games for first. */
    private Page peerConsolesPage(wiiuu.net.Peers pr, wiiuu.net.Peers.Link l) {
        return new Page("Games from " + l.name(), () -> {
            List<Row> r = new ArrayList<>();
            java.util.Map<String, Integer> theirs = l.theirGames();
            r.add(new Info("Games of the consoles turned on here are copied from " + l.name() + (l.games() ? "" : " (once "
                    + "\"Copy its games\" is on)") + ". Turning one off copies nothing more of it; what is here already stays."
                    + (theirs.isEmpty() ? " (How many games it has shows after the first look: Copy games now.)" : "")));
            List<wiiuu.core.GameSystem> all = new ArrayList<>(wiiuu.net.Peers.gameSystems());
            all.sort(java.util.Comparator.comparing((wiiuu.core.GameSystem sy) -> theirs.getOrDefault(sy.id(), 0) == 0));
            r.add(new Action("All on", null, () -> {
                for (wiiuu.core.GameSystem sy : all) pr.setCopies(l, sy.id(), true);
                say("All consoles' games are copied from " + l.name());
            }, null, null));
            r.add(new Action("All off", null, () -> {
                for (wiiuu.core.GameSystem sy : all) pr.setCopies(l, sy.id(), false);
                say("No games are copied from " + l.name() + " now; turn on the consoles you want");
            }, null, null));
            for (wiiuu.core.GameSystem sy : all) {
                int n = theirs.getOrDefault(sy.id(), 0);
                String has = theirs.isEmpty() ? "" : n == 0 ? " · none there" : " · " + n + (n == 1 ? " file there" : " files there");
                r.add(new Toggle(sy.name(), sy.emulator() + has, () -> l.copies(sy.id()), on -> {
                    pr.setCopies(l, sy.id(), on);
                    say(sy.name() + (on ? ": copied from " : ": not copied from ") + l.name());
                }));
            }
            return r;
        });
    }

    /** The connected phones and controllers and their player numbers; changing one swaps it with the one that had it. */
    private Page playerOrderPage() {
        return new Page("Player order", () -> {
            List<Row> r = new ArrayList<>();
            wiiuu.net.GamepadServer g = sv.gamepad().get();
            if (g == null) {
                r.add(new Info("The phone GamePad server is off."));
                return r;
            }
            List<wiiuu.net.GamepadServer.Pad> pads = g.pads();
            if (pads.isEmpty()) {
                r.add(new Info("No phone is connected and no controller plugged in. Press + in the menu and scan the QR code "
                        + "with a phone, or plug in a controller."));
                return r;
            }
            r.add(new Info("Left / right changes a number. A number another phone or controller has is swapped with it."));
            int max = config.getInt("server.maxPlayers", 4) > 4 ? 8 : 4;
            List<String> names = new ArrayList<>();
            names.add("Viewer");
            for (int p = 1; p <= max; p++) names.add("Player " + p);
            int n = 0, k = 0;
            for (wiiuu.net.GamepadServer.Pad pad : pads) {
                String id = pad.id();
                r.add(new Choice((pad.controller() ? "Controller " + (++k) : "Phone " + (++n)) + ": " + pad.label(), null, () -> names, () -> {
                    for (wiiuu.net.GamepadServer.Pad now : g.pads()) if (now.id().equals(id)) return now.player();
                    return 0;
                }, i -> {
                    String err = g.setPlayer(id, i);
                    if (err != null) say(err);
                }));
            }
            r.add(new Action("Number them 1, 2, 3... again", "Closes gaps: after player 1 left, player 2 becomes player 1.", () -> {
                g.renumber();
                say("Numbered 1 to " + Math.min(pads.size(), max) + " now");
                reload(false);
            }, null, null));
            return r;
        });
    }

    private Page keysPage(int player) {
        return new Page("Player " + player + " keys", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Action("Reset to the defaults", null, () -> {
                for (PadButton b : PadButton.values()) config.set("keys.p" + player + "." + b.name(), null);
                config.save();
                say("Player " + player + "'s keys are the defaults again");
            }, null, "Press A again to reset"));
            for (PadButton b : PadButton.values()) r.add(new KeyRow(player, b));
            return r;
        });
    }

    private List<Row> openBasedRows() {
        List<Row> r = new ArrayList<>();
        wiiuu.core.OpenBased ob = sv.openBased();
        r.add(new Info("Your OpenBased server's movies and episodes show up as a channel on the home screen and play "
                + "full screen on the TV (mpv works best: it resumes where you stopped and saves your progress)."));
        r.add(new Text("Server address", "For example http://192.168.1.20:8080 (OpenBased's issuer address).",
                () -> config.get("openbased.url", ""), v -> {
            String url = v.trim();
            config.set("openbased.url", url.isEmpty() ? null : url);
            if (url.isEmpty()) config.set("openbased.token", null);
            config.save();
        }, false, "not set"));
        boolean hasToken = !config.get("openbased.token", "").isBlank();
        // linking with a code: nothing to set up on the server (OpenBased's device links)
        r.add(new Action("Link with a code", "WII-UU shows a code; approve it in OpenBased's web app, on your phone or "
                + "anywhere you're signed in. Nothing to set up on the server.", () -> {
            if (ob == null) return;
            say("Asking OpenBased for a code…");
            Thread t = new Thread(() -> {
                String why = null;
                try {
                    ob.startLink(config.get("openbased.url", ""));
                } catch (java.io.IOException e) {
                    why = e.getMessage();
                }
                String msg = why;
                javax.swing.SwingUtilities.invokeLater(() -> {
                    say(msg != null ? msg : "Approve the code in OpenBased");
                    reload(false);
                });
            }, "openbased-link-start");
            t.setDaemon(true);
            t.start();
        }, () -> ob == null ? "" : ob.user() != null && ob.pendingLink() == null ? "Signed in as " + ob.user()
                : ob.linkState().isEmpty() ? (hasToken ? "Connected with a token" : "Not signed in") : ob.linkState(), null));
        wiiuu.core.OpenBased.Link pending = ob == null ? null : ob.pendingLink();
        if (pending != null) {
            r.add(new Info("Your code:   " + pending.userCode()));
            r.add(new Info("Enter it at " + pending.verificationUri() + " (signed in to OpenBased), or open this on your phone: "
                    + pending.verificationUriComplete()));
            r.add(new Action("Stop waiting", null, () -> {
                ob.cancelLink();
                reload(false);
            }, null, null));
        }
        if (hasToken && ob != null) {
            r.add(new Action("Sign out", "Revokes WII-UU's token on OpenBased and forgets it here.", () -> {
                say(ob.signOut());
                reload(false);
            }, null, "Press A again to sign out"));
        }
        r.add(new Header("Older OpenBased servers"));
        r.add(new Action("Sign in with OpenBased", "OpenBased's sign-in page, for servers that can't link with a code yet: "
                + "they need WII-UU set up as a client (below). Needs the GamePad server.", this::signIn, null, null));
        r.add(new Text("Personal access token", "Or paste one from OpenBased's API tokens page: media.read, media.stream, "
                + "history.read, history.write and profile, 1 year. Ctrl+V pastes.",
                () -> config.get("openbased.token", ""), v -> {
            if (v.isBlank()) return;                       // empty keeps the one set
            config.set("openbased.token", v.trim());
            config.set("openbased.tokenId", null);
            config.set("openbased.user", null);
            config.save();
        }, true, "none"));
        r.add(new Text("Video player", "Empty: mpv, else VLC, else ffplay. Your own: {url} {title} {start}.",
                () -> config.get("openbased.player", ""), v -> {
            config.set("openbased.player", v.isBlank() ? null : v.trim());
            config.save();
        }, false, "mpv, VLC or ffplay"));
        String base = sv.gamepadBase().get();
        String snippet = ob == null || base == null ? "(turn on the GamePad server first)" : ob.clientConfig(ob.redirectUri(base));
        r.add(new Info("For Sign in with OpenBased only, once, on the server: add this under openbased.clients in its application.yml (/etc/openbased/application.yml when "
                + "installed as a service; then sudo systemctl restart openbased):"));
        for (String line : snippet.split("\n")) r.add(new Info("    " + line));
        r.add(new Info("GamePad while a video plays: A / + pause, ◀ ▶ seek, ▲ ▼ a minute, ZL / ZR volume, Y mute, "
                + "X subtitles, HOME closes it."));
        return r;
    }

    private void signIn() {
        wiiuu.core.OpenBased ob = sv.openBased();
        String base = sv.gamepadBase().get();
        if (ob == null || base == null) {
            say("Signing in comes back through the GamePad server: turn it on first");
            return;
        }
        if (config.get("openbased.url", "").isBlank()) {
            say("Enter the server address first");
            return;
        }
        try {
            String url = ob.loginUrl(ob.redirectUri(base), null);
            java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
            say("Finish signing in in the browser");
        } catch (Exception e) {
            say("No browser here: sign in from the phone (GamePad page, Library, OpenBased)");
        }
    }

    private Path actionsBuild;
    private String actionsBuildStatus = "Download a successful build artifact, then select its ZIP here";

    private String updateStatus = "Version " + wiiuu.Main.BUILD_VERSION;
    private Updater.Release release;
    private List<Changelog.Entry> releaseNotes = List.of();
    private boolean updating;

    private String pluginStatus = "The shared plugin runtime sets up its own portable Node.js and npm.";
    private volatile String xcloudRuntimeStatus = "Native game catalog and Microsoft device-code login; portable Chrome for WebRTC.";
    private Page pluginStorePage() {
        return new Page("Plugin store", () -> {
            List<Row> rows = new ArrayList<>();
            rows.add(new Info("Bundled apps appear in the bottom bar. Xbox Cloud Gaming has a native login/catalog and an isolated portable Chromium player."));
            rows.add(new Action("Install / repair plugin runtime", "Sets up portable Node.js and the browser in your WII-UU data folder. Close plugin apps first.", () -> {
                pluginStatus = "Setting up portable Node.js and the browser...";
                wiiuu.core.PluginStore.install(config, message -> SwingUtilities.invokeLater(() -> {
                    pluginStatus = message;
                    reload(false);
                }));
                reload(false);
            }, () -> wiiuu.core.PluginStore.installing() ? "Installing..." : wiiuu.core.PluginStore.ready(config) ? "Installed" : "Not installed", null));
            rows.add(new Info(pluginStatus));
            for (wiiuu.core.PluginStore.Entry entry : wiiuu.core.PluginStore.catalog()) {
                String kind = entry.externalPlugin() ? " · Xbox streaming" : entry.embeddedPlugin() || entry.discPlugin() ? " · Built-in app"
                        : entry.nativePlugin() ? " · Native" : entry.tvPlugin() ? " · TV mode" : " · Website";
                rows.add(new Header(entry.name() + kind));
                rows.add(new Info(entry.description()));
                if (entry.externalPlugin()) {
                    rows.add(new Info("Xbox Cloud Gaming: " + (wiiuu.core.XboxCloudRuntime.ready(config)
                            ? "Portable Chromium and Xbox backend ready" : "Streaming runtime not installed")));
                    rows.add(new Action("Install / update Xbox Cloud runtime",
                            "Download official portable Chrome for Testing for Linux ARM64/x86-64, "
                            + "macOS or Windows x64; install local Xbox login and WebRTC packages. "
                            + "A working Node.js + npm installation is required.", () -> {
                                xcloudRuntimeStatus = "Preparing the xCloud streaming runtime...";
                                reload(false);
                                wiiuu.core.XboxCloudRuntime.install(config, status ->
                                        SwingUtilities.invokeLater(() -> {
                                            xcloudRuntimeStatus = status;
                                            reload(false);
                                        }));
                            }, () -> wiiuu.core.XboxCloudRuntime.installing()
                                    ? "Installing..." : wiiuu.core.XboxCloudRuntime.ready(config)
                                    ? "Installed" : "Not installed", null));
                    rows.add(new Info(xcloudRuntimeStatus));
                    rows.add(new Info("Launch Xbox Cloud Gaming from the dock for a native Microsoft code login "
                            + "and a searchable game list. The Chromium window is used only while playing."));
                }
                rows.add(new Toggle("Activate " + entry.name(),
                        "Adds this app to the bottom bar. Deactivating stops its process.",
                        () -> wiiuu.core.PluginStore.enabled(config, entry), enabled -> {
                            wiiuu.core.PluginStore.setEnabled(config, entry, enabled);
                            view.reloadPluginDock();
                        }));
                if (entry.tvPlugin()) {
                    rows.add(toggle("YouTube TV compatibility mode", "Use the PS4 profile the next time YouTube TV opens.",
                            wiiuu.core.PluginStore.YOUTUBE_TV_COMPATIBILITY, false, null));
                }
            }
            return rows;
        });
    }

    private volatile boolean demoBusy;
    private volatile String demoStatus = "No backup created this session";

    private void backupDemoTo(Path folder) {
        demoBusy = true;
        demoStatus = "Creating and verifying USB backup...";
        reload(false);
        Thread worker = new Thread(() -> {
            String status;
            try {
                Path zip = wiiuu.core.DemoDevice.backup(config, folder);
                status = "Verified: " + zip.toString();
            } catch (IOException e) { status = "Backup failed: " + e.getMessage(); }
            final String message = status;
            SwingUtilities.invokeLater(() -> {
                demoBusy = false;
                demoStatus = message;
                say(message);
                if (page != null) reload(false);
            });
        }, "wiiuu-usb-demo-backup");
        worker.setDaemon(true);
        worker.start();
    }

    private void restoreDemoFrom(Path file) {
        if (!file.getFileName().toString().equals("WII-UU-demo-backup.zip")) {
            say("Select WII-UU-demo-backup.zip from the USB drive.");
            return;
        }
        demoBusy = true;
        demoStatus = "Verifying backup...";
        reload(false);
        Thread worker = new Thread(() -> {
            String error = null;
            try { wiiuu.core.DemoDevice.scheduleRestore(config, file); }
            catch (IOException e) { error = e.getMessage(); }
            String failure = error;
            SwingUtilities.invokeLater(() -> {
                demoBusy = false;
                if (failure != null) {
                    demoStatus = "Restore failed: " + failure;
                    say(demoStatus);
                    reload(false);
                } else {
                    demoStatus = "Verified. Restarting to restore...";
                    sv.restartIntoGuide().run();
                }
            });
        }, "wiiuu-usb-demo-restore");
        worker.setDaemon(true);
        worker.start();
    }

    private Page profilesPage() {
        return new Page("User profiles", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("ROMs, emulators and device setup are shared. Each user keeps their own "
                    + "preferences, RetroAchievements/OpenBased sign-ins and Choccy Milk saves. "
                    + "Switching restarts WII-UU; these local profiles are not password-protected OS accounts."));
            String active = config.userId();
            for (wiiuu.core.Config.Users.Profile user : wiiuu.core.Config.Users.list(config.home())) {
                boolean current = user.id().equals(active);
                r.add(new Action((current ? "Current: " : "Switch to: ") + user.name(),
                        current ? "This is the current user." : "Switch to this user and restart WII-UU.",
                        () -> {
                            if (current) { say("Already signed in as " + user.name()); return; }
                            if (view.gameRunning()) { say("Close the running game before switching users."); return; }
                            try {
                                wiiuu.core.Config.Users.select(config.home(), user.id());
                                sv.restartForUser().run();
                            } catch (IOException | IllegalArgumentException e) {
                                say("Unable to switch users: " + e.getMessage());
                            }
                        }, null, null));
            }
            r.add(new Action("Add user", "Create a separate local profile with empty sign-ins and saves.", () ->
                    edit("New user name", "", false, name -> {
                        try {
                            wiiuu.core.Config.Users.Profile added = wiiuu.core.Config.Users.create(config.home(), name);
                            reload(false);
                            say("Created " + added.name() + ". Select it above to switch.");
                        } catch (IOException | IllegalArgumentException e) {
                            say("Unable to create user: " + e.getMessage());
                        }
                    }), null, null));
            r.add(new Action("Add RetroAchievements user", "Create a local profile with an existing RetroAchievements username. Sign in after switching.", () ->
                    edit("RetroAchievements username", "", false, name -> {
                        try {
                            wiiuu.core.Config.Users.Profile added =
                                    wiiuu.core.Config.Users.createAchievementUser(config.home(), name);
                            reload(false);
                            say("Created " + added.name() + ". Switch to it and open RetroAchievements account to sign in.");
                        } catch (IOException | IllegalArgumentException e) {
                            say("Unable to create user: " + e.getMessage());
                        }
                    }), null, null));
            r.add(new Link("Achievements viewer", "View progress for the current local user.", null,
                    this::achievementViewerPage));
            r.add(new Link("RetroAchievements account", "Set up achievements for the current local user.",
                    () -> config.get("ra.user", "").isBlank() ? "not set" : config.get("ra.user", ""),
                    this::achievementsPage));
            r.add(new Action("Rename current user", "The user ID and saved data stay the same.", () ->
                    edit("User name", wiiuu.core.Config.Users.active(config.home()).name(), false, name -> {
                        try {
                            wiiuu.core.Config.Users.rename(config.home(), active, name);
                            reload(false);
                            say("User renamed.");
                        } catch (IOException | IllegalArgumentException e) {
                            say("Unable to rename user: " + e.getMessage());
                        }
                    }), null, null));
            r.add(new Link("Remove inactive user", "Remove a profile from the chooser. Its files are retained for recovery.",
                    null, this::removeProfilesPage));
            boolean console = "1".equals(System.getenv("WIIUU_CONSOLE"));
            r.add(new Action(console ? "Sign out & shut down" : "Sign out & quit WII-UU",
                    "End this session. The user selection dialog appears at the next boot, "
                            + "even if only one user exists. Saved games and settings are kept.",
                    () -> view.signOut(), null,
                    console ? "Press A again to sign out and shut down"
                            : "Press A again to sign out and quit WII-UU"));
            return r;
        });
    }

    private Page removeProfilesPage() {
        return new Page("Remove user", () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("Removing a user hides it from the list but does not erase its saved files. "
                    + "The default or currently active user cannot be removed."));
            for (wiiuu.core.Config.Users.Profile user : wiiuu.core.Config.Users.list(config.home())) {
                if (user.id().equals("default") || user.id().equals(config.userId())) continue;
                r.add(new Action("Remove " + user.name(), "Archive this inactive user without deleting files.", () -> {
                    try {
                        wiiuu.core.Config.Users.remove(config.home(), user.id());
                        reload(false);
                        say(user.name() + " removed from the user list; data kept.");
                    } catch (IOException | IllegalArgumentException e) {
                        say("Unable to remove user: " + e.getMessage());
                    }
                }, null, "Press A again to remove the profile (files are kept)"));
            }
            if (r.size() == 1) r.add(new Info("No inactive user profiles to remove."));
            return r;
        });
    }

    private List<Row> systemRows() {
        List<Row> r = new ArrayList<>();
        r.add(new Header("Users"));
        r.add(new Link("User profiles", "Create, rename or switch local profiles with separate settings, sign-ins and saves.",
                () -> wiiuu.core.Config.Users.active(config.home()).name(), this::profilesPage));
        r.add(new Header("Apps"));
        r.add(new Link("Plugin store", "Activate bundled apps for the bottom bar.", null, this::pluginStorePage));
        r.add(new Header("Storage"));
        r.add(new Action("Storage and migration", "Choose a new drive or transfer WII-UU data over the local network.", () -> {
            if (view.gameRunning()) { say("Close the current game before transferring data."); return; }
            MigrationPanel.open(view, config);
        }, () -> config.home().toString(), null));
        r.add(new Header("USB backup & factory reset"));
        r.add(new Action("Backup to USB", "Choose a USB folder and create a verified WII-UU backup. Existing backups are never overwritten.", () -> {
            if (view.gameRunning() || demoBusy) { say("Close the game and finish any current backup first."); return; }
            push(browser("Backup destination", Paths.get(System.getProperty("user.home")), true,
                    folder -> backupDemoTo(folder)));
        }, () -> demoStatus, null));
        r.add(new Action("Load backup from USB", "Choose the WII-UU-demo-backup.zip on your USB drive, verify it and restart to restore.", () -> {
            if (view.gameRunning() || demoBusy) { say("Close the game and finish any current backup first."); return; }
            push(browser("Choose USB backup", Paths.get(System.getProperty("user.home")), false,
                    file -> restoreDemoFrom(file)));
        }, null, "Press A again to replace local WII-UU data"));
        r.add(new Action("Factory reset WII-UU", "Erase WII-UU's local settings and managed data and restart to first-run setup. External ROM folders are not erased.", () -> {
            if (view.gameRunning() || demoBusy) { say("Close the game and finish any current backup first."); return; }
            try {
                wiiuu.core.DemoDevice.scheduleReset(config);
                sv.restartIntoGuide().run();
            } catch (IOException e) { say("Reset was not scheduled: " + e.getMessage()); }
        }, null, "Press A again to ERASE local WII-UU data and restart"));
        r.add(new Header("Diagnostics"));
        r.add(new Info("Optional log sharing is off by default. To enable it, open the first step "
                + "of the setup guide and click the WII-UU logo ten times, enter a four-digit "
                + "PIN, read the disclaimer, and accept."));
        r.add(new Action("Diagnostic sharing", "Status of the opted-in archive log uploads.",
                () -> say(wiiuu.core.Diagnostics.status(config)),
                () -> wiiuu.core.Diagnostics.status(config), null));
        r.add(new Action("Upload logs now",
                "Manually request a diagnostic report without waiting for the next scheduled upload.",
                () -> {
                    if (!wiiuu.core.Diagnostics.enabled(config)) {
                        say("Diagnostic sharing is off. Enable it in the setup guide first.");
                    } else if (wiiuu.core.Diagnostics.uploadNow(config, wiiuu.core.BuildInfo.version())) {
                        say("Diagnostic upload queued. The row shows the actual result.");
                    } else {
                        say("A manual upload is already queued.");
                    }
                }, () -> wiiuu.core.Diagnostics.uploadStatus(config), null));
        r.add(new Action("Stop sharing & delete remote logs",
                "Stop all diagnostic uploads immediately and request removal of stored logs on the archive server.",
                () -> {
                    try {
                        wiiuu.core.Diagnostics.disable(config);
                        wiiuu.core.Diagnostics.runSoon(config, wiiuu.core.BuildInfo.version());
                        say("Sharing stopped. Remote deletion requested.");
                    } catch (IOException e) { say("Could not stop diagnostics: " + e.getMessage()); }
                }, () -> wiiuu.core.Diagnostics.status(config),
                "Press A again to revoke consent and request log deletion"));
        r.add(new Header("Updates"));
        r.add(new Info(wiiuu.core.BuildInfo.description() + " · built " + wiiuu.core.BuildInfo.builtAt()));
        r.add(new Choice("Update channel", "Stable: final releases only. Beta: numbered previews and final releases. "
                + "Changing channels keeps this installation; older versions are never installed automatically.",
                () -> List.of("Stable", "Beta"),
                () -> sv.updater() != null && sv.updater().channel().equals("beta") ? 1 : 0,
                i -> {
                    if (updating) { say("Wait for the current update check to finish."); return; }
                    config.set("update.channel", i == 1 ? "beta" : "stable");
                    config.save(); release = null; releaseNotes = List.of(); updateStatus = "Channel changed — check for updates";
                }));
        r.add(new Action("Check for updates", null, this::updatesPressed, () -> updateStatus, null));
        if (release != null) {
            r.add(new Action("Update to " + release.version(), "Your settings, games, paired phones and emulators are kept. "
                    + "WII-UU restarts when it's done.", this::upgrade, null, "Press A again to update now"));
            for (Changelog.Entry e : releaseNotes) {
                r.add(new Header(e.version()));
                for (String s : e.summary()) r.add(new Info(s));
                for (String s : e.points()) r.add(new Info("•  " + s));
            }
        }
        r.add(new Link("Release archive", "Browse, inspect and install archived stable or beta builds without leaving WII-UU.",
                null, this::openArchive));
        r.add(new Action("GitHub Actions builds", "Open successful builds in your browser (GitHub sign-in may be required).", () -> {
            try {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create("https://github.com/Stoppedwumm/WII-UU/actions/workflows/build.yml"));
            } catch (Exception e) { say("Open github.com/Stoppedwumm/WII-UU/actions in your browser"); }
        }, null, null));
        r.add(new Action("Choose a build ZIP", "Select the WII-UU artifact ZIP downloaded from GitHub Actions.",
                this::chooseActionsBuild, () -> actionsBuildStatus, null));
        if (actionsBuild != null) r.add(new Action("Install selected beta build", "Installs the selected code and restarts WII-UU. Settings and games are kept.",
                this::installActionsBuild, null, "Press A again to install this beta build"));
        r.add(new Link("What's new", "Everything that changed, newest first.", null, this::whatsNewPage));
        r.add(new Header("Setup guide"));
        r.add(new Action("Show the setup guide", "The welcome and setup screens from the first start.", () -> {
            close();
            sv.showGuide().run();
        }, null, null));
        r.add(new Action("Restart into the setup guide", "Restarts WII-UU like on its first start: the start-up animation, "
                + "the intro, then the guide. Settings and games are kept.", sv.restartIntoGuide(), null,
                "Press A again to restart"));
        r.add(toggle("WII-UU talks in the guide", "Its little helper in the setup guide says its lines out loud.",
                "ui.guideVoice", true, null));
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("linux")) {
            r.add(new Header("Graphics"));
            List<String> glIds = List.of("auto", "true", "false");
            List<String> glNames = List.of(wiiuu.Main.graphicsChipFound() ? "Automatic (graphics chip found: on)"
                    : "Automatic (no graphics chip driver: off)", "On", "Off");
            r.add(new Choice("Draw with the graphics chip (OpenGL)", "Much smoother on a Raspberry Pi and big TVs. "
                    + "Turn it off if the menu looks wrong or stays black. From the next start.",
                    () -> glNames,
                    () -> Math.max(0, glIds.indexOf(switch (config.get("ui.opengl", "auto").trim().toLowerCase(Locale.ROOT)) {
                        case "true", "on", "yes" -> "true";
                        case "false", "off", "no" -> "false";
                        default -> "auto";
                    })),
                    i -> {
                        config.set("ui.opengl", i == 0 ? null : glIds.get(i));
                        config.save();
                    }));
        }
        if (os.contains("win")) {
            r.add(new Header("Windows"));
            r.add(new Action("Install the virtual display", "For split DS / 3DS screens. Asks for administrator rights once.", () -> {
                say("Installing… allow the administrator prompt");
                Thread t = new Thread(() -> {
                    String result = wiiuu.screen.VirtualDisplay.installWindows(config);
                    SwingUtilities.invokeLater(() -> say(result));
                }, "install-virtual-display");
                t.setDaemon(true);
                t.start();
            }, null, null));
        }
        if (os.contains("mac")) {
            r.add(new Header("macOS permissions"));
            r.add(new Info("Turn on WII-UU (or Java / Terminal) in both, then restart WII-UU: without them the GamePad screen "
                    + "stays black and buttons don't reach games."));
            r.add(new Action("Screen Recording", null, () -> openMacPane("Privacy_ScreenCapture"), null, null));
            r.add(new Action("Accessibility", null, () -> openMacPane("Privacy_Accessibility"), null, null));
        }
        r.add(new Header("About"));
        r.add(new Info("WII-UU " + wiiuu.Main.BUILD_VERSION + ". Settings are in " + config.home().resolve("config.properties")));
        return r;
    }

    private Page whatsNewPage() {
        return new Page("What's new", () -> {
            List<Row> r = new ArrayList<>();
            for (Changelog.Entry e : Changelog.bundled().entries()) {
                r.add(new Header(e.version() + (e.date() == null ? "" : "  ·  " + e.date())));
                for (String s : e.summary()) r.add(new Info(s));
                for (String s : e.points()) r.add(new Info("•  " + s.replace("`", "").replace("*", "")));
            }
            return r;
        });
    }

    // ---- WII-UU, keeping you company in here ---------------------------------------------------------

    private final Mascot mascot = new Mascot();

    private boolean mascotOn() {
        return config.getBool("ui.mascot", true) || mascot.talking();    // (it finishes saying goodbye)
    }

    private void mascotCategory(int c) {
        if (c >= categories.size()) return;
        switch (categories.get(c)) {
            case "Look & sound" -> mascot.sayOne("Make me pretty!", "Dark mode? Light mode? I look good either way.");
            case "Games" -> mascot.sayOne("Ooh, games! I can find covers for them too.", "Where do your games live? Tell me here.");
            case "GamePad & players" -> mascot.sayOne("Phones become GamePads. Wild, right?", "Up to 8 players! I'll make snacks.");
            case "OpenBased" -> mascot.say("OpenBased: videos on your console. I don't judge.");
            case "System" -> mascot.sayOne("Careful in here. This is where the serious stuff lives.", "Updates, the setup guide... the boring-but-important corner.");
            case "Developer" -> mascot.say("Oh, a developer! Fancy. Don't break anything.");
            default -> { }
        }
    }

    private long lastToggleLine;

    private void mascotToggled(String label, boolean on) {
        if (label.equals("Menu music")) mascot.say(on ? "Thank you!" : "Ouch.");
        else if (label.equals("WII-UU helper")) {
            if (!on) mascot.say("Fine. I'll be quiet. Bye!");
        } else if (System.currentTimeMillis() - lastToggleLine > 8000) {
            mascot.sayOne(on ? new String[]{"On it!", "Done!", "Switched on. I remember everything."}
                    : new String[]{"Off it goes.", "Done!", "Switched off. Noted."});
        } else return;
        lastToggleLine = System.currentTimeMillis();
    }

    // ---- the Developer tab: press "Check for updates" 7 times in a row to unlock it ------------------

    private int devPresses;
    private long devPressAt;

    private void updatesPressed() {
        long now = System.currentTimeMillis();
        devPresses = now - devPressAt < 1500 ? devPresses + 1 : 1;
        devPressAt = now;
        if (categories.contains("Developer")) {
            if (devPresses >= 4) say("No need, you're already a developer.");
        } else if (devPresses >= 7) {
            config.set("dev.unlocked", "true");
            config.save();
            categories.add("Developer");
            Sfx.chime();
            mascot.say("Welcome to the club. We have snacks.");
            say("You're a developer now! The Developer tab is unlocked.");
        } else if (devPresses >= 3) {
            int left = 7 - devPresses;
            say("You're " + left + (left == 1 ? " step" : " steps") + " away from being a developer.");
        }
        checkForUpdates();
    }

    /** Every idle activity, by its rotation id and what it's called here. */
    private static final String[][] IDLE = {
            {"tetris", "Tetris"}, {"pong", "Pong"}, {"web", "Free games from a sketchy website"},
            {"shop", "Shopping on amazin.shop"}, {"art", "Decorating the menu"}, {"mail", "Reading fan mail"},
            {"night", "Up late on fanfic.com"}, {"studio", "Making a Future House banger"}};

    private List<Row> devRows() {
        List<Row> r = new ArrayList<>();
        r.add(new Header("UI tests"));
        r.add(new Action("Preview Linux network picker",
                "Show the native Wi-Fi menu with sample networks and password entry, even on Windows or macOS. No connections or settings are changed.",
                () -> networkPreview = new LinuxNetworkPicker(view, true), null, null));
        r.add(new Header("Animations"));
        r.add(new Action("Preview migration cutscene", "Watch the one-minute mascot story without transferring files.",
                () -> MigrationPanel.preview(view), null, null));
        r.add(new Action("Reset the 3.0 intro", "\"Claude is back\" plays again the next time WII-UU 3.0.0 starts. Only for this user.", () -> {
            config.set(ReturnIntro.SEEN, null);
            config.save();
            say("The 3.0 intro plays on your next start.");
        }, () -> config.getBool(ReturnIntro.SEEN, false) ? "Seen" : "Plays next start", null));
        r.add(new Header("Idle activities"));
        r.add(new Info("Starts one now, without waiting. Any button takes over again."));
        for (String[] a : IDLE) {
            r.add(new Action(a[1], null, () -> {
                close();
                view.startIdle(a[0]);
            }, null, null));
        }
        r.add(new Action("All of them, shuffled", "The usual order, starting now.", () -> {
            close();
            view.startIdle("");
        }, null, null));
        r.add(new Header("Minigames"));
        r.add(new Action("Boss fight: WII-UU", "WII-UU has a gun. Arrows / stick move, A / Space shoots, Esc quits.", () -> {
            close();
            view.startBoss();
        }, null, null));
        r.add(new Header("Developer tab"));
        r.add(new Action("Hide the Developer tab", "Press Check for updates 7 times to get it back.", () -> {
            config.set("dev.unlocked", "false");
            config.save();
            categories.remove("Developer");
            category = categories.size() - 1;
            inSidebar = true;
            page = categoryPage(category);
            reload(true);
            say("The Developer tab is hidden again.");
        }, null, null));
        return r;
    }

    // Archive state belongs to this Settings session; networking always runs off the UI thread.
    private static final int ARCHIVE_PAGE_SIZE = 12;
    private Page archivePage;
    private ReleaseArchive.Page archiveBuilds;
    private int archiveFilter, archiveOffset;
    private boolean archiveLoading;
    private String archiveStatus = "Loading archive…";

    private Page openArchive() {
        if (archivePage == null) archivePage = new Page("Release archive", this::archiveRows);
        if (archiveBuilds == null && !archiveLoading) loadArchive();
        return archivePage;
    }

    private List<Row> archiveRows() {
        List<Row> r = new ArrayList<>();
        r.add(new Choice("Show builds", "Filter the archive by release channel.", () -> List.of("All", "Stable", "Beta"),
                () -> archiveFilter, i -> {
                    if (archiveLoading) return;
                    archiveFilter = i; archiveOffset = 0; loadArchive(); reload(true);
                }));
        r.add(new Action("Refresh archive", null, this::loadArchive, () -> archiveLoading ? "Loading…" : archiveStatus, null));
        if (archiveLoading) { r.add(new Info("Loading builds from the archive…")); return r; }
        if (archiveBuilds == null) { r.add(new Info(archiveStatus)); return r; }
        if (archiveBuilds.builds().isEmpty()) r.add(new Info("No builds in this channel yet."));
        else r.add(new Info("Showing " + (archiveOffset + 1) + "–" + (archiveOffset + archiveBuilds.builds().size()) + " of " + archiveBuilds.total()));
        for (ReleaseArchive.Build build : archiveBuilds.builds()) {
            r.add(new Link(build.releaseVersion(), "View build details, release notes and installation options.",
                    () -> (build.installed(wiiuu.Main.BUILD_VERSION) ? "Installed · " : "") + build.channel()
                            + (build.bytes() > 0 ? String.format(java.util.Locale.ROOT, " · %.1f MiB", build.bytes() / 1048576.0) : ""),
                    () -> archiveDetails(build)));
        }
        if (archiveOffset > 0) r.add(new Action("Previous page", null, () -> {
            if (archiveLoading) return;
            archiveOffset = Math.max(0, archiveOffset - ARCHIVE_PAGE_SIZE); loadArchive(); reload(true);
        }, null, null));
        if (archiveBuilds.hasMore()) r.add(new Action("Next page", null, () -> {
            if (archiveLoading) return;
            archiveOffset += ARCHIVE_PAGE_SIZE; loadArchive(); reload(true);
        }, null, null));
        return r;
    }

    private void loadArchive() {
        if (archiveLoading) return;
        archiveLoading = true;
        archiveBuilds = null;
        int offset = archiveOffset;
        String filter = List.of("all", "stable", "beta").get(archiveFilter);
        if (page == archivePage) reload(false);
        Thread worker = new Thread(() -> {
            ReleaseArchive.Page result = null;
            String status;
            try { result = new ReleaseArchive(config).list(filter, offset, ARCHIVE_PAGE_SIZE); status = "Archive is up to date"; }
            catch (Exception e) { status = "Could not load archive: " + e.getMessage(); }
            ReleaseArchive.Page loaded = result;
            String message = status;
            SwingUtilities.invokeLater(() -> {
                archiveLoading = false; archiveBuilds = loaded; archiveStatus = message;
                if (page == archivePage) reload(false);
                view.repaint();
            });
        }, "release-archive-list");
        worker.setDaemon(true); worker.start();
    }

    private Page archiveDetails(ReleaseArchive.Build build) {
        List<Changelog.Entry> notes = new ArrayList<>();
        String[] status = {"Loading release notes…"};
        Page details = new Page(build.releaseVersion(), () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info("Build: " + build.version()));
            r.add(new Info("Channel: " + build.channel() + " · commit " + build.commit()));
            if (!build.publishedAt().isBlank()) r.add(new Info("Published: " + build.publishedAt()));
            boolean installed = build.installed(wiiuu.Main.BUILD_VERSION);
            boolean older = Updater.newer(wiiuu.Main.BUILD_VERSION, build.version());
            if (installed) r.add(new Info("This version is currently installed."));
            if (older) r.add(new Info("This build is older than your installed version. Installing it will downgrade WII-UU."));
            r.add(new Action(installed ? "Reinstall this build" : "Install this build",
                    "Download and verify this exact build, then restart. Settings, games and emulators are kept. "
                            + "Future updates will follow the " + build.channel() + " channel.",
                    () -> installArchiveBuild(build), () -> updating ? updateStatus : null,
                    older ? "Press A again to downgrade to " + build.releaseVersion() : "Press A again to install " + build.releaseVersion()));
            r.add(new Header("Release notes"));
            if (notes.isEmpty()) r.add(new Info(status[0]));
            for (Changelog.Entry entry : notes) {
                r.add(new Header(entry.version()));
                for (String text : entry.summary()) r.add(new Info(text));
                for (String text : entry.points()) r.add(new Info(text));
            }
            r.add(new Header("Verification"));
            r.add(new Info("SHA-256: " + build.release().sha256()));
            return r;
        });
        Thread worker = new Thread(() -> {
            List<Changelog.Entry> loaded = List.of();
            String message;
            try { loaded = new ReleaseArchive(config).notes(build); message = "No release notes were published for this build."; }
            catch (Exception e) { message = "Could not load notes: " + e.getMessage(); }
            List<Changelog.Entry> result = loaded;
            String text = message;
            SwingUtilities.invokeLater(() -> {
                notes.addAll(result); status[0] = text;
                if (page == details) reload(false);
                view.repaint();
            });
        }, "release-archive-notes");
        worker.setDaemon(true); worker.start();
        return details;
    }

    private void installArchiveBuild(ReleaseArchive.Build build) {
        if (updating || sv.updater() == null) return;
        if (view.gameRunning()) { say("Close the current game before installing another build."); return; }
        updating = true;
        updateStatus = "Downloading " + build.releaseVersion() + "…";
        Thread worker = new Thread(() -> {
            String previousChannel = config.get("update.channel", "stable");
            boolean changedChannel = false;
            try {
                Path directory = sv.updater().download(build.release());
                config.set("update.channel", build.channel());
                changedChannel = true;
                config.saveChecked();
                sv.updater().installAfterExit(directory);
                SwingUtilities.invokeLater(() -> {
                    updateStatus = "Installing: WII-UU restarts in a moment";
                    sv.exitForUpgrade().run();
                });
            } catch (Exception error) {
                if (changedChannel) { config.set("update.channel", previousChannel); config.save(); }
                SwingUtilities.invokeLater(() -> {
                    updating = false; updateStatus = "Archive install failed: " + error.getMessage(); say(updateStatus);
                    reload(false); view.repaint();
                });
            }
        }, "release-archive-install");
        worker.setDaemon(true); worker.start();
    }

    private void chooseActionsBuild() {
        if (updating || sv.updater() == null) return;
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
        chooser.setDialogTitle("Choose a GitHub Actions build ZIP");
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("WII-UU build ZIP", "zip"));
        if (chooser.showOpenDialog(view) != javax.swing.JFileChooser.APPROVE_OPTION) return;
        Path zip = chooser.getSelectedFile().toPath();
        updating = true;
        actionsBuild = null;
        actionsBuildStatus = "Preparing " + zip.getFileName() + "…";
        Thread worker = new Thread(() -> {
            Path prepared = null;
            String status;
            try {
                prepared = sv.updater().prepareBuild(zip);
                status = zip.getFileName() + " is ready to install";
            } catch (Exception e) { status = "Could not open build: " + e.getMessage(); }
            Path selected = prepared;
            String message = status;
            SwingUtilities.invokeLater(() -> {
                updating = false;
                actionsBuild = selected;
                actionsBuildStatus = message;
                if (category == 4 && stack.isEmpty()) reload(false);
                view.repaint();
            });
        }, "actions-build-prepare");
        worker.setDaemon(true);
        worker.start();
    }

    private void installActionsBuild() {
        if (actionsBuild == null || updating) return;
        try {
            sv.updater().installAfterExit(actionsBuild);
            updating = true;
            sv.exitForUpgrade().run();
        } catch (IOException e) { say("Could not install build: " + e.getMessage()); }
    }

    private void checkForUpdates() {
        if (sv.updater() == null || updating) return;
        updating = true;
        updateStatus = "Checking…";
        Thread t = new Thread(() -> {
            String status;
            Updater.Release rel = null;
            List<Changelog.Entry> notes = List.of();
            try {
                rel = sv.updater().check();
                if (rel != null) notes = sv.updater().notes(rel);
                status = rel == null ? "No newer " + sv.updater().channel() + " release (" + wiiuu.Main.BUILD_VERSION + ")" : "Version " + rel.version() + " is out";
            } catch (Exception e) {
                status = "Could not check: " + e.getMessage();
            }
            String s = status;
            Updater.Release found = rel;
            List<Changelog.Entry> n = notes;
            SwingUtilities.invokeLater(() -> {
                updating = false;
                updateStatus = s;
                release = found;
                releaseNotes = n;
                if (category == 4 && stack.isEmpty()) reload(false);
                view.repaint();
            });
        }, "settings-update");
        t.setDaemon(true);
        t.start();
    }

    private void upgrade() {
        if (release == null || updating) return;
        updating = true;
        Updater.Release rel = release;
        updateStatus = "Downloading " + rel.version() + "…";
        Thread t = new Thread(() -> {
            try {
                Path dir = sv.updater().download(rel);
                sv.updater().installAfterExit(dir);
                SwingUtilities.invokeLater(() -> {
                    updateStatus = "Installing: WII-UU restarts in a moment";
                    sv.exitForUpgrade().run();
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    updating = false;
                    updateStatus = "Update failed: " + e.getMessage();
                    view.repaint();
                });
            }
        }, "settings-upgrade");
        t.setDaemon(true);
        t.start();
    }

    private void openMacPane(String anchor) {
        try {
            new ProcessBuilder("open", "x-apple.systempreferences:com.apple.preference.security?" + anchor).start();
        } catch (IOException e) {
            say("Open System Settings > Privacy & Security yourself");
        }
    }

    /** Opens a folder in the computer's file manager; without one (Console Mode) says where it is. */
    private void openFolder(Path dir) {
        try {
            if (!java.awt.Desktop.isDesktopSupported()) throw new UnsupportedOperationException();
            java.awt.Desktop.getDesktop().open(dir.toFile());
            say("Opened " + dir);
        } catch (Exception e) {
            say("It's in " + dir);
        }
    }

    private Path musicFolder() {
        return config.home().resolve("music");
    }

    /** A built-in file browser: folders to go into, and the files (when picking a program). */
    private Page browser(String title, Path start, boolean folders, Consumer<Path> chosen) {
        Path at = start;
        while (at != null && !Files.isDirectory(at)) at = at.getParent();
        if (at == null) at = Paths.get(System.getProperty("user.home"));
        Path dir = at.toAbsolutePath();
        return new Page(title, () -> {
            List<Row> r = new ArrayList<>();
            r.add(new Info(dir.toString()));
            if (folders) {
                r.add(new Action("Use this folder", null, () -> {
                    chosen.accept(dir);
                    say("Chose " + dir);
                    while (!stack.isEmpty() && page.title().equals(title)) pop();
                }, null, null));
            }
            if (dir.getParent() != null) {
                r.add(new Row(".. (the folder above)", null) {
                    @Override
                    void activate() {
                        Sfx.back();
                        replacePage(browser(title, dir.getParent(), folders, chosen));
                    }
                });
            }
            List<Path> entries = new ArrayList<>();
            try (var list = Files.list(dir)) {
                list.filter(p -> !p.getFileName().toString().startsWith("."))
                        .filter(p -> folders ? Files.isDirectory(p) : true)
                        .sorted((a, b) -> {
                            boolean da = Files.isDirectory(a), db = Files.isDirectory(b);
                            if (da != db) return da ? -1 : 1;
                            return a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
                        })
                        .limit(400)
                        .forEach(entries::add);
            } catch (IOException e) {
                r.add(new Info("Can't look in here: " + e.getMessage()));
            }
            for (Path p : entries) {
                boolean isDir = Files.isDirectory(p) && !p.getFileName().toString().endsWith(".app");
                String name = p.getFileName().toString() + (isDir ? "/" : "");
                r.add(new Row(name, null) {
                    @Override
                    String value() {
                        return isDir ? "›" : null;
                    }

                    @Override
                    void activate() {
                        Sfx.select();
                        if (isDir) replacePage(browser(title, p, folders, chosen));
                        else {
                            chosen.accept(p);
                            say("Chose " + p.getFileName());
                            while (!stack.isEmpty() && page.title().equals(title)) pop();
                        }
                    }
                });
            }
            if (entries.isEmpty()) r.add(new Info(folders ? "No folders in here." : "Nothing in here."));
            return r;
        });
    }

    /** Swaps the page on top (going into another folder) without stacking it. */
    private void replacePage(Page p) {
        page = p;
        reload(true);
    }

    /** Swaps the first word of a command (the program) for a chosen file, keeping the arguments. */
    static String replaceProgram(String command, File program) {
        String path = program.getAbsolutePath();
        if (path.endsWith(".app")) {
            String name = program.getName().replaceAll("\\.app$", "");
            return "open -W -a \"" + name + "\" --args {rom}";
        }
        String quoted = path.contains(" ") ? "\"" + path + "\"" : path;
        String trimmed = command.trim();
        String rest;
        if (trimmed.startsWith("\"")) {
            int end = trimmed.indexOf('"', 1);
            rest = end > 0 ? trimmed.substring(end + 1) : "";
        } else {
            int sp = trimmed.indexOf(' ');
            rest = sp > 0 ? trimmed.substring(sp) : " {rom}";
        }
        if (trimmed.startsWith("open -W -a")) rest = " {rom}";
        return quoted + rest;
    }

    private static String buttonLabel(PadButton b) {
        return switch (b) {
            case PLUS -> "+ (Start)";
            case MINUS -> "− (Select)";
            case HOME -> "HOME";
            case UP -> "D-pad up";
            case DOWN -> "D-pad down";
            case LEFT -> "D-pad left";
            case RIGHT -> "D-pad right";
            case LS_UP -> "Left stick up";
            case LS_DOWN -> "Left stick down";
            case LS_LEFT -> "Left stick left";
            case LS_RIGHT -> "Left stick right";
            case RS_UP -> "Right stick up";
            case RS_DOWN -> "Right stick down";
            case RS_LEFT -> "Right stick left";
            case RS_RIGHT -> "Right stick right";
            case L3 -> "L3 (press the left stick)";
            case R3 -> "R3 (press the right stick)";
            case BUZZ_RED -> "Buzz! red";
            case BUZZ_BLUE -> "Buzz! blue";
            case BUZZ_ORANGE -> "Buzz! orange";
            case BUZZ_GREEN -> "Buzz! green";
            case BUZZ_YELLOW -> "Buzz! yellow";
            default -> b.name();
        };
    }

    // ---- typing -----------------------------------------------------------------------------------

    private void edit(String title, String text, boolean secret, Consumer<String> done) {
        editor = new Editor(title, text == null ? "" : text, done);
    }

    /**
     * The on-screen keyboard: steered like the menu (A types the key, B deletes, L / R move the
     * cursor, + is done), or typed into with a real keyboard (Enter: done, Esc: cancel, Ctrl+V: paste).
     */
    private final class Editor {
        final String title;
        final StringBuilder text;
        final Consumer<String> done;
        int caret;
        int row = 1, col = 0;
        boolean shift, symbols;
        final long openedAt = System.currentTimeMillis();
        List<List<Rectangle2D>> keyRects = new ArrayList<>();

        static final String[] LETTERS = {"1234567890", "qwertyuiop", "asdfghjkl-", "zxcvbnm._/"};
        static final String[] SYMBOLS = {"!@#$%^&*()", "{}[]<>=+~`", "\"':;,?|\\_-", "./@#&%+=*$"};
        static final String[] SPECIAL = {"Shift", "#+=", "Space", "⌫", "◀", "▶", "Cancel", "Done"};
        static final float[] SPECIAL_W = {1.2f, 1.1f, 2.6f, 1, 0.8f, 0.8f, 1.2f, 1.3f};

        Editor(String title, String text, Consumer<String> done) {
            this.title = title;
            this.text = new StringBuilder(text);
            this.done = done;
            this.caret = text.length();
        }

        String[] grid() {
            return symbols ? SYMBOLS : LETTERS;
        }

        int rowLength(int r) {
            return r < 4 ? 10 : SPECIAL.length;
        }

        void navigate(int dx, int dy) {
            if (dy != 0) {
                int r = row + dy;
                if (r < 0 || r > 4) {
                    Sfx.bump();
                    return;
                }
                // the key nearest above / below
                double cx = keyRects.isEmpty() ? 0 : keyRects.get(row).get(Math.min(col, keyRects.get(row).size() - 1)).getCenterX();
                int best = 0;
                double bestD = Double.MAX_VALUE;
                if (!keyRects.isEmpty()) {
                    List<Rectangle2D> target = keyRects.get(r);
                    for (int i = 0; i < target.size(); i++) {
                        double d = Math.abs(target.get(i).getCenterX() - cx);
                        if (d < bestD) {
                            bestD = d;
                            best = i;
                        }
                    }
                }
                row = r;
                col = best;
                Sfx.move();
            } else {
                int c = col + dx;
                if (c < 0 || c >= rowLength(row)) Sfx.bump();
                else {
                    col = c;
                    Sfx.move();
                }
            }
        }

        void press() {
            if (row < 4) {
                char c = grid()[row].charAt(col);
                insert(String.valueOf(shift ? Character.toUpperCase(c) : c));
                if (shift) shift = false;
                Sfx.move();
                return;
            }
            switch (SPECIAL[col]) {
                case "Shift" -> shift = !shift;
                case "#+=" -> symbols = !symbols;
                case "Space" -> insert(" ");
                case "⌫" -> backspace();
                case "◀" -> moveCaret(-1);
                case "▶" -> moveCaret(1);
                case "Cancel" -> cancel();
                case "Done" -> done();
                default -> { }
            }
            Sfx.move();
        }

        void insert(String s) {
            text.insert(caret, s);
            caret += s.length();
        }

        void backspace() {
            if (caret > 0) {
                text.deleteCharAt(caret - 1);
                caret--;
                Sfx.move();
            } else Sfx.bump();
        }

        void moveCaret(int d) {
            caret = Math.max(0, Math.min(text.length(), caret + d));
        }

        void done() {
            editor = null;
            Sfx.select();
            done.accept(text.toString());
            reload(false);
        }

        void cancel() {
            editor = null;
            Sfx.back();
        }

        void key(KeyEvent e) {
            switch (e.getKeyCode()) {
                case KeyEvent.VK_ENTER -> done();
                case KeyEvent.VK_ESCAPE -> cancel();
                case KeyEvent.VK_BACK_SPACE -> backspace();
                case KeyEvent.VK_DELETE -> {
                    if (caret < text.length()) text.deleteCharAt(caret);
                }
                case KeyEvent.VK_LEFT -> moveCaret(-1);
                case KeyEvent.VK_RIGHT -> moveCaret(1);
                case KeyEvent.VK_HOME -> caret = 0;
                case KeyEvent.VK_END -> caret = text.length();
                case KeyEvent.VK_V -> {
                    if (e.isControlDown() || e.isMetaDown()) paste();
                }
                default -> { }
            }
        }

        void typed(char c) {
            if (c >= 32 && c != 127 && !Character.isISOControl(c)) insert(String.valueOf(c));
        }

        void paste() {
            try {
                Object v = java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().getData(java.awt.datatransfer.DataFlavor.stringFlavor);
                if (v instanceof String s) insert(s.replace("\n", " ").replace("\r", "").trim());
            } catch (Exception ignored) {
                // nothing to paste
            }
        }

        Rectangle2D box;                                   // the editor's card (a click outside cancels)

        void click(double x, double y) {
            if (box != null && !box.contains(x, y)) {
                cancel();
                return;
            }
            for (int r = 0; r < keyRects.size(); r++) {
                for (int c = 0; c < keyRects.get(r).size(); c++) {
                    if (keyRects.get(r).get(c).contains(x, y)) {
                        row = r;
                        col = c;
                        press();
                        return;
                    }
                }
            }
        }
    }

    // ---- animation --------------------------------------------------------------------------------

    private static final long OPEN_MS = 260, CLOSE_MS = 220, SLIDE_MS = 260;
    private boolean needsFrame = true;

    /** Advances the animations; false once closed (the menu then drops it). */
    boolean tick() {
        long now = System.currentTimeMillis();
        if (closing != 0 && now - closing > CLOSE_MS) {
            sv.onClosed().run();
            return false;
        }
        boolean moving = false;
        if (Math.abs(scrollGoal - scroll) > 0.5f) {
            scroll += (scrollGoal - scroll) * 0.3f;
            moving = true;
        } else scroll = scrollGoal;
        if (frameGoal != null) {
            for (int i = 0; i < 4; i++) {
                float d = frameGoal[i] - frame[i];
                if (Math.abs(d) > 0.4f) {
                    frame[i] += d * 0.35f;
                    moving = true;
                } else frame[i] = frameGoal[i];
            }
        }
        for (Row r : rows) {
            if (!(r instanceof Toggle t)) continue;
            float goal = t.get.getAsBoolean() ? 1 : 0;
            float was = r.knob;
            r.knob = r.knob < 0 ? goal : Math.abs(goal - r.knob) < 0.01f ? goal : r.knob + (goal - r.knob) * 0.35f;
            moving |= r.knob != was;
        }
        boolean caretBlink = editor != null && (now / 500) != lastBlink;
        lastBlink = now / 500;
        needsFrame = moving || closing != 0 || now - opened < OPEN_MS + 40 || now - changed < SLIDE_MS + 40
                || caretBlink || note != null && now - noteAt > 3900 && now - noteAt < 4250 || stale
                || mascotOn() && mascot.needsFrame();
        stale = false;
        return true;
    }

    private long lastBlink;
    private boolean stale = true;

    boolean needsFrame() {
        return needsFrame;
    }

    /** Settings changed from outside (a phone typed a sign-in): show it, and the rows again. */
    void reloadFromOutside(String message) {
        say(message);
        reload(false);
        stale = true;
    }

    /** Something changed from outside (input): draw again. */
    void touch() {
        stale = true;
    }

    boolean covers() {
        return closing == 0 && System.currentTimeMillis() - opened > OPEN_MS;
    }

    // ---- painting ---------------------------------------------------------------------------------

    private Rectangle2D closeRect, backRect;
    private final Rectangle2D[] categoryRects = new Rectangle2D[6];             // (the 6th: Developer)
    private BufferedImage backdropImg;
    private String backdropKey;

    void paint(Graphics2D g0, int w, int h) {
        Graphics2D g = (Graphics2D) g0.create();
        long now = System.currentTimeMillis();
        double open = ease((now - opened) / (double) OPEN_MS);
        double fade = closing != 0 ? 1 - ease((now - closing) / (double) CLOSE_MS) : open;
        g.setComposite(AlphaComposite.SrcOver.derive((float) Math.max(0, Math.min(1, fade))));
        g.drawImage(backdrop(g, w, h), 0, 0, null);
        float u = h / 100f;                                // one hundredth of the height
        float pad = w * 0.04f;

        // title bar
        g.setColor(MenuView.TEXT);
        g.setFont(MenuView.font(Font.BOLD, u * 4.6f));
        float titleY = u * 9;
        String title = achievementsOnly ? "Achievements" : "Settings";
        g.drawString(title, pad, titleY);
        float tx = pad + g.getFontMetrics().stringWidth(title);
        if (!stack.isEmpty() || page != null) {
            g.setColor(MenuView.TEXT_DIM);
            g.setFont(MenuView.font(Font.PLAIN, u * 3));
            String crumb = achievementsOnly ? "" : "  ›  " + categories.get(category);
            for (Page p : stack.subList(Math.min(1, stack.size()), stack.size())) crumb += "  ›  " + p.title();
            if (!stack.isEmpty() || achievementsOnly) crumb += "  ›  " + page.title();
            fit(g, crumb, Font.PLAIN, u * 3, w - tx - pad - u * 10);
            g.drawString(crumb, tx, titleY);
        }
        // close button
        float cs = u * 6;
        closeRect = new Rectangle2D.Float(w - pad - cs, titleY - cs * 0.78f, cs, cs);
        g.setColor(MenuView.dark ? new Color(255, 255, 255, 24) : new Color(0, 0, 0, 14));
        g.fill(new Ellipse2D.Double(closeRect.getX(), closeRect.getY(), cs, cs));
        g.setColor(MenuView.TEXT);
        g.setStroke(new BasicStroke(Math.max(2, u * 0.35f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        float m = cs * 0.33f;
        g.draw(new java.awt.geom.Line2D.Double(closeRect.getX() + m, closeRect.getY() + m, closeRect.getMaxX() - m, closeRect.getMaxY() - m));
        g.draw(new java.awt.geom.Line2D.Double(closeRect.getMaxX() - m, closeRect.getY() + m, closeRect.getX() + m, closeRect.getMaxY() - m));

        // sidebar
        float sideW = achievementsOnly ? 0 : Math.max(w * 0.22f, u * 30), top = u * 14, bottom = h - u * 11;
        float itemH = u * 7.2f;
        for (int i = 0; !achievementsOnly && i < categories.size(); i++) {
            float y = top + i * (itemH + u * 1.2f);
            Rectangle2D r = new Rectangle2D.Float(pad, y, sideW - u * 2, itemH);
            categoryRects[i] = r;
            boolean on = i == category;
            if (on) {
                g.setColor(inSidebar ? MenuView.ACCENT : mix(MenuView.CARD, MenuView.ACCENT, 0.18f));
                g.fill(new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), itemH, itemH));
            }
            g.setColor(on && inSidebar ? Color.WHITE : on ? MenuView.TEXT : MenuView.TEXT_DIM);
            g.setFont(MenuView.font(on ? Font.BOLD : Font.PLAIN, u * 3.1f));
            fit(g, categories.get(i), on ? Font.BOLD : Font.PLAIN, u * 3.1f, (float) r.getWidth() - itemH * 0.8f);
            g.drawString(categories.get(i), (float) r.getX() + itemH * 0.45f, (float) r.getCenterY() + u * 1.1f);
        }

        // WII-UU, below the categories, with its bubble above it
        if (!achievementsOnly && mascotOn()) {
            float s = u * 3.6f;
            if (!inSidebar && frameSet) mascot.look(frame[0] + frame[2] / 2, frame[1] + frame[3] / 2);
            else {
                Rectangle2D cr = categoryRects[Math.min(category, categories.size() - 1)];
                if (cr != null) mascot.look((float) cr.getCenterX(), (float) cr.getCenterY());
            }
            mascot.paint(g, pad + s * 1.6f, bottom - u * 0.5f, s, true, sideW - u * 2);
        }

        // the page: a card with the rows, sliding in when it changes
        float cx = pad + (achievementsOnly ? 0 : sideW + u * 2), cw = w - cx - pad, cy = top, ch = bottom - top;
        double slide = 1 - ease((now - changed) / (double) SLIDE_MS);
        float shift = (float) (slide * slideDir * u * 6);
        g.setColor(MenuView.CARD);
        RoundRectangle2D card = new RoundRectangle2D.Float(cx, cy, cw, ch, u * 3, u * 3);
        g.fill(card);
        Shape clip = g.getClip();
        g.clip(card);
        Composite base = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver.derive((float) (((AlphaComposite) base).getAlpha() * (1 - slide * 0.6))));
        paintRows(g, cx, cy + shift, cw, ch, u, now);
        g.setComposite(base);
        g.setClip(clip);
        backRect = null;
        if (!stack.isEmpty()) backRect = new Rectangle2D.Float(cx, cy - u * 4.5f, cw * 0.3f, u * 4);

        // what the chosen setting does, or a passing message, and the buttons
        String foot = note != null && now - noteAt < 4000 ? note
                : editor == null && !inSidebar && !rows.isEmpty() && rows.get(focus).help != null ? rows.get(focus).help : null;
        float fy = h - u * 4.2f;
        g.setColor(note != null && now - noteAt < 4000 ? MenuView.ACCENT : MenuView.TEXT_DIM);
        if (foot != null) {
            // up to two lines, at a size that reads on a TV
            g.setFont(MenuView.font(Font.PLAIN, u * 2.5f));
            List<String> lines = wrap(g, foot, w - pad * 2 - u * 52);
            if (lines.size() > 2) {
                lines = new ArrayList<>(lines.subList(0, 2));
                lines.set(1, ellipsizeEnd(g, lines.get(1) + " …", w - pad * 2 - u * 52));
            }
            float ly = fy - (lines.size() - 1) * u * 3.1f;
            for (String line : lines) {
                g.drawString(line, pad, ly);
                ly += u * 3.1f;
            }
        }
        g.setColor(MenuView.TEXT_DIM);
        String hints = editor != null ? "A type   B delete   L/R move   + done"
                : capturing != null ? "Press the key   Esc cancel"
                : achievementsOnly ? "A choose   B back   L/R move"
                : "A choose   B back   ◀ ▶ change   L/R category";
        fit(g, hints, Font.PLAIN, u * 2.3f, u * 48);
        g.drawString(hints, w - pad - g.getFontMetrics().stringWidth(hints), fy);

        if (editor != null) paintEditor(g, w, h, u, now);
        if (networkPreview != null) networkPreview.paint(g, w, h);
        g.dispose();
    }

    private void paintRows(Graphics2D g, float x, float y, float w, float h, float u, long now) {
        float rowH = u * 7.4f, inset = u * 3;
        viewHeight = h;
        // lay out (info rows are as tall as their text)
        g.setFont(MenuView.font(Font.PLAIN, u * 2.6f));
        float[] tops = new float[rows.size()], heights = new float[rows.size()];
        List<List<String>> wrapped = new ArrayList<>();
        float yy = u * 2;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            List<String> lines = null;
            float rh;
            if (r.height() < 0) {
                lines = wrap(g, r.label, w - inset * 2);
                rh = lines.size() * u * 3.6f + u * 1.4f;
            } else rh = rowH * r.height();
            wrapped.add(lines);
            tops[i] = yy;
            heights[i] = rh;
            yy += rh + (r instanceof Header ? 0 : u * 0.6f);
        }
        contentHeight = yy + u * 2;
        // keep the chosen row in view
        if (!rows.isEmpty() && !inSidebar && System.currentTimeMillis() - wheelAt > 1500) {
            float ft = tops[focus], fb = ft + heights[focus];
            if (ft - scrollGoal < u * 4) scrollGoal = clampScroll(ft - u * 4);
            if (fb - scrollGoal > h - u * 4) scrollGoal = clampScroll(fb - h + u * 4);
        }
        scrollGoal = clampScroll(scrollGoal);
        leftArrowX.clear();
        Rectangle2D focused = null;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float ry = y + tops[i] - scroll, rh = heights[i];
            if (ry + rh < y - u || ry > y + h + u) {
                r.rect = null;
                continue;
            }
            r.rect = new Rectangle2D.Float(x + inset * 0.6f, ry, w - inset * 1.2f, rh);
            if (r instanceof Header) {
                g.setColor(MenuView.ACCENT);
                g.setFont(MenuView.font(Font.BOLD, u * 2.5f));
                g.drawString(r.label.toUpperCase(Locale.ROOT), x + inset, ry + rh * 0.75f);
                continue;
            }
            if (r instanceof Info) {
                g.setColor(MenuView.TEXT_DIM);
                g.setFont(MenuView.font(Font.PLAIN, u * 2.6f));
                float ly = ry + u * 3.2f;
                for (String line : wrapped.get(i)) {
                    g.drawString(line, x + inset, ly);
                    ly += u * 3.6f;
                }
                continue;
            }
            boolean on = i == focus && !inSidebar;
            if (on) focused = r.rect;
            g.setColor(MenuView.dark ? new Color(255, 255, 255, on ? 18 : 8) : new Color(0, 0, 0, on ? 12 : 5));
            g.fill(new RoundRectangle2D.Double(r.rect.getX(), r.rect.getY(), r.rect.getWidth(), r.rect.getHeight(), u * 2, u * 2));
            float mid = ry + rh / 2 + u * 1.05f;
            String value = r.value();
            // the right side: a switch, ‹ choice ›, a value, or ›
            float right = (float) r.rect.getMaxX() - inset * 0.8f;
            float valueLeft = right;
            if (r instanceof Toggle t) {
                float sh = rh * 0.42f, sw = sh * 1.9f, sx = right - sw, sy = ry + (rh - sh) / 2;
                float k = r.knob < 0 ? (t.get.getAsBoolean() ? 1 : 0) : r.knob;
                Color off = MenuView.dark ? new Color(90, 96, 104) : new Color(196, 202, 208);
                g.setColor(mix(off, MenuView.ACCENT, k));
                g.fill(new RoundRectangle2D.Float(sx, sy, sw, sh, sh, sh));
                g.setColor(Color.WHITE);
                float kd = sh * 0.8f;
                g.fill(new Ellipse2D.Float(sx + sh * 0.1f + k * (sw - kd - sh * 0.2f), sy + sh * 0.1f, kd, kd));
                valueLeft = sx;
            } else if (value != null) {
                boolean arrows = r instanceof Choice || r instanceof NumberRow || r instanceof KeyRow;
                g.setColor(arrows || r instanceof Text ? MenuView.TEXT : MenuView.TEXT_DIM);
                Font vf = MenuView.font(arrows ? Font.BOLD : Font.PLAIN, u * 2.7f);
                g.setFont(vf);
                float maxV = (float) r.rect.getWidth() * 0.55f;
                String shown = ellipsize(g, value, maxV);
                float vw = g.getFontMetrics().stringWidth(shown);
                if (arrows) {
                    g.setColor(on ? MenuView.ACCENT : MenuView.TEXT_DIM);
                    g.setFont(MenuView.font(Font.BOLD, u * 3));
                    g.drawString("›", right - u * 1.6f, mid);
                    float lx = right - u * 3.2f - vw - u * 2.6f;
                    g.drawString("‹", lx, mid);
                    leftArrowX.put(r, lx + u * 0.8f);
                    g.setColor(MenuView.TEXT);
                    g.setFont(vf);
                    g.drawString(shown, right - u * 3.2f - vw, mid);
                    valueLeft = lx;
                } else {
                    g.drawString(shown, right - vw - (r instanceof Link ? u * 3 : 0), mid);
                    valueLeft = right - vw;
                }
            }
            if (r instanceof Link) {
                g.setColor(on ? MenuView.ACCENT : MenuView.TEXT_DIM);
                g.setFont(MenuView.font(Font.BOLD, u * 3.2f));
                g.drawString("›", right - u * 1.4f, mid);
            }
            g.setColor(MenuView.TEXT);
            fit(g, r.label, Font.PLAIN, u * 2.9f, valueLeft - (float) r.rect.getX() - inset * 1.4f);
            g.drawString(r.label, (float) r.rect.getX() + inset * 0.6f, mid);
        }
        // the focus frame glides to the chosen row
        if (focused != null) {
            // kept in the page's own coordinates, so it scrolls along with the rows
            float[] goal = {(float) focused.getX(), (float) focused.getY() + scroll, (float) focused.getWidth(), (float) focused.getHeight()};
            if (!frameSet || now - changed < 30) {
                System.arraycopy(goal, 0, frame, 0, 4);
                frameSet = true;
            }
            frameGoal = goal;
            g.setColor(MenuView.ACCENT);
            g.setStroke(new BasicStroke(Math.max(2.5f, u * 0.45f)));
            g.draw(new RoundRectangle2D.Float(frame[0], frame[1] - scroll, frame[2], frame[3], u * 2, u * 2));
            g.setStroke(new BasicStroke(1));
        } else frameGoal = null;
        // the scroll bar
        if (contentHeight > h) {
            float barH = Math.max(u * 5, h * h / contentHeight), barY = y + (h - barH) * (scroll / (contentHeight - h));
            g.setColor(MenuView.dark ? new Color(255, 255, 255, 40) : new Color(0, 0, 0, 30));
            g.fill(new RoundRectangle2D.Float(x + w - u * 1.4f, barY, u * 0.7f, barH, u * 0.7f, u * 0.7f));
        }
    }

    private float clampScroll(float s) {
        return Math.max(0, Math.min(s, Math.max(0, contentHeight - viewHeight)));
    }

    private void paintEditor(Graphics2D g, int w, int h, float u, long now) {
        Editor e = editor;
        g.setColor(MenuView.dark ? new Color(0, 0, 0, 150) : new Color(0, 0, 0, 90));
        g.fillRect(0, 0, w, h);
        float bw = Math.min(w * 0.82f, u * 160), bx = (w - bw) / 2, by = h * 0.14f, bh = h * 0.74f;
        g.setColor(MenuView.CARD);
        g.fill(new RoundRectangle2D.Float(bx, by, bw, bh, u * 3, u * 3));
        e.box = new Rectangle2D.Float(bx, by, bw, bh);
        g.setColor(MenuView.TEXT);
        g.setFont(MenuView.font(Font.BOLD, u * 3.4f));
        g.drawString(e.title, bx + u * 4, by + u * 7);
        // the text field
        float fx = bx + u * 4, fw = bw - u * 8, fy = by + u * 10, fh = u * 8;
        g.setColor(MenuView.dark ? new Color(255, 255, 255, 16) : new Color(0, 0, 0, 8));
        g.fill(new RoundRectangle2D.Float(fx, fy, fw, fh, u * 2, u * 2));
        g.setColor(MenuView.ACCENT);
        g.setStroke(new BasicStroke(Math.max(2, u * 0.35f)));
        g.draw(new RoundRectangle2D.Float(fx, fy, fw, fh, u * 2, u * 2));
        g.setFont(MenuView.font(Font.PLAIN, u * 3.2f));
        FontMetrics fm = g.getFontMetrics();
        String s = e.text.toString();
        // scroll the text so the cursor is visible
        float inner = fw - u * 4;
        int from = 0;
        while (fm.stringWidth(s.substring(from, e.caret)) > inner && from < e.caret) from++;
        String visible = s.substring(from);
        while (fm.stringWidth(visible) > inner && visible.length() > e.caret - from) visible = visible.substring(0, visible.length() - 1);
        g.setColor(MenuView.TEXT);
        float textY = fy + fh / 2 + u * 1.1f;
        g.drawString(visible, fx + u * 2, textY);
        if ((now / 500) % 2 == 0) {
            float cxp = fx + u * 2 + fm.stringWidth(s.substring(from, e.caret));
            g.fillRect((int) cxp, (int) (fy + fh * 0.22f), Math.max(2, (int) (u * 0.3f)), (int) (fh * 0.56f));
        }
        // the keys
        float ky = fy + fh + u * 4, kh = u * 7.4f, gap = u * 1.1f;
        e.keyRects = new ArrayList<>();
        for (int r = 0; r < 5; r++) {
            List<Rectangle2D> rr = new ArrayList<>();
            if (r < 4) {
                String keys = e.grid()[r];
                float kw = (fw - gap * 9) / 10;
                for (int c = 0; c < 10; c++) rr.add(new Rectangle2D.Float(fx + c * (kw + gap), ky + r * (kh + gap), kw, kh));
                e.keyRects.add(rr);
                for (int c = 0; c < 10; c++) {
                    char ch = keys.charAt(c);
                    String label = String.valueOf(e.shift ? Character.toUpperCase(ch) : ch);
                    key(g, rr.get(c), label, e.row == r && e.col == c, u, false);
                }
            } else {
                float units = 0;
                for (float f : Editor.SPECIAL_W) units += f;
                float unit = (fw - gap * (Editor.SPECIAL.length - 1)) / units, xx = fx;
                for (int c = 0; c < Editor.SPECIAL.length; c++) {
                    float kw = unit * Editor.SPECIAL_W[c];
                    rr.add(new Rectangle2D.Float(xx, ky + r * (kh + gap), kw, kh));
                    xx += kw + gap;
                }
                e.keyRects.add(rr);
                for (int c = 0; c < Editor.SPECIAL.length; c++) {
                    String label = Editor.SPECIAL[c];
                    boolean lit = label.equals("Shift") && e.shift || label.equals("#+=") && e.symbols || label.equals("Done");
                    key(g, rr.get(c), label.equals("#+=") && e.symbols ? "abc" : label, e.row == 4 && e.col == c, u, lit);
                }
            }
        }
    }

    private void key(Graphics2D g, Rectangle2D r, String label, boolean focused, float u, boolean lit) {
        RoundRectangle2D shape = new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), u * 1.6, u * 1.6);
        g.setColor(lit ? MenuView.ACCENT : MenuView.dark ? new Color(255, 255, 255, 22) : new Color(0, 0, 0, 12));
        g.fill(shape);
        if (focused) {
            g.setColor(MenuView.ACCENT);
            g.setStroke(new BasicStroke(Math.max(2.5f, u * 0.5f)));
            g.draw(shape);
            g.setStroke(new BasicStroke(1));
        }
        g.setColor(lit ? Color.WHITE : MenuView.TEXT);
        g.setFont(MenuView.font(Font.BOLD, u * (label.length() > 2 ? 2.4f : 3.2f)));
        FontMetrics fm = g.getFontMetrics();
        g.drawString(label, (float) (r.getCenterX() - fm.stringWidth(label) / 2.0), (float) r.getCenterY() + fm.getAscent() * 0.36f);
    }

    private BufferedImage backdrop(Graphics2D g, int w, int h) {
        String k = w + "x" + h + MenuView.themeVersion + MenuView.dark;
        if (k.equals(backdropKey)) return backdropImg;
        java.awt.GraphicsConfiguration gc = g.getDeviceConfiguration();
        BufferedImage img = gc != null ? gc.createCompatibleImage(Math.max(1, w), Math.max(1, h))
                : new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_RGB);
        Graphics2D b = img.createGraphics();
        b.setPaint(new GradientPaint(0, 0, MenuView.bgTop(), 0, h, MenuView.bgBottom()));
        b.fillRect(0, 0, w, h);
        b.dispose();
        backdropImg = img;
        backdropKey = k;
        return img;
    }

    // ---- helpers ----------------------------------------------------------------------------------

    private static double ease(double t) {
        t = Math.max(0, Math.min(1, t));
        return 1 - Math.pow(1 - t, 3);
    }

    private static Color mix(Color a, Color b, float t) {
        t = Math.max(0, Math.min(1, t));
        return new Color((int) (a.getRed() + (b.getRed() - a.getRed()) * t), (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private static void fit(Graphics2D g, String s, int style, float size, float maxW) {
        Font f = MenuView.font(style, size);
        while (size > 9 && g.getFontMetrics(f).stringWidth(s) > maxW) f = MenuView.font(style, size *= 0.94f);
        g.setFont(f);
    }

    private static String ellipsize(Graphics2D g, String s, float maxW) {
        FontMetrics fm = g.getFontMetrics();
        if (fm.stringWidth(s) <= maxW) return s;
        // paths and commands: the end matters most
        String t = s;
        while (t.length() > 1 && fm.stringWidth("…" + t) > maxW) t = t.substring(1);
        return "…" + t;
    }

    private static String ellipsizeEnd(Graphics2D g, String s, float maxW) {
        FontMetrics fm = g.getFontMetrics();
        while (s.length() > 2 && fm.stringWidth(s) > maxW) s = s.substring(0, s.length() - 3) + "…";
        return s;
    }

    private static List<String> wrap(Graphics2D g, String text, float width) {
        List<String> lines = new ArrayList<>();
        FontMetrics fm = g.getFontMetrics();
        StringBuilder line = new StringBuilder();
        String lead = text.startsWith("    ") ? text.substring(0, text.length() - text.stripLeading().length()) : "";
        List<String> words = new ArrayList<>();
        for (String word : text.stripLeading().split(" ")) {
            // a word wider than the line (a long path): in pieces that fit
            while (fm.stringWidth(word) > width && word.length() > 1) {
                int n = word.length() - 1;
                while (n > 1 && fm.stringWidth(word.substring(0, n)) > width) n--;
                words.add(word.substring(0, n));
                word = word.substring(n);
            }
            words.add(word);
        }
        for (String word : words) {
            String test = line.length() == 0 ? lead + word : line + " " + word;
            if (fm.stringWidth(test) > width && line.length() > 0) {
                lines.add(line.toString());
                line = new StringBuilder(lead + word);
            } else {
                line = new StringBuilder(test);
            }
        }
        if (line.length() > 0 || lines.isEmpty()) lines.add(line.toString());
        return lines;
    }
}
