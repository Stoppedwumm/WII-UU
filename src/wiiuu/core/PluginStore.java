package wiiuu.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Source-bundled JavaScript apps. Remote websites have no Java or Node bridge. */
public final class PluginStore {
    public static final String YOUTUBE_TV_COMPATIBILITY = "plugin.youtube-tv.compatibility";

    public record Entry(String id, String name, String description, String script, String type) {
        public boolean nativePlugin() { return type.equals("native"); }
        public boolean embeddedPlugin() { return type.equals("embedded"); }
        public boolean tvPlugin() { return type.equals("tv"); }
        public boolean discPlugin() { return type.equals("disc"); }
        /** Reviewed external desktop companion; no WII-UU plugin runtime required. */
        public boolean externalPlugin() { return type.equals("external"); }
    }
    private static final List<Entry> CATALOG = readCatalog();
    private static final Map<String, Process> RUNNING = new ConcurrentHashMap<>();
    private record InProcess(Runnable stop, java.util.concurrent.CompletableFuture<Void> done) {}
    private static final Map<String, InProcess> IN_PROCESS = new ConcurrentHashMap<>();
    private static boolean installing;
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (InProcess session : IN_PROCESS.values()) session.stop().run();
            for (Process process : RUNNING.values()) {
                process.descendants().forEach(ProcessHandle::destroy);
                process.destroy();
            }
        }, "plugin-shutdown"));
    }
    private PluginStore() {}

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = PluginStore.class.getResourceAsStream("/plugins/" + name)) {
            if (in == null) throw new IOException("Missing bundled plugin resource: " + name);
            return in.readAllBytes();
        }
    }

    private static List<Entry> readCatalog() {
        try {
            List<Entry> entries = new ArrayList<>();
            for (Object item : MiniJson.array(MiniJson.parse(new String(resource("catalog.json"), StandardCharsets.UTF_8)))) {
                Map<String, Object> row = MiniJson.object(item);
                String id = java.util.Objects.toString(MiniJson.string(row.get("id")), "");
                String script = java.util.Objects.toString(MiniJson.string(row.get("script")), "");
                String name = java.util.Objects.toString(MiniJson.string(row.get("name")), "");
                String type = java.util.Objects.toString(MiniJson.string(row.get("type")), "web");
                boolean external = "external".equals(type);
                boolean embedded = "embedded".equals(type);
                boolean tv = "tv".equals(type);
                boolean disc = "disc".equals(type);
                if (!id.matches("[a-z0-9][a-z0-9-]{0,47}")
                        || !((external || embedded || tv || disc) ? script.isEmpty() : script.matches("[a-z0-9-]+\\.js"))
                        || name.isBlank() || name.length() > 48 || entries.stream().anyMatch(e -> e.id().equals(id)))
                    throw new IOException("Invalid bundled plugin catalog entry");
                // Only bundled integrations may use a dedicated launcher.
                if (!List.of("web", "native", "external", "embedded", "tv", "disc").contains(type)
                        || external && !id.equals("xcloud") || embedded && !id.equals("choccy")
                        || tv && !id.equals("youtube-tv") || disc && !id.equals("dvd-reader"))
                    throw new IOException("Unknown bundled plugin type");
                if (!script.isEmpty()) resource("store/" + script);
                entries.add(new Entry(id, name, java.util.Objects.toString(MiniJson.string(row.get("description")), ""), script, type));
            }
            return List.copyOf(entries);
        } catch (Exception e) { throw new IllegalStateException("Cannot read bundled plugin catalog", e); }
    }

    public static List<Entry> catalog() { return CATALOG; }
    public static List<Entry> active(Config config) {
        return CATALOG.stream().filter(e -> enabled(config, e)).toList();
    }
    public static boolean enabled(Config config, Entry entry) { return config.getBool("plugin." + entry.id() + ".enabled", false); }
    /** A native cloud session is active; route phone input to its virtual Xbox pad, not the menu. */
    public static boolean externalRunning(Config config) {
        for (Entry entry : CATALOG) {
            if (!entry.externalPlugin()) continue;
            InProcess session=IN_PROCESS.get(key(config,entry));
            if(session!=null&&!session.done().isDone())return true;
            Process process = RUNNING.get(key(config, entry));
            if (process != null && process.isAlive()) return true;
        }
        return false;
    }

    public static Object runningSession(Config config) {
        for (Entry entry : CATALOG) {
            String id = key(config, entry);
            InProcess session = IN_PROCESS.get(id);
            if (session != null && !session.done().isDone()) return session;
            Process process = RUNNING.get(id);
            if (process != null && process.isAlive()) return process;
        }
        return null;
    }
    private static String key(Config config, Entry entry) { return config.userHome().toAbsolutePath() + "/" + entry.id(); }
    /** Only the reviewed xCloud dock app may register its isolated Chromium process. */
    public static synchronized void trackExternal(Config config, Entry entry, Process process) {
        if (!CATALOG.contains(entry) || !entry.externalPlugin() || !"xcloud".equals(entry.id()))
            throw new IllegalArgumentException("Invalid external streaming app");
        Process prior = RUNNING.put(key(config, entry), process);
        if (prior != null && prior.isAlive() && prior != process) prior.destroy();
        process.onExit().thenRun(() -> RUNNING.remove(key(config, entry), process));
    }

    /** Track the in-JVM Xbox media session without treating our own JVM as a child process. */
    public static synchronized void trackInProcess(Config config, Entry entry, Runnable stop,
            java.util.concurrent.CompletableFuture<Void> done) {
        if (!CATALOG.contains(entry) || !entry.externalPlugin() || !"xcloud".equals(entry.id()))
            throw new IllegalArgumentException("Invalid external streaming app");
        String key=key(config,entry);
        InProcess session=new InProcess(stop,done);
        InProcess prior=IN_PROCESS.put(key,session);
        if(prior!=null&&!prior.done().isDone())prior.stop().run();
        done.whenComplete((ignored,error)->IN_PROCESS.remove(key,session));
    }

    public static synchronized void setEnabled(Config config, Entry entry, boolean enabled) {
        if (!CATALOG.contains(entry)) throw new IllegalArgumentException("Unknown plugin");
        config.set("plugin." + entry.id() + ".enabled", Boolean.toString(enabled));
        config.save();
        if (!enabled) {
            InProcess session=IN_PROCESS.get(key(config,entry));
            if(session!=null)session.stop().run();
            Process process = RUNNING.get(key(config, entry));
            if (process != null) {
                process.descendants().forEach(ProcessHandle::destroy);
                process.destroy();
            }
        }
    }
    private static Path runtime(Config config) { return config.home().resolve("plugin-runtime"); }
    private static boolean windows() { return System.getProperty("os.name").toLowerCase().contains("win"); }
    private static Path executable(Config config) {
        String os = System.getProperty("os.name").toLowerCase();
        return runtime(config).resolve("node_modules/electron/dist").resolve(windows() ? "electron.exe"
                : os.contains("mac") ? "Electron.app/Contents/MacOS/Electron" : "electron");
    }
    public static boolean ready(Config config) {
        try { return Files.isRegularFile(executable(config)) && Files.readString(runtime(config).resolve("installed-lock"))
                .equals(new String(resource("host/package-lock.json"), StandardCharsets.UTF_8)); }
        catch (IOException e) { return false; }
    }
    private static synchronized void prepare(Config config) throws IOException {
        Path dir = Files.createDirectories(runtime(config));
        for (String file : List.of("package.json", "package-lock.json", "main.cjs", "api.cjs", "native-api.cjs", "native-host.cjs", "auth-window.cjs", "youtube-tv.cjs"))
            copy("host/" + file, dir.resolve(file));
        copy("catalog.json", dir.resolve("catalog.json"));
        Files.createDirectories(dir.resolve("store"));
        for (Entry entry : CATALOG) if (!entry.script().isEmpty()) copy("store/" + entry.script(), dir.resolve("store").resolve(entry.script()));
    }
    private static void copy(String name, Path target) throws IOException {
        byte[] content = resource(name);
        if (Files.isRegularFile(target) && java.util.Arrays.equals(Files.readAllBytes(target), content)) return;
        Path pending = Files.createTempFile(target.getParent(), ".plugin-", ".tmp");
        try {
            Files.write(pending, content);
            try { Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(pending); }
    }
    private static Path log(Config config, String name) throws IOException {
        return Files.createDirectories(config.logDir()).resolve(name);
    }
    public static synchronized boolean installing() { return installing; }
    /** Only the explicit Settings install action downloads portable Node.js and the browser. */
    public static void install(Config config, Consumer<String> done) {
        synchronized (PluginStore.class) {
            if (installing) { done.accept("The plugin runtime is already installing."); return; }
            if (!RUNNING.isEmpty() || !IN_PROCESS.isEmpty()) { done.accept("Close plugin windows before updating the runtime."); return; }
            installing = true;
        }
        Thread thread = new Thread(() -> {
            String result;
            try {
                installRuntime(config);
                result = "Plugin runtime installed. Activate an app to add it to the bottom bar.";
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                result = "Plugin runtime installation interrupted.";
            } catch (Exception error) {
                result = "Could not install plugin runtime: " + error.getMessage();
            } finally {
                synchronized (PluginStore.class) { installing = false; }
            }
            done.accept(result);
        }, "plugin-runtime-install");
        thread.setDaemon(true);
        thread.start();
    }

    private static void installRuntime(Config config) throws IOException, InterruptedException {
        Path root = Files.createDirectories(runtime(config).toAbsolutePath().normalize());
        try (FileChannel channel = FileChannel.open(root.resolve(".install-lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Another WII-UU instance is installing the plugin runtime");
            Path log = log(config, "plugin-runtime.log");
            Files.writeString(log, "Setting up portable Node.js and the plugin runtime.\n");
            PortableNode node = PortableNode.install(root.resolve("node"), log);
            prepare(config);
            ProcessBuilder builder = new ProcessBuilder(node.executable().toString(), node.npmCli().toString(),
                    "ci", "--no-audit", "--no-fund", "--engine-strict")
                    .directory(root.toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
            Map<String, String> environment = builder.environment();
            if (windows()) environment.keySet().removeIf("PATH"::equalsIgnoreCase);
            String path = System.getenv("PATH");
            environment.put("PATH", node.executable().getParent()
                    + (path == null || path.isEmpty() ? "" : java.io.File.pathSeparator + path));

            Path marker = root.resolve("installed-lock");
            // npm ci replaces node_modules. Only mark it ready once all install scripts succeed.
            Files.deleteIfExists(marker);
            Process process = builder.start();
            try {
                if (!process.waitFor(20, TimeUnit.MINUTES)) throw new IOException("Runtime installation timed out. See " + log);
                if (process.exitValue() != 0 || !Files.isRegularFile(executable(config)))
                    throw new IOException("Installation failed. See " + log);
                copy("host/package-lock.json", marker);
            } finally {
                if (process.isAlive()) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                }
            }
        }
    }
    /** Starts the reviewed JS host in Node mode; the view is rendered by Java, not Chromium. */
    public static synchronized Process startNative(Config config, Entry entry) throws IOException {
        if (!CATALOG.contains(entry) || !entry.nativePlugin()) throw new IOException("Unknown native plugin");
        if (!enabled(config, entry)) throw new IOException("Plugin is disabled");
        if (installing || !ready(config)) throw new IOException("Install the plugin runtime in Settings > System > Plugin store");
        Process previous = RUNNING.get(key(config, entry));
        if (previous != null && previous.isAlive()) throw new IOException("Native plugin is already open");
        prepare(config);
        ProcessBuilder builder = new ProcessBuilder(executable(config).toAbsolutePath().toString(),
                runtime(config).resolve("native-host.cjs").toAbsolutePath().toString(), entry.id(),
                config.userHome().toAbsolutePath().toString(), config.romBase().toAbsolutePath().toString())
                .redirectError(ProcessBuilder.Redirect.appendTo(log(config, "plugin-" + entry.id() + ".log").toFile()));
        builder.environment().put("ELECTRON_RUN_AS_NODE", "1");
        builder.environment().remove("NODE_OPTIONS");
        Process process = builder.start();
        RUNNING.put(key(config, entry), process);
        process.onExit().thenAccept(p -> RUNNING.remove(key(config, entry), p));
        return process;
    }

    public static synchronized Process startYouTubeTv(Config config, Entry entry, int x, int y) throws IOException {
        if (!CATALOG.contains(entry) || !entry.tvPlugin()) throw new IOException("Unknown TV plugin");
        String profile = config.getBool(YOUTUBE_TV_COMPATIBILITY, false) ? "compatibility" : "modern";
        return startWindow(config, entry, runtime(config).resolve("youtube-tv.cjs").toAbsolutePath().toString(),
                config.userHome().toAbsolutePath().toString(), Integer.toString(x), Integer.toString(y), profile);
    }

    /** Caller holds the store lock across runtime checks and process registration. */
    private static Process startWindow(Config config, Entry entry, String... arguments) throws IOException {
        if (!enabled(config, entry)) throw new IOException("Plugin is disabled");
        if (installing || !ready(config))
            throw new IOException("Install the plugin runtime in Settings > System > Plugin store");
        Process old = RUNNING.get(key(config, entry));
        if (old != null && old.isAlive()) throw new IOException(entry.name() + " is already open. Switch to its window.");
        prepare(config);
        List<String> command = new ArrayList<>();
        command.add(executable(config).toString());
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log(config, "plugin-" + entry.id() + ".log").toFile()));
        builder.environment().remove("ELECTRON_RUN_AS_NODE");
        Process process = builder.start();
        RUNNING.put(key(config, entry), process);
        process.onExit().thenAccept(p -> RUNNING.remove(key(config, entry), p));
        return process;
    }

    public static void launch(Config config, Entry entry, Consumer<String> report) {
        Thread thread = new Thread(() -> {
            try {
                synchronized (PluginStore.class) {
                    if (!CATALOG.contains(entry)) throw new IOException("Unknown bundled plugin");
                    if (!enabled(config, entry)) throw new IOException("Plugin is disabled");
                    if (entry.externalPlugin()) {
                        Process old = RUNNING.get(key(config, entry));
                        if (old != null && old.isAlive()) { report.accept(entry.name() + " is already running. Switch to its window."); return; }
                        report.accept("Open Xbox Cloud Gaming from the WII-UU dock to use its native login and catalog.");
                        return;
                    }
                    if (entry.embeddedPlugin() || entry.nativePlugin() || entry.tvPlugin() || entry.discPlugin())
                        throw new IOException("Open this app from the WII-UU bottom bar");
                    Process process = startWindow(config, entry, runtime(config).toAbsolutePath().toString(), entry.id(),
                            config.userHome().toAbsolutePath().toString(), config.romBase().toAbsolutePath().toString());
                    process.onExit().thenAccept(p -> {
                        if (p.exitValue() != 0 && enabled(config, entry)) report.accept(entry.name() + " could not start. See " + config.logDir().resolve("plugin-" + entry.id() + ".log"));
                    });
                }
            } catch (Exception e) { report.accept(e.getMessage()); }
        }, "plugin-launch");
        thread.setDaemon(true);
        thread.start();
    }
}
