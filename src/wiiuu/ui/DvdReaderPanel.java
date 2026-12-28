package wiiuu.ui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.swing.SwingUtilities;

import wiiuu.core.DvdReader;
import wiiuu.core.DiscTheme;
import wiiuu.core.Game;
import wiiuu.core.NativePluginSession.Button;
import wiiuu.core.NativePluginSession.Entry;
import wiiuu.core.NativePluginSession.View;

/** Adapts a disc scan to the same controller-friendly panels used by the plugin store. */
final class DvdReaderPanel implements AutoCloseable {
    private final NativePluginScreen screen;
    private final Function<DvdReader.Entry, String> launch;
    private final Runnable exit, stopPlayback;
    private final DiscTheme theme = new DiscTheme();
    private List<DvdReader.Entry> entries = List.of();
    private List<DvdReader.Collection> collections = List.of();
    private DvdReader.Collection collection;
    private Game playback;
    private boolean playingIntro;
    private String focusedId = "";
    private boolean showingInfo;
    private final Map<String, Runnable> commands = new HashMap<>();
    private final Map<String, Path> themes = new HashMap<>();
    private Thread scanner;
    private boolean closed;

    DvdReaderPanel(Runnable repaint, Runnable exit, Function<DvdReader.Entry, String> launch, Runnable stopPlayback) {
        this.exit = exit;
        this.launch = launch;
        this.stopPlayback = stopPlayback;
        screen = new NativePluginScreen("DVD Reader", repaint, this::back, this::select, this::focus);
    }

    NativePluginScreen screen() {
        return screen;
    }

    void scan() {
        if (closed || scanner != null) return;
        entries = List.of();
        collections = List.of();
        collection = null;
        theme.select(null);
        screen.clearArtwork();
        scanner = new Thread(() -> {
            try {
                DvdReader.Scan scan = DvdReader.scan();
                SwingUtilities.invokeLater(() -> showScan(scan));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                System.err.println("[dvd-reader] " + e);
                SwingUtilities.invokeLater(() -> showScan(new DvdReader.Scan(List.of(), "Could not read the disc. Insert it again and scan.")));
            }
        }, "dvd-reader-scan");
        scanner.setDaemon(true);
        render("Looking for discs...");
        scanner.start();
    }

    /** A disc was put in: reads it, unless another one is being used. */
    void discInserted() {
        if (playback == null && entries.isEmpty() && collections.isEmpty()) scan();
    }

    void showScan(DvdReader.Scan scan) {
        if (closed) return;
        scanner = null;
        entries = scan.entries();
        collections = scan.collections();
        if (entries.isEmpty() && collections.size() == 1) {
            open(collections.get(0));
        } else if (collections.isEmpty() && entries.size() == 1 && autoplay(entries.get(0))) {
            play(entries.get(0));
        } else {
            render(scan.status());
        }
    }

    private static boolean autoplay(DvdReader.Entry entry) {
        return entry.kind() == DvdReader.Kind.DVD_VIDEO || entry.kind() == DvdReader.Kind.VIDEO_FILE
                || entry.kind() == DvdReader.Kind.GAME_DISC;
    }

    private void play(DvdReader.Entry entry) {
        if (collection != null) playback = entry.game();
        theme.select(null);
        String problem = launch.apply(entry);
        if (problem == null) {
            if (collection == null) exit.run();
        } else {
            playback = null;
            if (collection == null) render(problem);
            else renderCollection(problem);
        }
    }

    private void open(DvdReader.Collection selected) {
        collection = selected;
        renderCollection(summary());
        if (selected.intro() != null) playIntro();
    }

    private String summary() {
        int count = collection.games().size();
        return (collection.author().isBlank() ? "" : collection.author() + " · ")
                + count + (count == 1 ? " game" : " games");
    }

    private void playIntro() {
        if (playback != null || collection.intro() == null) return;
        playback = collection.intro().game();
        playingIntro = true;
        theme.select(null);
        String problem = launch.apply(collection.intro());
        if (problem != null) {
            playback = null;
            playingIntro = false;
            renderCollection(problem);
        } else {
            screen.accept(new View("dvd-intro", collection.title(), true, "Playing the collection intro", List.of()));
        }
    }

    boolean playingFromCollection(Game game) {
        return playback != null && playback.equals(game);
    }

    void playbackEnded(Game game) {
        if (playingFromCollection(game)) {
            playback = null;
            if (playingIntro) {
                playingIntro = false;
                renderCollection(summary());
            } else focus(focusedId);
        }
    }

    private void showInfo() {
        showingInfo = true;
        String systems = collection.games().stream().map(row -> row.entry().game().system().name()).distinct()
                .collect(java.util.stream.Collectors.joining(", "));
        screen.showDetails(collection.title(), summary()
                + (systems.isBlank() ? "" : "\n" + systems)
                + (collection.description().isBlank() ? "" : "\n\n" + collection.description()));
    }

    void back() {
        if (playback != null) {
            stopPlayback.run();
        } else if (showingInfo) {
            showingInfo = false;
            renderCollection(summary());
        } else if (collection != null) {
            collection = null;
            render("Choose a disc or scan again.");
        } else {
            exit.run();
        }
    }

    private void focus(String id) {
        focusedId = id;
        Path selected = collection == null || playback != null ? null : themes.getOrDefault(id, collection.theme());
        theme.select(selected);
    }

    private void select(String id) {
        if (closed || playback != null) return;
        Runnable action = commands.get(id);
        if (action != null) action.run();
    }

    private void render(String status) {
        commands.clear();
        themes.clear();
        List<Entry> panels = new ArrayList<>();
        for (int i = 0; i < collections.size(); i++) {
            DvdReader.Collection selected = collections.get(i);
            String id = "collection-" + i;
            commands.put(id, () -> open(selected));
            panels.add(new Entry(id, selected.title(), artwork(selected.cover()), List.of(new Button(id, "Open collection", false))));
        }
        for (int i = 0; i < entries.size(); i++) {
            DvdReader.Entry entry = entries.get(i);
            String id = "entry-" + i;
            String button = switch (entry.kind()) {
                case DVD_VIDEO -> "Play DVD";
                case VIDEO_FILE -> "Play video";
                case GAME_DISC, ROM -> "Play " + entry.game().system().shortName();
            };
            commands.put(id, () -> play(entry));
            panels.add(new Entry(id, entry.game().name(), "", List.of(new Button(id, button, false))));
        }
        commands.put("scan", this::scan);
        panels.add(new Entry("scan", "Optical drive", "", List.of(new Button("scan", "Scan disc", scanner != null))));
        screen.accept(new View(scanner == null ? "dvd-results" : "dvd-scanning", "DVD Reader", true, status, List.copyOf(panels)));
    }

    private void renderCollection(String status) {
        commands.clear();
        themes.clear();
        List<Entry> panels = new ArrayList<>();
        List<Button> about = new ArrayList<>();
        about.add(new Button("info", "Disc info", false));
        commands.put("info", this::showInfo);
        if (collection.intro() != null) {
            about.add(new Button("intro", "Replay intro", false));
            commands.put("intro", this::playIntro);
        }
        panels.add(new Entry("about", collection.title(), artwork(collection.cover()), List.copyOf(about)));
        for (int i = 0; i < collection.games().size(); i++) {
            var game = collection.games().get(i);
            String id = "game-" + i;
            commands.put(id, () -> play(game.entry()));
            if (game.theme() != null) themes.put(id, game.theme());
            panels.add(new Entry(id, game.entry().game().name(), artwork(game.cover()),
                    List.of(new Button(id, "Play " + game.entry().game().system().shortName(), false))));
        }
        screen.accept(new View("dvd-collection", collection.title(), true, status, List.copyOf(panels)));
    }

    private static String artwork(Path path) {
        return path == null ? "" : path.toUri().toASCIIString();
    }

    @Override public void close() {
        closed = true;
        if (scanner != null) scanner.interrupt();
        theme.close();
        screen.close();
    }
}
