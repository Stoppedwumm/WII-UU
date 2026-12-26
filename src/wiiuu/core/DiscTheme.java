package wiiuu.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequencer;

/** Plays user-supplied selection themes without sharing resources with the main menu music. */
public final class DiscTheme implements AutoCloseable {
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "disc-theme");
        thread.setDaemon(true);
        return thread;
    });
    private ScheduledFuture<?> pending;
    private volatile Path selected;
    private Sequencer midi;
    private Process audio;

    public synchronized void select(Path path) {
        if (worker.isShutdown() || Objects.equals(selected, path)) return;
        selected = path;
        if (pending != null) pending.cancel(false);
        worker.execute(this::stop);
        if (path != null) pending = worker.schedule(() -> start(path), 180, TimeUnit.MILLISECONDS);
    }

    private void start(Path path) {
        if (!path.equals(selected) || !Files.isRegularFile(path)) return;
        try {
            switch (DiscManifest.extension(path)) {
                case "mid", "midi" -> {
                    if (Files.size(path) > 4 * 1024 * 1024) return;
                    var sequence = MidiSystem.getSequence(path.toFile());
                    midi = MidiSystem.getSequencer();
                    midi.open();
                    midi.setSequence(sequence);
                    midi.setLoopCount(Sequencer.LOOP_CONTINUOUSLY);
                    if (path.equals(selected)) midi.start();
                }
                default -> {
                    String mpv = OpenBased.find("mpv", "/opt/homebrew/bin/mpv", "/usr/local/bin/mpv",
                            "/Applications/mpv.app/Contents/MacOS/mpv", "C:\\Program Files\\mpv\\mpv.exe");
                    if (mpv != null && path.equals(selected)) {
                        audio = new ProcessBuilder(mpv, "--no-config", "--no-video", "--force-window=no",
                                "--no-terminal", "--loop-file=inf", "--", path.toString())
                                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[disc-theme] " + e.getMessage());
            stop();
        }
    }

    private void stop() {
        if (audio != null) {
            audio.destroy();
            audio = null;
        }
        if (midi != null) {
            midi.close();
            midi = null;
        }
    }

    @Override public synchronized void close() {
        if (worker.isShutdown()) return;
        selected = null;
        if (pending != null) pending.cancel(false);
        worker.execute(this::stop);
        worker.shutdown();
    }
}
