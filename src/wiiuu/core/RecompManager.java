package wiiuu.core;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

/** Catalog-driven native recompilation setup. No ROMs or remote shell scripts are downloaded. */
public final class RecompManager {
    public static final String CATALOG = "https://raw.githubusercontent.com/Stoppedwumm-Studios/wii-uu-recomps-list/main/index.json";
    private static final long MAX_DOWNLOAD = 2L * 1024 * 1024 * 1024;
    private static final int MAX_ROM = 64 * 1024 * 1024;
    private static final long CACHE_AGE = 15 * 60 * 1000L;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    public record Prepared(Path executable, Path directory) {}

    static String platform(String os, String arch) {
        os = os.toLowerCase(Locale.ROOT);
        arch = arch.toLowerCase(Locale.ROOT);
        String cpu = switch (arch) {
            case "amd64", "x86_64", "x64" -> "x64";
            case "aarch64", "arm64" -> "arm64";
            default -> "";
        };
        String family = os.contains("mac") || os.contains("darwin") ? "macos"
                : os.contains("win") ? "windows" : os.contains("linux") ? "linux" : "";
        return family.isEmpty() || cpu.isEmpty() ? "" : family + "-" + cpu;
    }

    static boolean candidate(Game game) {
        String name = game.path().getFileName().toString().toLowerCase(Locale.ROOT);
        return "n64".equals(game.system().id()) && (name.endsWith(".z64") || name.endsWith(".n64")
                || name.endsWith(".v64") || name.endsWith(".zip") || name.endsWith(".rom") || name.endsWith(".bin"));
    }

    /** Normalize all three N64 byte orders before comparing the full-ROM SHA-1. */
    static byte[] normalize(byte[] rom) throws IOException {
        if (rom.length < 4 || (rom.length & 3) != 0) throw new IOException("Invalid N64 ROM size");
        int magic = ((rom[0] & 255) << 24) | ((rom[1] & 255) << 16) | ((rom[2] & 255) << 8) | (rom[3] & 255);
        if (magic == 0x80371240) return rom;
        int word = magic == 0x37804012 ? 2 : magic == 0x40123780 ? 4 : 0;
        if (word == 0) throw new IOException("Unknown N64 ROM byte order");
        for (int i = 0; i < rom.length; i += word) {
            for (int j = 0; j < word / 2; j++) {
                byte t = rom[i + j]; rom[i + j] = rom[i + word - 1 - j]; rom[i + word - 1 - j] = t;
            }
        }
        return rom;
    }

    static String digest(byte[] data, String algorithm) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(data)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** A recipe can use either hash, but an independently known canonical SHA-1
     * is authoritative when present: a user-supplied hash cannot make an
     * incompatible ROM revision work with a native recomp. */
    static boolean matchesRom(Map<String,Object> recipe, String sha1, String sha256) {
        String expectedSha1 = MiniJson.string(recipe.get("romSha1"));
        String expectedSha256 = MiniJson.string(recipe.get("romSha256"));
        if (expectedSha1 != null && !expectedSha1.isBlank())
            return expectedSha1.equalsIgnoreCase(sha1);
        return expectedSha256 != null && expectedSha256.equalsIgnoreCase(sha256);
    }

    private static byte[] readRom(Path path) throws IOException {
        if (path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(path))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    String name = entry.getName().toLowerCase(Locale.ROOT);
                    if (!entry.isDirectory() && (name.endsWith(".z64") || name.endsWith(".v64") || name.endsWith(".n64"))) {
                        byte[] data = zip.readNBytes(MAX_ROM + 1);
                        if (data.length > MAX_ROM) throw new IOException("ROM too large");
                        return normalize(data);
                    }
                }
            }
            throw new IOException("No N64 ROM in ZIP");
        }
        if (Files.size(path) > MAX_ROM) throw new IOException("ROM too large");
        return normalize(Files.readAllBytes(path));
    }

    private static String str(Map<String,Object> map, String key) throws IOException {
        String s = MiniJson.string(map.get(key));
        if (s == null || s.isBlank()) throw new IOException("Missing recomp catalog field: " + key);
        return s;
    }

    private static String component(String s) throws IOException {
        if (!s.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,150}") || s.equals(".") || s.equals(".."))
            throw new IOException("Unsafe recomp path component");
        return s;
    }

    private static Map<String,Object> parse(String json) throws IOException {
        try {
            Map<String,Object> map = MiniJson.object(MiniJson.parse(json));
            if (!Double.valueOf(1).equals(MiniJson.number(map.get("schema"))))
                throw new IOException("Unsupported recomp catalog schema");
            return map;
        } catch (IllegalArgumentException e) { throw new IOException("Invalid recomp catalog", e); }
    }

    private Map<String,Object> catalog(Path home) throws IOException, InterruptedException {
        Path cache = home.resolve("catalog-v2.json");
        if (Files.isRegularFile(cache) && System.currentTimeMillis() - Files.getLastModifiedTime(cache).toMillis() < CACHE_AGE) {
            try { return parse(Files.readString(cache)); } catch (IOException ignored) {}
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(CATALOG)).timeout(Duration.ofSeconds(15)).GET().build();
            HttpResponse<InputStream> response = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream input = response.body()) {
                if (response.statusCode() != 200) throw new IOException("Catalog HTTP " + response.statusCode());
                byte[] bytes = input.readNBytes(1024 * 1024 + 1);
                if (bytes.length > 1024 * 1024) throw new IOException("Catalog too large");
                String json = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                Map<String,Object> parsed = parse(json);
                Files.createDirectories(home);
                Path tmp = Files.createTempFile(home, "catalog-", ".tmp");
                try { Files.writeString(tmp, json); Files.move(tmp, cache, StandardCopyOption.REPLACE_EXISTING); }
                finally { Files.deleteIfExists(tmp); }
                return parsed;
            }
        } catch (IOException e) {
            if (Files.isRegularFile(cache)) return parse(Files.readString(cache));
            throw e;
        }
    }

    /** Returns null for a ROM/host without a matching catalog entry. All setup occurs off the UI thread. */
    public synchronized Prepared prepare(Game game, Path home, Consumer<String> progress) throws IOException, InterruptedException {
        if (!candidate(game)) return null;
        String platform = platform(System.getProperty("os.name"), System.getProperty("os.arch"));
        if (platform.isEmpty()) return null;
        byte[] rom;
        try { rom = readRom(game.path()); } catch (IOException e) { return null; }
        String sha1 = digest(rom, "SHA-1");
        String sha256 = digest(rom, "SHA-256");
        Map<String,Object> index = catalog(home);
        for (Object value : MiniJson.array(index.get("games"))) {
            Map<String,Object> recipe = MiniJson.object(value);
            if (!game.system().id().equals(recipe.get("system")) || !matchesRom(recipe, sha1, sha256)) continue;
            Map<String,Object> build = MiniJson.object(MiniJson.object(recipe.get("builds")).get(platform));
            if (build.isEmpty() || !"n64recomp-portable".equals(recipe.get("setup"))) return null;
            String id = component(str(recipe, "id"));
            String version = component(str(recipe, "version"));
            Path parent = home.resolve(id);
            Path install = parent.resolve(version + "-" + platform);
            Files.createDirectories(parent);
            String executableName = component(str(build, "executable"));
            Path exe = findExecutable(install, executableName, platform);
            if (exe == null) {
                progress.accept("Downloading " + str(recipe, "name") + " " + version + "…");
                Path stage = Files.createTempDirectory(parent, ".install-");
                Path archive = Files.createTempFile(parent, ".download-", ".archive");
                try {
                    String expected = str(build, "sha256");
                    if (!expected.matches("(?i)[0-9a-f]{64}")) throw new IOException("Invalid release checksum");
                    download(str(build, "url"), archive, expected, false);
                    extractRelease(archive, stage, str(build, "format"));
                    if (findExecutable(stage, executableName, platform) == null)
                        throw new IOException("Release did not contain " + executableName);
                    if (Files.exists(install)) throw new IOException("Incomplete existing recomp installation: " + install);
                    Files.move(stage, install);
                } finally {
                    Files.deleteIfExists(archive);
                    deleteTree(stage);
                }
                exe = findExecutable(install, executableName, platform);
                if (exe == null) throw new IOException("Recomp executable missing after installation");
            }
            Path working = platform.startsWith("macos") ? install : exe.getParent();
            if (!platform.startsWith("windows") && !Files.isExecutable(exe) && !exe.toFile().setExecutable(true))
                throw new IOException("Cannot make recomp executable");
            // Keep the game ROM, saves and mod settings local to this Wii-UU profile.
            Files.writeString(working.resolve("portable.txt"), "");
            Path storedRom = working.resolve(component(str(recipe, "romFile")));
            if (!Files.isRegularFile(storedRom) || Files.size(storedRom) != rom.length
                    || !sha1.equals(digest(Files.readAllBytes(storedRom), "SHA-1"))) {
                Path tmp = Files.createTempFile(working, ".rom-", ".tmp");
                try { Files.write(tmp, rom); Files.move(tmp, storedRom, StandardCopyOption.REPLACE_EXISTING); }
                finally { Files.deleteIfExists(tmp); }
            }
            for (Object modValue : MiniJson.array(recipe.get("mods"))) {
                Map<String,Object> mod = MiniJson.object(modValue);
                List<Object> platforms = MiniJson.array(mod.get("platforms"));
                if (!platforms.isEmpty() && !platforms.contains(platform)) continue;
                String modId = component(str(mod, "id"));
                Path marker = working.resolve(".wiiuu-mod-" + modId);
                Path modDir = working.resolve("mods");
                List<String> required = new ArrayList<>();
                for (Object file : MiniJson.array(mod.get("requiredFiles"))) {
                    if (!(file instanceof String name)) throw new IOException("Invalid required mod file");
                    required.add(component(name));
                }
                if (Files.isRegularFile(marker) && hasRequiredFiles(modDir, required)) continue;
                progress.accept("Installing " + modId + "…");
                Path archive = Files.createTempFile(parent, ".mod-", ".zip");
                Path stage = Files.createTempDirectory(parent, ".mod-");
                try {
                    download(str(mod, "url"), archive, MiniJson.string(mod.get("sha256")), true);
                    List<Object> extensions = MiniJson.array(mod.get("extensions"));
                    extractZip(archive, stage, extensions);
                    List<Path> payload;
                    try (var files = Files.list(stage)) { payload = files.filter(Files::isRegularFile).toList(); }
                    if (payload.isEmpty()) throw new IOException("No supported mod payload in " + modId);
                    if (!hasRequiredFiles(stage, required))
                        throw new IOException("Missing required native mod payload in " + modId);
                    Files.createDirectories(modDir);
                    for (Path file : payload) {
                        Path dest = modDir.resolve(file.getFileName());
                        if (!Files.exists(dest)) Files.copy(file, dest);
                    }
                    Files.writeString(marker, "installed\n");
                } finally { Files.deleteIfExists(archive); deleteTree(stage); }
            }
            return new Prepared(exe.toAbsolutePath(), working.toAbsolutePath());
        }
        return null;
    }

    private void download(String url, Path dest, String expected, boolean mod) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        String host = uri.getHost();
        if (!"https".equals(uri.getScheme()) || !(mod ? "ccdn.thunderstore.io".equals(host) : "github.com".equals(host)))
            throw new IOException("Unexpected recomp download origin");
        HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(10)).GET().build();
        HttpResponse<InputStream> response = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(dest)) {
            if (response.statusCode() != 200) throw new IOException("Download HTTP " + response.statusCode());
            if (!"https".equals(response.uri().getScheme())) throw new IOException("Insecure download redirect");
            MessageDigest hash;
            try { hash = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException e) { throw new IOException(e); }
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_DOWNLOAD) throw new IOException("Recomp download too large");
                hash.update(buf, 0, n); out.write(buf, 0, n);
            }
            if (expected != null && !expected.equalsIgnoreCase(HexFormat.of().formatHex(hash.digest())))
                throw new IOException("Recomp download checksum mismatch");
        }
    }

    private static Path findExecutable(Path root, String name, String platform) throws IOException {
        if (!Files.isDirectory(root)) return null;
        try (var paths = Files.walk(root)) {
            return paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .filter(p -> p.getFileName().toString().equals(name))
                    .filter(p -> !platform.startsWith("macos") || p.getParent().endsWith(Path.of("Contents", "MacOS")))
                    .findFirst().orElse(null);
        }
    }

    private static void extractRelease(Path archive, Path dest, String format) throws IOException, InterruptedException {
        switch (format) {
            case "zip" -> extractZip(archive, dest, List.of());
            // These archives have verified upstream SHA-256 digests. Native extractors preserve executable
            // modes and bundle symlinks, unlike Java ZipInputStream.
            case "tar.gz" -> run(List.of("tar", "-xzf", archive.toString(), "-C", dest.toString()));
            case "mac-zip" -> run(List.of("ditto", "-x", "-k", archive.toString(), dest.toString()));
            default -> throw new IOException("Unsupported recomp archive format");
        }
    }

    private static void run(List<String> cmd) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.MINUTES)) throw new IOException("Archive extraction timed out");
            if (p.exitValue() != 0) throw new IOException("Archive extraction failed: " + cmd.get(0));
        } finally { if (p.isAlive()) p.destroyForcibly(); }
    }

    static boolean hasRequiredFiles(Path directory, List<String> files) {
        return files.stream().allMatch(name -> Files.isRegularFile(directory.resolve(name), LinkOption.NOFOLLOW_LINKS));
    }

    /** For mods, flatten only requested payload extensions; ignore Thunderstore metadata. */
    static void extractZip(Path archive, Path root, List<Object> extensions) throws IOException {
        Path dest = root.toAbsolutePath().normalize();
        long total = 0;
        int entries = 0;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            byte[] buf = new byte[65536];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > 100000) throw new IOException("Too many archive entries");
                String name = entry.getName().replace('\\', '/');
                Path path = dest.resolve(name).normalize();
                if (!path.startsWith(dest) || name.startsWith("/") || name.contains(":"))
                    throw new IOException("Unsafe ZIP entry");
                if (!extensions.isEmpty()) {
                    if (entry.isDirectory() || extensions.stream().noneMatch(ext -> name.toLowerCase(Locale.ROOT).endsWith("." + ext)))
                        continue;
                    path = dest.resolve(path.getFileName());
                }
                if (entry.isDirectory()) { Files.createDirectories(path); continue; }
                Files.createDirectories(path.getParent());
                try (OutputStream out = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW)) {
                    int n;
                    while ((n = zip.read(buf)) != -1) {
                        total += n;
                        if (total > MAX_DOWNLOAD) throw new IOException("Expanded archive too large");
                        out.write(buf, 0, n);
                    }
                }
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}
