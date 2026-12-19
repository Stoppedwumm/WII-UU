package wiiuu.ui;

import java.awt.Point;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import javax.swing.SwingUtilities;

import wiiuu.core.Config;
import wiiuu.core.PluginStore;

/** Owns the YouTube browser and forwards menu actions without typing into other windows. */
final class YouTubeTvSession {
    enum Key { Left, Right, Up, Down, Enter, Escape }

    private final ArrayBlockingQueue<Key> keys = new ArrayBlockingQueue<>(16);
    private volatile boolean closing;

    void start(Config config, PluginStore.Entry entry, Point position, BiConsumer<YouTubeTvSession, String> finished) {
        Thread worker = new Thread(() -> {
            String problem = null;
            Process browser = null;
            try {
                browser = PluginStore.startYouTubeTv(config, entry, position.x, position.y);
                try (OutputStream remote = browser.getOutputStream()) {
                    while (!closing && browser.isAlive()) {
                        Key key = keys.poll(100, TimeUnit.MILLISECONDS);
                        if (key == null || closing) continue;
                        remote.write((key.name() + "\n").getBytes(StandardCharsets.US_ASCII));
                        remote.flush();
                    }
                }
                if (!closing && browser.waitFor() != 0) problem = browserError(config);
            } catch (IOException error) {
                if (!closing) {
                    problem = browser == null ? error.getMessage() : browserError(config);
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } finally {
                stop(browser);
                String result = problem;
                SwingUtilities.invokeLater(() -> finished.accept(this, result));
            }
        }, "youtube-tv");
        worker.setDaemon(true);
        worker.start();
    }

    void send(Key key) {
        if (!closing) keys.offer(key);
    }

    void close() {
        closing = true;
    }

    private static String browserError(Config config) {
        return "YouTube TV closed unexpectedly. See " + config.logDir().resolve("plugin-youtube-tv.log");
    }

    private static void stop(Process browser) {
        if (browser == null || !browser.isAlive()) return;
        try {
            // Closing stdin asks Electron to shut down normally so its profile can be saved.
            if (browser.waitFor(2, TimeUnit.SECONDS)) return;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
        browser.descendants().forEach(ProcessHandle::destroyForcibly);
        browser.destroyForcibly();
    }
}
