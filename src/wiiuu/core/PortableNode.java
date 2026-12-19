package wiiuu.core;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** The private Node.js distribution used to install the shared plugin browser. */
record PortableNode(Path executable, Path npmCli) {
    private static final String VERSION = "24.24.0";
    private static final long MAX_DOWNLOAD = 100L * 1024 * 1024;

    record Archive(String platform, String sha256) {
        boolean windows() { return platform.startsWith("win-"); }
        String directory() { return "node-v" + VERSION + "-" + platform; }
        String filename() { return directory() + (windows() ? ".zip" : ".tar.gz"); }

        PortableNode installation(Path root) {
            return new PortableNode(root.resolve(windows() ? "node.exe" : "bin/node"),
                    root.resolve(windows() ? "node_modules/npm/bin/npm-cli.js" : "lib/node_modules/npm/bin/npm-cli.js"));
        }
    }

    static Archive archiveFor(String osName, String archName) throws IOException {
        String os = osName.toLowerCase(Locale.ROOT);
        String platform = os.startsWith("windows") ? "win" : os.startsWith("mac") ? "darwin" : os;
        String arch = switch (archName.toLowerCase(Locale.ROOT)) {
            case "x86_64", "amd64", "x64" -> "x64";
            case "aarch64", "arm64" -> "arm64";
            default -> archName;
        };
        platform += "-" + arch;
        // Official digests from https://nodejs.org/dist/v24.24.0/SHASUMS256.txt
        String hash = switch (platform) {
            case "linux-x64" -> "dde10a3a9dc4b3a942ecd0aef322dd9ed3ad869eebe7988cfba8101efd6ea937";
            case "linux-arm64" -> "b6f6681e3560e4d61ffbcd6686e25640624276f4b6b28015647bbeee0fb9a5a8";
            case "darwin-x64" -> "584e8ea7a28ae61bd74d550c23883026b6febf7c0def35588a0ff62128875272";
            case "darwin-arm64" -> "a729e07b7a04780eaf657544ab0a6d6c25a64a06f835cbc4caf50d9fe4126e14";
            case "win-x64" -> "97cde0e6f2bfc44422cdb37ea507ca06f257b8bd70852ee532d44684e46561fc";
            case "win-arm64" -> "e182bd1026a6811c5ef22d8380dcc0bbb78006f752ee911f830f9b418e0da22f";
            default -> throw new IOException("No portable Node.js package for " + osName + " / " + archName);
        };
        return new Archive(platform, hash);
    }

    /** Caller holds the plugin install lock while preparing and using this runtime. */
    static PortableNode install(Path cache, Path log) throws IOException, InterruptedException {
        Archive archive = archiveFor(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
        Path target = cache.resolve(archive.directory());
        PortableNode cached = archive.installation(target);
        if (cached.usable(log)) return cached;

        Path stage = Files.createTempDirectory(Files.createDirectories(cache), ".node-");
        try {
            Path file = stage.resolve(archive.filename());
            download(archive, file);
            if (archive.windows()) extractZip(file, stage);
            else extractTar(file, stage, log);
            Path unpacked = stage.resolve(archive.directory());
            if (!archive.installation(unpacked).usable(log))
                throw new IOException("Portable Node.js or npm could not start. See " + log);
            removeTree(target); // Replace an incomplete copy only after the new archive is ready.
            Files.move(unpacked, target);
            return cached;
        } finally {
            removeTree(stage);
        }
    }

    private boolean usable(Path log) throws InterruptedException {
        if (!Files.isRegularFile(executable) || !Files.isExecutable(executable) || !Files.isRegularFile(npmCli))
            return false;
        Process check;
        try {
            check = new ProcessBuilder(executable.toString(), npmCli.toString(), "--version")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
        } catch (IOException error) {
            return false;
        }
        try {
            return check.waitFor(15, TimeUnit.SECONDS) && check.exitValue() == 0;
        } finally {
            if (check.isAlive()) check.destroyForcibly();
        }
    }

    private static void download(Archive archive, Path file) throws IOException {
        URI uri = URI.create("https://nodejs.org/dist/v" + VERSION + "/" + archive.filename());
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(45_000);
        try {
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("Node.js download returned HTTP " + status);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long start = System.nanoTime();
            try (var input = new DigestInputStream(connection.getInputStream(), digest);
                 var output = Files.newOutputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                for (int count; (count = input.read(buffer)) != -1;) {
                    total += count;
                    if (total > MAX_DOWNLOAD) throw new IOException("Node.js download exceeded the size limit");
                    if (System.nanoTime() - start > TimeUnit.MINUTES.toNanos(10))
                        throw new IOException("Node.js download timed out");
                    output.write(buffer, 0, count);
                }
            }
            if (!archive.sha256().equals(HexFormat.of().formatHex(digest.digest())))
                throw new IOException("The Node.js download did not match its SHA-256 checksum");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        } finally {
            connection.disconnect();
        }
    }

    private static void extractZip(Path archive, Path stage) throws IOException {
        try (var zip = FileSystems.newFileSystem(archive)) {
            Path root = zip.getPath("/");
            try (var files = Files.walk(root)) {
                for (var entries = files.iterator(); entries.hasNext();) {
                    Path entry = entries.next();
                    Path dest = stage.resolve(root.relativize(entry).toString()).normalize();
                    if (!dest.startsWith(stage)) throw new IOException("Node.js archive entry escapes its install directory");
                    if (Files.isDirectory(entry)) Files.createDirectories(dest);
                    else Files.copy(entry, dest);
                }
            }
        }
    }

    private static void extractTar(Path archive, Path stage, Path log) throws IOException, InterruptedException {
        Process tar = new ProcessBuilder("tar", "-xzf", archive.toString(), "-C", stage.toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
        try {
            if (!tar.waitFor(2, TimeUnit.MINUTES) || tar.exitValue() != 0)
                throw new IOException("Could not extract portable Node.js. See " + log);
        } finally {
            if (tar.isAlive()) tar.destroyForcibly();
        }
    }

    private static void removeTree(Path root) throws IOException {
        if (!Files.exists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (var files = Files.walk(root)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }
}
