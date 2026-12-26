package wiiuu.disc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import wiiuu.core.DiscManifest;
import wiiuu.core.GameSystem;

final class DiscAuthor {
    record GameInput(GameSystem system, String title, Path rom, boolean includeFolder, Path cover, Path theme) {}
    record Project(String title, String author, String description, Path intro, Path theme, Path cover, List<GameInput> games) {}

    static final long DVD = 4_700_000_000L, DVD_DL = 8_500_000_000L;
    private static final String OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    static final boolean WINDOWS = OS.startsWith("windows"), MAC = OS.contains("mac"), LINUX = OS.contains("linux");

    private DiscAuthor() {}

    static void export(Project project, Path destination, boolean iso, long capacity, Consumer<String> status)
            throws IOException, InterruptedException {
        if (project.title().isBlank()) throw new IOException("Enter a collection title.");
        if (project.games().isEmpty() || project.games().size() > DiscManifest.MAX_GAMES)
            throw new IOException("Add between 1 and " + DiscManifest.MAX_GAMES + " games.");
        Path target = destination.toAbsolutePath().normalize();
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Choose a new destination.");
        Path temporary = Files.createTempDirectory(target.getParent(), ".wiiuu-disc-");
        try {
            Path tree = Files.createDirectory(temporary.resolve("disc"));
            List<DiscManifest.Title> rows = new ArrayList<>();
            for (int i = 0; i < project.games().size(); i++) {
                GameInput game = project.games().get(i);
                status.accept("Copying " + game.title());
                Path rom = game.rom().toAbsolutePath().normalize();
                if (!game.system().matches(rom.getFileName().toString()))
                    throw new IOException(rom.getFileName() + " does not match " + game.system().name());
                String prefix = "ROMs/" + game.system().id() + "/" + (i + 1);
                Path folder = tree.resolve(prefix);
                Path relative = rom.getFileName();
                if (game.includeFolder()) {
                    Path source = gameFolder(game.system(), rom);
                    relative = source.relativize(rom);
                    copyFolder(source, folder);
                } else copy(rom, folder.resolve(relative));
                Path staged = folder.resolve(relative);
                if (!Files.isRegularFile(staged) || !DiscManifest.tracksPresent(folder, staged))
                    throw new IOException("Missing game files for " + game.title() + ". Add the containing folder with its tracks.");
                String cover = asset(tree, game.cover(), "cover-" + (i + 1), DiscManifest.ART, 16 * 1024 * 1024);
                String theme = asset(tree, game.theme(), "theme-" + (i + 1), DiscManifest.AUDIO, Long.MAX_VALUE);
                rows.add(new DiscManifest.Title(game.system().id(), prefix + "/" + relative.toString().replace('\\', '/'),
                        game.title(), cover, theme));
            }
            String intro = asset(tree, project.intro(), "intro", DiscManifest.VIDEO, Long.MAX_VALUE);
            String theme = asset(tree, project.theme(), "theme", DiscManifest.AUDIO, Long.MAX_VALUE);
            String cover = asset(tree, project.cover(), "cover", DiscManifest.ART, 16 * 1024 * 1024);
            new DiscManifest(project.title(), project.author(), project.description(), intro, theme, cover, rows).write(tree);
            if (size(tree) > capacity) throw new IOException("This collection is larger than the selected DVD capacity.");
            if (iso) {
                status.accept("Writing ISO image");
                Path image = temporary.resolve("collection.iso");
                run(isoCommand(tree, image, volumeId(project.title())), status);
                if (!Files.isRegularFile(image) || Files.size(image) < 32 * 1024) throw new IOException("No ISO image was written.");
                if (Files.size(image) > capacity) throw new IOException("The ISO exceeds the selected DVD capacity.");
                Files.move(image, target);
            } else {
                Files.move(tree, target);
            }
        } finally {
            try (var paths = Files.walk(temporary)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static long size(Path tree) throws IOException {
        long bytes = 0;
        try (var paths = Files.walk(tree)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) bytes += Files.size(file);
        }
        return bytes;
    }

    private static void copyFolder(Path source, Path destination) throws IOException {
        Files.createDirectories(destination);
        if (destination.toRealPath().startsWith(source.toRealPath()))
            throw new IOException("Choose an export location outside the game folder.");
        try (var paths = Files.walk(source)) {
            for (Path path : paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).toList()) {
                Path relative = source.relativize(path);
                boolean hidden = false;
                for (Path part : relative) {
                    if (part.toString().startsWith(".")) hidden = true;
                }
                if (!hidden) {
                    for (Path part : relative) checkName(part);
                    copy(path, destination.resolve(relative));
                }
            }
        }
    }

    private static void copy(Path source, Path destination) throws IOException {
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) throw new IOException("File is unavailable: " + source);
        checkName(destination.getFileName());
        Files.createDirectories(destination.getParent());
        Files.copy(source, destination);
    }

    private static Path gameFolder(GameSystem system, Path rom) {
        Path folder = rom.getParent();
        if (folder.getFileName() == null || folder.getParent() == null) return folder;
        String name = folder.getFileName().toString();
        if (system.id().equals("wiiu") && name.equalsIgnoreCase("code")) return folder.getParent();
        if (system.id().equals("ps3") && name.equalsIgnoreCase("USRDIR")
                && folder.getParent().getFileName() != null && folder.getParent().getFileName().toString().equalsIgnoreCase("PS3_GAME"))
            return folder.getParent().getParent();
        return folder;
    }

    private static void checkName(Path component) throws IOException {
        String name = component.toString();
        if (name.length() > 64 || name.matches(".*[<>:\"\\\\|?*].*") || name.endsWith(".") || name.endsWith(" "))
            throw new IOException("Rename this file or folder to fit on the disc: " + name);
    }

    private static String asset(Path tree, Path source, String name, Set<String> types, long limit) throws IOException {
        if (source == null) return "";
        String extension = DiscManifest.extension(source);
        if (!types.contains(extension)) throw new IOException("Unsupported media file: " + source.getFileName());
        if (Set.of("mid", "midi").contains(extension)) limit = Math.min(limit, 4 * 1024 * 1024);
        if (Files.size(source) > limit) throw new IOException("Media file is too large: " + source.getFileName());
        String relative = DiscManifest.MEDIA + "/" + name + "." + extension;
        copy(source, tree.resolve(relative));
        return relative;
    }

    private static String volumeId(String title) {
        String label = title.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]+", "_").replaceAll("^_+|_+$", "");
        if (label.isEmpty()) return "WIIUU_DISC";
        return label.substring(0, Math.min(32, label.length()));
    }

    static List<String> isoCommand(Path tree, Path image, String label) throws IOException {
        if (MAC) return List.of("/usr/bin/hdiutil", "makehybrid", "-iso", "-joliet", "-udf",
                "-default-volume-name", label, "-o", image.toString(), tree.toString());
        if (WINDOWS) return List.of(tool("oscdimg", "Install Oscdimg from the Windows ADK and run Disc Creator with it on PATH."),
                "-m", "-u2", "-udfver102", "-l" + label, tree.toString(), image.toString());
        if (LINUX) return List.of(tool("xorriso", "Install xorriso to create an ISO on Linux."), "-as", "mkisofs",
                "-iso-level", "3", "-J", "-R", "-V", label, "-o", image.toString(), tree.toString());
        throw new IOException("ISO export is available on Windows, macOS and Linux.");
    }

    static List<String> linuxDrives() throws IOException {
        try (var devices = Files.list(Path.of("/sys/class/block"))) {
            List<String> drives = new ArrayList<>();
            for (Path device : devices.sorted().toList()) {
                String name = device.getFileName().toString();
                if (name.matches("sr[0-9]+") && Files.exists(Path.of("/dev", name))
                        && Files.isRegularFile(device.resolve("device/type"))
                        && Files.readString(device.resolve("device/type")).strip().equals("5"))
                    drives.add("/dev/" + name);
            }
            return List.copyOf(drives);
        }
    }

    static void burn(Path image, String drive, Consumer<String> status) throws IOException, InterruptedException {
        Path iso = image.toAbsolutePath();
        if (!DiscManifest.extension(iso).equals("iso") || !Files.isRegularFile(iso))
            throw new IOException("Choose a saved ISO image.");
        if (WINDOWS) {
            // The built-in dialog owns confirmation, device selection and reporting.
            new ProcessBuilder("isoburn.exe", iso.toString()).start();
        } else if (MAC) {
            run(List.of("/usr/bin/hdiutil", "burn", "-verifyburn", iso.toString()), status);
        } else if (LINUX && linuxDrives().contains(drive)) {
            run(List.of(tool("growisofs", "Install dvd+rw-tools to burn a DVD on Linux."),
                    "-dvd-compat", "-Z", drive + "=" + iso), status);
        } else {
            throw new IOException("Connect a writable optical drive.");
        }
    }

    private static String tool(String name, String error) throws IOException {
        String path = System.getenv().getOrDefault("PATH", "");
        for (String dir : path.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
            if (dir.isBlank()) continue;
            Path file = Path.of(dir, WINDOWS ? name + ".exe" : name);
            if (Files.isRegularFile(file) && Files.isExecutable(file)) return file.toString();
        }
        throw new IOException(error);
    }

    private static void run(List<String> command, Consumer<String> status) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String last = "";
        try (var output = process.inputReader()) {
            String line;
            while ((line = output.readLine()) != null) {
                if (!line.isBlank()) {
                    last = line.strip();
                    status.accept(last);
                }
            }
            if (process.waitFor() != 0) throw new IOException(last.isBlank() ? "The disc tool failed." : last);
        } finally {
            if (process.isAlive()) process.destroy();
        }
    }
}
