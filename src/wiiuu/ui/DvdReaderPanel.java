package wiiuu.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import javax.swing.SwingUtilities;

import wiiuu.core.DvdReader;
import wiiuu.core.NativePluginSession.Button;
import wiiuu.core.NativePluginSession.Entry;
import wiiuu.core.NativePluginSession.View;

/** Adapts a disc scan to the same controller-friendly panels used by the plugin store. */
final class DvdReaderPanel implements AutoCloseable {
    private final NativePluginScreen screen;
    private final Function<DvdReader.Entry, String> launch;
    private final Runnable exit;
    private List<DvdReader.Entry> entries = List.of();
    private Thread scanner;
    private boolean closed;

    DvdReaderPanel(Runnable repaint, Runnable exit, Function<DvdReader.Entry, String> launch) {
        this.exit = exit;
        this.launch = launch;
        screen = new NativePluginScreen("DVD Reader", repaint, exit, this::select);
    }

    NativePluginScreen screen() {
        return screen;
    }

    void scan() {
        if (closed || scanner != null) return;
        entries = List.of();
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

    private void showScan(DvdReader.Scan scan) {
        if (closed) return;
        scanner = null;
        entries = scan.entries();
        if (entries.size() == 1 && autoplay(entries.get(0))) {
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
        String problem = launch.apply(entry);
        if (problem == null) exit.run();
        else render(problem);
    }

    private void select(String id) {
        if (closed) return;
        if ("scan".equals(id)) scan();
        else play(entries.get(Integer.parseInt(id)));
    }

    private void render(String status) {
        List<Entry> panels = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            DvdReader.Entry entry = entries.get(i);
            String id = Integer.toString(i);
            String button = switch (entry.kind()) {
                case DVD_VIDEO -> "Play DVD";
                case VIDEO_FILE -> "Play video";
                case GAME_DISC, ROM -> "Play " + entry.game().system().shortName();
            };
            panels.add(new Entry(id, entry.game().name(), "", List.of(new Button(id, button, false))));
        }
        panels.add(new Entry("scan", "Optical drive", "", List.of(new Button("scan", "Scan disc", scanner != null))));
        screen.accept(new View(scanner == null ? "dvd-results" : "dvd-scanning", "DVD Reader", true, status, List.copyOf(panels)));
    }

    @Override public void close() {
        closed = true;
        if (scanner != null) scanner.interrupt();
        screen.close();
    }
}
