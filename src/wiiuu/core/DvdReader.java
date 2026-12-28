package wiiuu.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Read-only detection of mounted optical media and files launchable from it. */
public final class DvdReader {
    public enum Kind { DVD_VIDEO, VIDEO_FILE, GAME_DISC, ROM }
    public record Entry(Game game, Kind kind, String device) {}
    public record CuratedGame(Entry entry, Path cover, Path theme) {}
    public record Collection(String title, String author, String description, Path cover, Path theme,
                             Entry intro, List<CuratedGame> games) {}
    public record Scan(List<Entry> entries, List<Collection> collections, String status) {
        public Scan(List<Entry> entries, String status) { this(entries, List.of(), status); }
    }
    record Drive(Path root, String device) {}

    public static final GameSystem VIDEO = new GameSystem("dvd-video", "DVD Video", "DVD", "DVD",
            1996, 0x45598E, Set.of(), Set.of(), "the DVD player", "", "", "");
    private static final Set<String> VIDEOS = Set.of("mp4", "m4v", "mkv", "avi", "mov", "mpg", "mpeg", "webm", "vob", "ts");
    private static final Pattern BOOT2 = Pattern.compile("(?im)^\\h*BOOT2\\h*=\\h*cdrom0:");
    private static final Pattern BOOT = Pattern.compile("(?im)^\\h*BOOT\\h*=\\h*cdrom:");
    private static final LinkOption NO_LINKS = LinkOption.NOFOLLOW_LINKS;
    private static final int SECTOR = 2048;
    private static final String OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);

    private DvdReader() {}

    public static Scan scan() throws InterruptedException {
        List<Drive> drives;
        if (OS.startsWith("windows")) {
            drives = windowsDrives();
        } else if (OS.contains("mac")) {
            drives = macDrives();
        } else if (OS.contains("linux")) {
            drives = linuxDrives();
        } else {
            return new Scan(List.of(), "DVD Reader supports Windows, macOS and Linux.");
        }
        List<Entry> entries = new ArrayList<>();
        List<Collection> collections = new ArrayList<>();
        for (Drive drive : drives) {
            if (Thread.interrupted()) throw new InterruptedException();
            try {
                Collection collection = readCollection(drive.root());
                if (collection != null) collections.add(collection);
                else entries.addAll(readDisc(drive, !OS.contains("mac")));
            } catch (IOException | IllegalArgumentException ignored) {
                // A disc may have been removed while we were reading it.
            }
        }
        int count = entries.size() + collections.size();
        String status = drives.isEmpty() ? "Insert and mount a disc, then select Scan disc."
                : count == 0 ? "No playable video or supported games found on the disc."
                : count + (count == 1 ? " item" : " items") + " on disc";
        return new Scan(List.copyOf(entries), List.copyOf(collections), status);
    }

    static Collection readCollection(Path root) throws IOException {
        DiscManifest manifest = DiscManifest.read(root);
        if (manifest == null) return null;
        List<CuratedGame> games = new ArrayList<>();
        for (DiscManifest.Title row : manifest.games()) {
            var system = Systems.ALL.stream().filter(s -> s.id().equals(row.system())).findFirst().orElse(null);
            Path game = DiscManifest.localFile(root, row.file());
            if (system == null || game == null || !game.startsWith(root.resolve("ROMs"))
                    || !system.matches(game.getFileName().toString()) || !DiscManifest.tracksPresent(root, game)) continue;
            Game standard = Library.toGame(system, root, game);
            Game named = new Game(system, row.title().isBlank() ? standard.name() : row.title(), game, standard.covers());
            games.add(new CuratedGame(new Entry(named, Kind.ROM, null),
                    asset(root, row.cover(), DiscManifest.ART), asset(root, row.theme(), DiscManifest.AUDIO)));
        }
        Path intro = asset(root, manifest.intro(), DiscManifest.VIDEO);
        Entry cutscene = intro == null ? null : new Entry(new Game(VIDEO, manifest.title() + " intro", intro, List.of()), Kind.VIDEO_FILE, null);
        return new Collection(manifest.title(), manifest.author(), manifest.description(),
                asset(root, manifest.cover(), DiscManifest.ART), asset(root, manifest.theme(), DiscManifest.AUDIO),
                cutscene, List.copyOf(games));
    }

    private static Path asset(Path root, String relative, Set<String> formats) throws IOException {
        Path file = DiscManifest.localFile(root, relative);
        return file != null && formats.contains(DiscManifest.extension(file)) ? file : null;
    }

    static List<Entry> readDisc(Drive drive, boolean physicalPs2) throws IOException {
        Path root = drive.root();
        if (!Files.isDirectory(root, NO_LINKS)) return List.of();
        String label = root.getFileName() == null ? "" : root.getFileName().toString();
        List<Entry> entries = new ArrayList<>();
        Path video = child(root, "VIDEO_TS");
        if (video != null && Files.isDirectory(video, NO_LINKS)) {
            Path index = child(video, "VIDEO_TS.IFO");
            if (index != null && Files.isRegularFile(index, NO_LINKS))
                entries.add(new Entry(new Game(VIDEO, label.isEmpty() ? "DVD Video" : label, root, List.of()),
                        Kind.DVD_VIDEO, drive.device()));
        }
        Path config = child(root, "SYSTEM.CNF");
        if (physicalPs2 && config != null && Files.isRegularFile(config, NO_LINKS)
                && Files.size(config) <= 8192 && "ps2".equals(sonySystem(readText(config)))) {
            GameSystem ps2 = Systems.byId("ps2").orElseThrow();
            entries.add(new Entry(new Game(ps2, label.isEmpty() ? "PlayStation 2 disc" : label, root, List.of()),
                    Kind.GAME_DISC, drive.device()));
        }

        List<Entry> files = new ArrayList<>();
        Files.walkFileTree(root, Set.of(), 7, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                if (Thread.currentThread().isInterrupted()) return FileVisitResult.TERMINATE;
                if (dir.equals(root)) return FileVisitResult.CONTINUE;
                String name = lower(dir.getFileName().toString());
                return name.startsWith(".") || Set.of("video_ts", "audio_ts", "covers", "wiiuu-media").contains(name)
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (Thread.currentThread().isInterrupted()) return FileVisitResult.TERMINATE;
                String name = lower(file.getFileName().toString());
                if (!attributes.isRegularFile() || name.startsWith(".")) return FileVisitResult.CONTINUE;
                Path relative = root.relativize(file);
                String ext = extension(name);
                boolean romFolder = isRomFolder(relative.getName(0).toString()) && relative.getNameCount() > 1;
                try {
                    if (!romFolder && VIDEOS.contains(ext)) {
                        files.add(new Entry(Library.toGame(VIDEO, root, file), Kind.VIDEO_FILE, null));
                    } else if (romFolder || relative.getNameCount() == 1) {
                        GameSystem system = matchSystem(file, relative, romFolder);
                        if (system != null && DiscManifest.tracksPresent(root, file))
                            files.add(new Entry(Library.toGame(system, root, file), Kind.ROM, null));
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                    // Unreadable files and malformed images do not block other entries.
                }
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFileFailed(Path file, IOException error) {
                return Thread.currentThread().isInterrupted() ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
            }
        });
        files.sort(Comparator.comparing((Entry e) -> lower(e.game().system().name()))
                .thenComparing(e -> lower(e.game().name())).thenComparing(e -> e.game().path()));
        entries.addAll(files);
        return List.copyOf(entries);
    }

    private static GameSystem matchSystem(Path file, Path relative, boolean romFolder) throws IOException {
        String name = lower(file.getFileName().toString());
        List<GameSystem> candidates = Systems.ALL.stream().filter(system -> system.matches(name)).toList();
        if (candidates.isEmpty()) return null;
        if (romFolder && relative.getNameCount() > 2) {
            String folder = lower(relative.getName(1).toString());
            for (GameSystem system : candidates) {
                if (folder.equals(system.id())) return system;
            }
        }
        if (candidates.size() == 1) return candidates.get(0);
        String ext = extension(name);
        String id = null;
        if (ext.equals("iso")) {
            id = imageSystem(file);
        } else if (name.equals("eboot.bin")) {
            for (Path directory : relative) {
                if ("PS3_GAME".equalsIgnoreCase(directory.toString())) id = "ps3";
            }
        }
        String detected = id;
        return candidates.stream().filter(system -> system.id().equals(detected)).findFirst().orElse(null);
    }

    private static String imageSystem(Path file) throws IOException {
        try (SeekableByteChannel image = Files.newByteChannel(file)) {
            ByteBuffer header = readAt(image, 0, 32);
            if (header.getInt(0x18) == 0x5d1c9ea3) return "wii";
            if (header.getInt(0x1c) == 0xc2339f3d) return "gc";
            // Look at the ISO 9660 root for PSP_GAME or the Sony boot configuration.
            ByteBuffer pvd = readAt(image, 16L * SECTOR, SECTOR).order(ByteOrder.LITTLE_ENDIAN);
            if (pvd.get(0) != 1 || !ascii(pvd, 1, 5).equals("CD001")) return null;
            long extent = Integer.toUnsignedLong(pvd.getInt(158));
            long size = Integer.toUnsignedLong(pvd.getInt(166));
            ByteBuffer records = readAt(image, extent * SECTOR, (int) Math.min(64 * 1024, size)).order(ByteOrder.LITTLE_ENDIAN);
            String sony = null;
            for (int offset = 0; offset < records.limit();) {
                int length = Byte.toUnsignedInt(records.get(offset));
                if (length == 0) {
                    offset = (offset / SECTOR + 1) * SECTOR;
                    continue;
                }
                if (length < 34 || offset + length > records.limit()) break;
                int nameSize = Byte.toUnsignedInt(records.get(offset + 32));
                if (nameSize <= length - 33) {
                    String name = ascii(records, offset + 33, nameSize).split(";", 2)[0];
                    if (name.equalsIgnoreCase("PSP_GAME") && (records.get(offset + 25) & 2) != 0) return "psp";
                    if (name.equalsIgnoreCase("SYSTEM.CNF")) {
                        long start = Integer.toUnsignedLong(records.getInt(offset + 2));
                        long bytes = Integer.toUnsignedLong(records.getInt(offset + 10));
                        ByteBuffer config = readAt(image, start * SECTOR, (int) Math.min(8192, bytes));
                        sony = sonySystem(ascii(config, 0, config.limit()));
                    }
                }
                offset += length;
            }
            return sony;
        }
    }

    private static ByteBuffer readAt(SeekableByteChannel image, long offset, int size) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(size);
        image.position(offset);
        while (out.hasRemaining()) {
            if (image.read(out) < 0) throw new IOException("Incomplete disc image");
        }
        return out.flip();
    }

    private static String ascii(ByteBuffer bytes, int offset, int length) {
        return new String(bytes.array(), offset, length, StandardCharsets.US_ASCII);
    }

    private static String sonySystem(String config) {
        if (BOOT2.matcher(config).find()) return "ps2";
        return BOOT.matcher(config).find() ? "ps1" : null;
    }

    private static String readText(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(64 * 1024 + 1);
            if (bytes.length > 64 * 1024) throw new IOException("Disc metadata is too large");
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static Path child(Path parent, String name) throws IOException {
        try (var files = Files.list(parent)) {
            return files.filter(p -> name.equalsIgnoreCase(p.getFileName().toString())).findFirst().orElse(null);
        }
    }

    private static boolean isRomFolder(String name) {
        return name.equalsIgnoreCase("roms") || name.equalsIgnoreCase("rom");
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : lower(name.substring(dot + 1));
    }

    private static String lower(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    private static List<Drive> linuxDrives() throws InterruptedException {
        List<Drive> drives = new ArrayList<>();
        for (var disk : linuxOpticalDevices()) {
            // Some console sessions have no desktop automounter.
            Path root = disk.root() != null ? disk.root() : mount(disk.device());
            if (root != null) drives.add(new Drive(root, disk.device()));
        }
        return drives;
    }

    /** Linux: where the disc in this drive is mounted, after mounting it read-only if it wasn't; null if that failed. */
    static Path mount(String device) throws InterruptedException {
        Path root = mountPoint(device);
        if (root != null) return root;
        command("udisksctl", "mount", "--no-user-interaction", "-b", device, "-o", "ro");
        return mountPoint(device);                  // also when a desktop was faster
    }

    private static Path mountPoint(String device) throws InterruptedException {
        for (Drive drive : linuxOpticalDevices()) if (device.equals(drive.device()) && drive.root() != null) return drive.root();
        return null;
    }

    private static List<Drive> linuxOpticalDevices() throws InterruptedException {
        String json = command("lsblk", "--json", "--list", "--paths", "--output", "NAME,TYPE,MOUNTPOINT");
        try {
            List<Drive> drives = new ArrayList<>();
            for (Object item : MiniJson.array(MiniJson.object(MiniJson.parse(json)).get("blockdevices"))) {
                var row = MiniJson.object(item);
                String device = MiniJson.string(row.get("name"));
                String mount = MiniJson.string(row.get("mountpoint"));
                if ("rom".equals(row.get("type")) && device != null && device.startsWith("/dev/"))
                    drives.add(new Drive(mount == null ? null : Path.of(mount), device));
            }
            return drives;
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    private static List<Drive> macDrives() throws InterruptedException {
        var devices = Pattern.compile("\\bName:\\s+(/dev/disk[0-9]+(?:s[0-9]+)?)\\b")
                .matcher(command("/usr/bin/drutil", "status"));
        var mountPoint = Pattern.compile("(?m)^ *Mount Point: +(/Volumes/[^\\r\\n]+)");
        List<Drive> drives = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        while (devices.find()) {
            String device = devices.group(1);
            if (!seen.add(device)) continue;
            var mount = mountPoint.matcher(command("/usr/sbin/diskutil", "info", device));
            if (mount.find()) drives.add(new Drive(Path.of(mount.group(1)), device));
        }
        return drives;
    }

    private static List<Drive> windowsDrives() throws InterruptedException {
        String letters = command("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "(Get-CimInstance Win32_CDROMDrive -Filter 'MediaLoaded = TRUE').Drive");
        return letters.lines().map(String::strip).filter(line -> line.matches("[A-Za-z]:"))
                .map(letter -> new Drive(Path.of(letter + "\\"), letter)).toList();
    }

    private static String command(String... args) throws InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("LC_ALL", "C");
        try {
            Process process = builder.start();
            try (var stdout = process.getInputStream()) {
                if (process.waitFor(12, TimeUnit.SECONDS) && process.exitValue() == 0)
                    return new String(stdout.readNBytes(128 * 1024), StandardCharsets.UTF_8);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        } catch (IOException ignored) {
            // System tool or disc unavailable.
        }
        return "";
    }

    static List<String> videoCommand(Entry entry) throws Launcher.LaunchException {
        Game game = entry.game();
        boolean dvd = entry.kind() == Kind.DVD_VIDEO;
        String vlc = OpenBased.find("vlc", "/Applications/VLC.app/Contents/MacOS/VLC",
                "C:\\Program Files\\VideoLAN\\VLC\\vlc.exe", "C:\\Program Files (x86)\\VideoLAN\\VLC\\vlc.exe");
        if (dvd && vlc != null)
            return List.of(vlc, "--no-one-instance", "--fullscreen", "--play-and-exit", "dvd://" + entry.device());
        String mpv = OpenBased.find("mpv", "/opt/homebrew/bin/mpv", "/usr/local/bin/mpv",
                "/Applications/mpv.app/Contents/MacOS/mpv", "C:\\Program Files\\mpv\\mpv.exe");
        if (mpv != null) {
            if (dvd) return List.of(mpv, "--fs", "--dvd-device=" + game.path(), "dvd://");
            return List.of(mpv, "--fs", "--", game.path().toString());
        }
        if (vlc != null) return List.of(vlc, "--no-one-instance", "--fullscreen", "--play-and-exit", game.path().toString());
        String ffplay = dvd ? null : OpenBased.find("ffplay");
        if (ffplay != null) return List.of(ffplay, "-fs", "-autoexit", game.path().toString());
        throw new Launcher.LaunchException("Install VLC or mpv to play videos from DVD Reader.");
    }
}
