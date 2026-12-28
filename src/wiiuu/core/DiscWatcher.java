package wiiuu.core;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Linux: mounts a disc, read-only, when it is put into the drive while WII-UU runs. Desktops often do
 * that themselves, console sessions don't; Windows and macOS always do, so nothing runs there.
 *
 * <p>Whether a disc is in comes from udev's notes on the drive, which the kernel keeps up to date:
 * looking costs two small file reads and never wakes the drive.
 */
public final class DiscWatcher {
    /** What happened to a newly inserted disc (called on the watcher's thread). */
    public interface Listener {
        /** @param root where the disc is mounted; null if it couldn't be */
        void inserted(Path root);
    }

    interface Mounter {
        Path mount(String device) throws InterruptedException;
    }

    private static final long LOOK_MS = 2000;

    private final Path blocks, notes;
    private final Mounter mounter;
    private final BooleanSupplier busy;
    private final Listener listener;
    /** the disc last dealt with, by drive; gone when the drive is empty */
    private final Map<String, String> handled = new HashMap<>();
    /** seen once: a desktop gets one look's time to mount it by itself */
    private final Map<String, String> fresh = new HashMap<>();
    private final Set<String> atStart = new HashSet<>();
    private boolean started;

    DiscWatcher(Path blocks, Path notes, Mounter mounter, BooleanSupplier busy, Listener listener) {
        this.blocks = blocks;
        this.notes = notes;
        this.mounter = mounter;
        this.busy = busy;
        this.listener = listener;
    }

    /** @param busy while true (a game is running), a new disc is left alone until it isn't */
    public static void start(BooleanSupplier busy, Listener listener) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) return;
        DiscWatcher watcher = new DiscWatcher(Path.of("/sys/block"), Path.of("/run/udev/data"), DvdReader::mount, busy, listener);
        Thread t = new Thread(() -> {
            try {
                while (true) {
                    try {
                        watcher.look();
                    } catch (RuntimeException e) {
                        System.err.println("[disc] " + e);
                    }
                    Thread.sleep(LOOK_MS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "disc-watcher");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** One look at every optical drive. */
    void look() throws InterruptedException {
        boolean first = !started, waiting = busy.getAsBoolean();
        started = true;
        try (DirectoryStream<Path> drives = Files.newDirectoryStream(blocks, "sr*")) {
            for (Path drive : drives) {
                String name = drive.getFileName().toString(), disc = disc(drive);
                if (disc == null) {
                    handled.remove(name);
                    fresh.remove(name);
                    atStart.remove(name);
                    continue;
                }
                if (first) atStart.add(name);
                if (waiting || disc.equals(handled.get(name))) continue;
                if (!disc.equals(fresh.put(name, disc))) continue;
                handled.put(name, disc);                 // once per disc: unmounting it by hand is respected
                fresh.remove(name);
                Path root = mounter.mount("/dev/" + name);
                if (!atStart.remove(name)) listener.inserted(root);       // one that was already in needs no message
            }
        } catch (IOException e) {
            // no block devices to look at
        }
    }

    /** What identifies the disc in a drive; null without one that has files (empty, blank or music). */
    private String disc(Path drive) {
        try {
            String number = Files.readString(drive.resolve("dev")).strip();
            StringBuilder id = new StringBuilder();
            boolean media = false, files = false;
            for (String line : Files.readAllLines(notes.resolve("b" + number), java.nio.charset.StandardCharsets.ISO_8859_1)) {
                media |= line.equals("E:ID_CDROM_MEDIA=1");
                files |= line.equals("E:ID_FS_USAGE=filesystem");
                if (line.startsWith("E:ID_FS_UUID=") || line.startsWith("E:ID_FS_LABEL=")) id.append(line).append('\n');
            }
            return media && files ? id.toString() : null;
        } catch (IOException e) {
            return null;
        }
    }
}
