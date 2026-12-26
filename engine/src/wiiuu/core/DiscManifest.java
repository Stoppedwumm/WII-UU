package wiiuu.core;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

/** Portable layout shared by Disc Creator and DVD Reader. All asset paths are disc-relative. */
public record DiscManifest(String title, String author, String description, String intro, String theme, String cover,
                           List<Title> games) {
    public record Title(String system, String file, String title, String cover, String theme) {}

    public static final String NAME = "WIIUU-DISC.properties";
    public static final String MEDIA = "WIIUU-MEDIA";
    public static final int MAX_GAMES = 512;
    private static final int MAX_BYTES = 256 * 1024;
    public static final Set<String> VIDEO = Set.of("mp4", "m4v", "mkv", "mov", "webm", "avi", "mpeg", "mpg");
    public static final Set<String> AUDIO = Set.of("mp3", "wav", "flac", "ogg", "opus", "aac", "m4a", "mid", "midi");
    public static final Set<String> ART = Set.of("png", "jpg", "jpeg");
    private static final Set<String> DESCRIPTORS = Set.of("cue", "gdi", "m3u", "ccd");
    private static final Pattern CUE_FILE = Pattern.compile("(?i)^\\s*FILE\\s+(?:\"([^\"]+)\"|(\\S+))\\s+\\S+\\s*$");
    private static final Pattern GDI_TRACK = Pattern.compile("^\\d+\\s+\\d+\\s+\\d+\\s+\\d+\\s+(?:\"([^\"]+)\"|(\\S+))\\s+\\d+$");

    public static DiscManifest read(Path root) throws IOException {
        Path file = localFile(root, NAME);
        if (file == null) return null;
        Properties p = new Properties();
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Disc manifest is too large");
            p.load(new StringReader(new String(bytes, StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            throw new IOException("Disc manifest contains invalid text", e);
        }
        if (!"1".equals(p.getProperty("format"))) throw new IOException("Unsupported WII-UU disc format");
        int count;
        try {
            count = Integer.parseInt(p.getProperty("games", ""));
        } catch (NumberFormatException e) {
            throw new IOException("Invalid number of games", e);
        }
        if (count < 1 || count > MAX_GAMES) throw new IOException("Invalid number of games");
        List<Title> games = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String prefix = "game." + i + ".";
            games.add(new Title(field(p, prefix + "system", 24), field(p, prefix + "file", 1024),
                    field(p, prefix + "title", 160), field(p, prefix + "cover", 1024), field(p, prefix + "theme", 1024)));
        }
        String title = field(p, "title", 120);
        if (title.isBlank()) throw new IOException("Collection title is missing");
        return new DiscManifest(title, field(p, "author", 120), field(p, "description", 2500),
                field(p, "intro", 1024), field(p, "theme", 1024), field(p, "cover", 1024), List.copyOf(games));
    }

    public void write(Path root) throws IOException {
        Properties p = new Properties();
        p.setProperty("format", "1");
        p.setProperty("title", title);
        p.setProperty("author", author);
        p.setProperty("description", description);
        p.setProperty("intro", intro);
        p.setProperty("theme", theme);
        p.setProperty("cover", cover);
        p.setProperty("games", Integer.toString(games.size()));
        for (int i = 0; i < games.size(); i++) {
            Title game = games.get(i);
            String prefix = "game." + i + ".";
            p.setProperty(prefix + "system", game.system);
            p.setProperty(prefix + "file", game.file);
            p.setProperty(prefix + "title", game.title);
            p.setProperty(prefix + "cover", game.cover);
            p.setProperty(prefix + "theme", game.theme);
        }
        Path file = root.resolve(NAME);
        try (var writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            p.store(writer, "WII-UU game collection");
        }
        if (Files.size(file) > MAX_BYTES) throw new IOException("Disc manifest is too large");
        read(root);
    }

    private static String field(Properties p, String key, int limit) throws IOException {
        String value = p.getProperty(key, "").strip();
        if (value.length() > limit) throw new IOException("Disc field is too long: " + key);
        return value;
    }

    public static Path localFile(Path root, String relative) throws IOException {
        if (relative.isBlank() || relative.contains(":") || relative.contains("\\") || relative.indexOf(0) >= 0) return null;
        Path offset;
        try {
            offset = Path.of(relative);
        } catch (InvalidPathException e) {
            return null;
        }
        if (offset.isAbsolute()) return null;
        for (Path component : offset) {
            if ("..".equals(component.toString()) || ".".equals(component.toString())) return null;
        }
        Path file = root.resolve(offset);
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.toRealPath().startsWith(root.toRealPath())
                ? file : null;
    }

    public static String extension(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** Checks that a track descriptor can be used with the files in this disc layout. */
    public static boolean tracksPresent(Path root, Path descriptor) throws IOException {
        String extension = extension(descriptor);
        if (!DESCRIPTORS.contains(extension)) return true;
        if (extension.equals("ccd")) {
            String name = descriptor.getFileName().toString();
            return onDisc(root, descriptor.resolveSibling(name.substring(0, name.length() - 4) + ".img"));
        }
        List<String> lines;
        try (var input = Files.newInputStream(descriptor)) {
            byte[] bytes = input.readNBytes(64 * 1024 + 1);
            if (bytes.length > 64 * 1024) return false;
            lines = new String(bytes, StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
        }
        if (extension.equals("gdi")) {
            if (lines.isEmpty() || !lines.get(0).matches("[0-9]+")) return false;
            lines = lines.subList(1, lines.size());
        }
        boolean hasTrack = false;
        for (String line : lines) {
            String filename = line;
            if (!extension.equals("m3u")) {
                if (extension.equals("cue") && !line.toUpperCase(Locale.ROOT).startsWith("FILE")) continue;
                var match = (extension.equals("cue") ? CUE_FILE : GDI_TRACK).matcher(line);
                if (!match.matches()) return false;
                filename = match.group(1) == null ? match.group(2) : match.group(1);
            }
            if (filename.contains(":")) return false;
            Path file = descriptor.resolveSibling(filename.replace('\\', '/')).normalize();
            if (!onDisc(root, file)) return false;
            if (extension.equals("m3u") && (extension(file).equals("m3u") || !tracksPresent(root, file))) return false;
            hasTrack = true;
        }
        return hasTrack;
    }

    private static boolean onDisc(Path root, Path file) throws IOException {
        return file.startsWith(root) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                && file.toRealPath().startsWith(root.toRealPath());
    }
}
