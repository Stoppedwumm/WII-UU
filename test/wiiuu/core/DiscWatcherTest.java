package wiiuu.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Inserted discs are mounted once, after a moment, and not under a running game. */
public final class DiscWatcherTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("wiiuu-disc-watcher-");
        Path blocks = Files.createDirectories(root.resolve("block")), notes = Files.createDirectories(root.resolve("udev"));
        Files.writeString(Files.createDirectory(blocks.resolve("sr0")).resolve("dev"), "11:0\n");
        Files.writeString(Files.createDirectory(blocks.resolve("sda")).resolve("dev"), "8:0\n");
        Path drive = notes.resolve("b11:0");
        Files.writeString(notes.resolve("b8:0"), disc("HARD DISK"));
        List<String> mounted = new ArrayList<>(), told = new ArrayList<>();
        boolean[] busy = {false};
        Path[] result = {Path.of("/media/GAMES")};
        DiscWatcher watcher = new DiscWatcher(blocks, notes, device -> {
            mounted.add(device);
            return result[0];
        }, () -> busy[0], at -> told.add(String.valueOf(at)));

        Files.writeString(drive, "E:ID_CDROM=1\n");
        look(watcher, 2);
        check(mounted.isEmpty(), "an empty drive is left alone");
        Files.writeString(drive, disc("GAMES"));
        look(watcher, 1);
        check(mounted.isEmpty(), "the desktop gets a moment to mount it first");
        look(watcher, 5);
        check(mounted.equals(List.of("/dev/sr0")) && told.equals(List.of("/media/GAMES")), "mounted and told once: " + mounted + told);

        Files.writeString(drive, "E:ID_CDROM=1\n");
        look(watcher, 1);
        Files.writeString(drive, disc("GAMES"));
        look(watcher, 2);
        check(mounted.size() == 2, "the same disc put in again");
        Files.writeString(drive, disc("MOVIE"));
        look(watcher, 2);
        check(mounted.size() == 3, "a quick swap to another disc");

        busy[0] = true;
        Files.writeString(drive, disc("DISC 2"));
        look(watcher, 3);
        check(mounted.size() == 3, "a disc swapped during a game waits");
        busy[0] = false;
        result[0] = null;
        look(watcher, 3);
        check(mounted.size() == 4 && told.get(3).equals("null"), "mounted after the game; a failure is reported once");

        Files.writeString(drive, "E:ID_CDROM_MEDIA=1\nE:ID_CDROM_MEDIA_TRACK_COUNT_AUDIO=12\n");
        look(watcher, 3);
        check(mounted.size() == 4, "a music CD has nothing to mount");

        Files.writeString(drive, disc("GAMES"));
        DiscWatcher later = new DiscWatcher(blocks, notes, device -> {
            mounted.add(device);
            return Path.of("/media/GAMES");
        }, () -> false, at -> told.add(String.valueOf(at)));
        look(later, 3);
        check(mounted.size() == 5 && told.size() == 4, "a disc already in at the start is mounted quietly");
        System.out.println("DiscWatcherTest passed");
    }

    private static String disc(String label) {
        return "S:disk/by-label/x\nE:ID_CDROM=1\nE:ID_CDROM_MEDIA=1\nE:ID_FS_LABEL=" + label + "\nE:ID_FS_USAGE=filesystem\n";
    }

    private static void look(DiscWatcher watcher, int times) throws InterruptedException {
        for (int i = 0; i < times; i++) watcher.look();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
