package wiiuu.core;

import java.io.IOException;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Temporary authenticated ROM share. Never serves the private app home. */
public final class CopyParty implements AutoCloseable {
    static final int PORT = 3923;
    private static final String VERSION = "1.20.29";
    private static final String SHA256 = "2adc153759cd50f83e0a5ffb4d027122271aa2a52bc0e930a339821fd1cd17d2";
    private static final String URL = "https://github.com/9001/copyparty/releases/download/v" + VERSION + "/copyparty-sfx.py";
    private final Path runtime, folder, privateHome;
    private long generation;
    private Process child;
    private Thread worker;
    private boolean wanted, closed;
    private volatile String status = "";

    public CopyParty(Path privateHome) {
        this(privateHome, Path.of(System.getProperty("user.home"), "WII-UU"));
    }

    CopyParty(Path privateHome, Path folder) {
        this.privateHome = privateHome.toAbsolutePath().normalize();
        this.runtime = this.privateHome.resolve("native/copyparty");
        this.folder = folder.toAbsolutePath().normalize();
    }

    public String status() { return status; }
    public synchronized boolean active() { return wanted; }

    public synchronized void toggle(Consumer<String> notify) {
        if (closed) return;
        if (wanted) {
            stop();
            notify.accept("copyparty stopped");
            return;
        }
        wanted = true;
        status = "Starting copyparty...";
        long ticket = ++generation;
        notify.accept(status);
        worker = new Thread(() -> run(ticket, notify), "copyparty-session");
        worker.setDaemon(true);
        worker.start();
    }

    private synchronized boolean current(long ticket) { return !closed && wanted && ticket == generation; }

    private void run(long ticket, Consumer<String> notify) {
        Path config = null;
        Process process = null;
        try {
            Files.createDirectories(folder);
            Files.createDirectories(runtime);
            Path share = checkedFolder(folder, privateHome);
            List<String> python = python();
            Path script = download();
            if (!current(ticket)) return;
            try (ServerSocket probe = new ServerSocket()) {
                probe.bind(new InetSocketAddress(PORT));
            } catch (IOException e) {
                throw new IOException("Port " + PORT + " is already in use");
            }
            String password = newPassword();
            config = privateConfig(runtime, share, password);
            List<String> command = new ArrayList<>(python);
            command.addAll(List.of(script.toString(), "-c", config.toString(), "-i", "0.0.0.0",
                    "-p", Integer.toString(PORT), "--xvol", "--xdev"));
            ProcessBuilder pb = new ProcessBuilder(command).directory(share.toFile())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.environment().remove("PRTY_CONFIG");
            synchronized (this) {
                if (!current(ticket)) return;
                process = pb.start();
                child = process;
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            boolean ready = false;
            while (current(ticket) && process.isAlive() && System.nanoTime() < deadline) {
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress("127.0.0.1", PORT), 250);
                    ready = true;
                    break;
                } catch (IOException ignored) { Thread.sleep(150); }
            }
            synchronized (this) {
                if (!current(ticket)) return;
                if (!ready || !process.isAlive()) throw new IOException("Server did not start");
                status = "http://" + address() + ":" + PORT + " | password: " + password;
                notify.accept(status);
            }
            int exit = process.waitFor();
            if (current(ticket)) throw new IOException("Server exited (" + exit + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            synchronized (this) {
                if (current(ticket)) notify.accept("copyparty: " + e.getMessage());
            }
        } finally {
            if (process != null) process.destroyForcibly();
            if (config != null) try { Files.deleteIfExists(config); } catch (IOException ignored) {}
            synchronized (this) {
                if (ticket == generation) {
                    wanted = false;
                    status = "";
                    child = null;
                    worker = null;
                }
            }
        }
    }

    static Path checkedFolder(Path folder, Path privateHome) throws IOException {
        if (Files.isSymbolicLink(folder)) throw new IOException("ROM folder must not be a symbolic link");
        Path share = folder.toRealPath(), secret = privateHome.toRealPath();
        if (secret.startsWith(share) || share.startsWith(secret))
            throw new IOException("The ROM folder overlaps private WII-UU data");
        return share;
    }

    static String newPassword() {
        byte[] bytes = new byte[8];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    static String configText(Path share, String password) throws IOException {
        String path = share.toString();
        if (path.indexOf('\n') >= 0 || path.indexOf('\r') >= 0 || path.contains("  #"))
            throw new IOException("Unsupported ROM folder name");
        return "[accounts]\n  wiiuu: " + password + "\n[/]\n  " + path + "\n  accs:\n    rwmd: wiiuu\n";
    }

    private static Path privateConfig(Path runtime, Path share, String password) throws IOException {
        Path file;
        try {
            file = Files.createTempFile(runtime, "session-", ".conf",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException e) {
            file = Files.createTempFile(runtime, "session-", ".conf");
        }
        try {
            Files.writeString(file, configText(share, password));
            return file;
        } catch (IOException e) {
            Files.deleteIfExists(file);
            throw e;
        }
    }

    private static List<String> python() throws IOException, InterruptedException {
        for (List<String> cmd : List.of(List.of("python3"), List.of("python"), List.of("py", "-3"))) {
            var args = new ArrayList<>(cmd);
            args.addAll(List.of("-c", "import sys; sys.exit(0 if sys.version_info >= (3, 8) else 1)"));
            Process p = null;
            try {
                p = new ProcessBuilder(args).redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                if (p.waitFor(4, TimeUnit.SECONDS) && p.exitValue() == 0) return cmd;
            } catch (IOException ignored) {
            } finally { if (p != null && p.isAlive()) p.destroyForcibly(); }
        }
        throw new IOException("Python 3.8+ is required");
    }

    private Path download() throws Exception {
        Path script = runtime.resolve("copyparty-" + VERSION + ".py");
        if (Files.isRegularFile(script) && checksum(script).equals(SHA256)) return script;
        Path tmp = Files.createTempFile(runtime, "copyparty-", ".tmp");
        HttpURLConnection conn = (HttpURLConnection) URI.create(URL).toURL().openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        try {
            try (var in = conn.getInputStream(); var out = Files.newOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int n, total = 0;
                while ((n = in.read(buf)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    total += n;
                    if (total > 5_000_000) throw new IOException("Unexpected copyparty download size");
                    out.write(buf, 0, n);
                }
            }
            if (!checksum(tmp).equals(SHA256)) throw new IOException("copyparty checksum mismatch");
            Files.move(tmp, script, StandardCopyOption.REPLACE_EXISTING);
            return script;
        } finally {
            conn.disconnect();
            Files.deleteIfExists(tmp);
        }
    }

    private static String checksum(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    private static String address() {
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nic.getInetAddresses()))
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) return addr.getHostAddress();
            }
        } catch (SocketException ignored) {}
        return "127.0.0.1";
    }

    private synchronized void stop() {
        generation++;
        wanted = false;
        status = "";
        if (worker != null) worker.interrupt();
        if (child != null) child.destroyForcibly();
        worker = null;
        child = null;
    }

    @Override public synchronized void close() {
        closed = true;
        stop();
    }
}
