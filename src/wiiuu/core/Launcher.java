package wiiuu.core;

import java.io.IOException;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CopyOnWriteArrayList;

import wiiuu.input.PadButton;

/** Starts one emulator process at a time and reports when it ends. */
public final class Launcher {

    public interface Listener {
        void started(Game game);

        /** @param quickFailure true when the emulator died within a few seconds with an error code */
        void exited(Game game, int exitCode, boolean quickFailure, Path log);

        /** Something to tell the user outside a launch call (e.g. a delayed start failed). */
        default void message(String text) {
        }
    }

    public static final class LaunchException extends Exception {
        private final boolean accepted;

        public LaunchException(String message) {
            this(message, false);
        }

        private LaunchException(String message, boolean accepted) {
            super(message);
            this.accepted = accepted;
        }

        public boolean accepted() { return accepted; }
    }

    private final Config config;
    /** temporary controller mappings for emulators (Dolphin, PCSX2, DuckStation), see InputPatch */
    private final List<InputPatch> inputPatches;
    /** whether WII-UU types keys for this game (the mappings only matter then) */
    private volatile java.util.function.Predicate<Game> typesKeys = g -> true;
    private final RetroArch retroArch;
    private final RecompManager recomps = new RecompManager();
    /** the running game was started in RetroArch (so it reads RetroArch's key layout) */
    private volatile boolean inRetroArch;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private Process process;
    private Game current;
    private long launchRequest;
    private String flatpakApp;
    /** macOS: `open -a <App>` starts the app via launchd, so it isn't our child; stop it by name */
    private String macApp;

    public Launcher(Config config) {
        this.config = config;
        // Buzz! first: for Buzz! games it replaces the PCSX2 pad mapping
        this.inputPatches = List.of(new PadIniInput(config, PadIniInput.pcsx2(), true),
                new DolphinInput(config), new PadIniInput(config, PadIniInput.pcsx2()),
                new PadIniInput(config, PadIniInput.duckstation()));
        this.retroArch = new RetroArch(config);
        this.ra = new RaConnect(config, "WII-UU/" + wiiuu.Main.BUILD_VERSION);
        Choccy.setHome(config.home());
        for (InputPatch p : inputPatches) p.recover();
    }

    private final RaConnect ra;
    private volatile Announcer announcer = (title, text, trophy) -> { };

    /** Shows a card over a Choccy Milk game (an achievement unlocked, ...). */
    public interface Announcer {
        void announce(String title, String text, boolean trophy);
    }

    public void setAnnouncer(Announcer announcer) {
        this.announcer = announcer;
    }

    /** RetroAchievements for Choccy Milk (signing in, unlocking). */
    public RaConnect ra() {
        return ra;
    }

    /** Tells the launcher when WII-UU types keys for a game (see Main: input.keys, virtual pads). */
    public void setTypesKeys(java.util.function.Predicate<Game> typesKeys) {
        this.typesKeys = typesKeys;
    }

    /** RetroArch mode: where a game's window goes when its screens are split (see DualScreen), or null. */
    private volatile java.util.function.Function<Game, java.awt.Rectangle> split = g -> null;

    public void setSplit(java.util.function.Function<Game, java.awt.Rectangle> split) {
        this.split = split;
    }

    public void addListener(Listener l) {
        listeners.add(l);
    }

    public synchronized boolean isRunning() {
        return process != null && process.isAlive();
    }

    public synchronized Game current() {
        return isRunning() ? current : null;
    }

    /** Identity changes every time a game launches, even when it is the same title. */
    public synchronized Object activeSession() {
        return isRunning() ? process : null;
    }

    /** True while the running game was started through RetroArch (RetroArch mode). */
    public boolean inRetroArch() {
        return inRetroArch && isRunning();
    }

    private volatile java.util.function.BooleanSupplier virtualPads = () -> false;

    /** Plays OpenBased videos (in a video player rather than an emulator), once set. */
    private volatile OpenBased openBased;

    /** Tells RetroArch mode whether the phones are virtual controllers (so it binds their layout). */
    public void setVirtualPads(java.util.function.BooleanSupplier virtualPads) {
        this.virtualPads = virtualPads;
        retroArch.setVirtualPads(virtualPads);
    }

    public void setOpenBased(OpenBased openBased) {
        this.openBased = openBased;
    }

    private Reactions reactions;

    /** Plays reaction videos (in the video player, like OpenBased's). */
    public void setReactions(Reactions reactions) {
        this.reactions = reactions;
    }

    // ---- Choccy Milk: WII-UU's own frontend for RetroArch's cores --------------------------------

    private volatile java.util.function.Consumer<String> choccyStartup = text -> {};
    public void setChoccyStartup(java.util.function.Consumer<String> listener) { choccyStartup = listener; }
    public String choccyStartup() { Choccy.Session s = choccy; return s == null ? "Starting Choccy Milk…" : s.startup(); }
    public Integer changeChoccyVolume(int delta) {
        Choccy.Session session = choccy;
        return session == null ? null : session.changeVolume(delta);
    }

    private volatile Choccy.Screen choccyScreen = (px, w, h, a) -> { };
    private volatile Choccy.Session choccy;

    /** Where Choccy Milk's frames go (WII-UU's window). */
    private volatile java.util.function.BiConsumer<String, Boolean> choccyLook = (f, s) -> { };

    /** Told the picture's upscaler and whether to stretch it to 16:9, before each Choccy Milk game. */
    public void setChoccyLook(java.util.function.BiConsumer<String, Boolean> look) {
        this.choccyLook = look;
    }

    /** Another computer a Choccy Milk game plays on (SplitPlay): its name, the score, and how to start it there. */
    public interface Elsewhere {
        String name();

        /** "9/10 · Superb" */
        String score();

        /** Starts it there (blocks while that computer gets ready): the process, and the core it plays with there. */
        Started start(Game game, Map<String, String> options) throws IOException;
    }

    /** A game started on another computer. */
    public record Started(Process process, String core) {}

    private volatile java.util.function.Function<Game, Elsewhere> elsewhere = g -> null;
    private volatile java.util.function.BiConsumer<String, Integer> speeds = (s, pct) -> { };
    /** games that play here next time (playing elsewhere just failed) */
    private final java.util.Set<Path> hereOnce = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private volatile java.util.function.Supplier<String> lendingTo = () -> null;
    /** the computer the Choccy Milk game plays on (null: this one) */
    private volatile String choccyOn;
    /** the last Choccy Milk game: {name, computer or null, last speed} */
    private volatile Object[] lastChoccy;

    /** The other computer the Choccy Milk game plays on now, or null (this one, or none playing). */
    public String choccyOn() {
        return inChoccy() ? choccyOn : null;
    }

    /** How fast the Choccy Milk game runs (percent of full speed, at the last report), -1 when unknown. */
    public int choccySpeed() {
        Choccy.Session s = choccy;
        return s == null ? -1 : s.speed();
    }

    /** The last Choccy Milk game that ended: {name (String), computer (String, null: this one), speed (Integer, -1: unknown)}. */
    public Object[] lastChoccy() {
        return lastChoccy;
    }

    /** Who this WII-UU plays a game for now (SplitPlay), or null: no game starts here meanwhile. */
    public void setLendingTo(java.util.function.Supplier<String> f) {
        lendingTo = f;
    }

    /** Where a Choccy Milk game plays when not here (null: here). */
    public void setElsewhere(java.util.function.Function<Game, Elsewhere> f) {
        elsewhere = f;
    }

    /** Gets how fast Choccy Milk games run here (console id, percent), every ten seconds while one plays. */
    public void onChoccySpeed(java.util.function.BiConsumer<String, Integer> f) {
        speeds = f;
    }

    /** WII-UU's RetroArch side (its cores, BIOS folder and core options), also for Choccy Milk. */
    public RetroArch retroArch() {
        return retroArch;
    }

    public void setChoccyScreen(Choccy.Screen screen) {
        this.choccyScreen = screen;
    }

    /** True while the running game plays in Choccy Milk (inside WII-UU's window). */
    public boolean inChoccy() {
        return choccy != null && isRunning();
    }

    /**
     * Whether Choccy Milk is on: choccy.enabled when it's set, otherwise whenever RetroArch mode is
     * (it plays what RetroArch would). Set on, it plays every console it has cores for.
     */
    public static boolean choccyOn(Config config) {
        String set = config.get("choccy.enabled", "").trim();
        return set.isEmpty() ? config.getBool("retroarch.enabled", false) : Boolean.parseBoolean(set);
    }

    private boolean choccyMissingSaid;

    /**
     * Whether this game plays in Choccy Milk: it's on, there are cores for the console, and none
     * needed OpenGL before. It needs neither RetroArch (cores come from the libretro buildbot) nor
     * a Java of the user's: without one, it gets its own.
     */
    private boolean choccyFor(Game game) {
        if (!choccyOn(config) || !retroArch.hasCores(game.system())
                || config.getBool("choccy.hardware." + game.system().id(), false)) return false;
        if (Choccy.available() || Choccy.canGetJava()) return true;
        if (!choccyMissingSaid) {                          // on, but can't: say so instead of quietly using something else
            choccyMissingSaid = true;
            System.out.println("[choccy] " + Choccy.unavailable());
            for (Listener l : listeners) l.message(Choccy.unavailable());
        }
        return false;
    }

    private void launchChoccy(Game game, long request) throws LaunchException {
        if (!Choccy.available()) {
            // no Java 22+ here: Choccy Milk gets its own, then the game starts by itself
            Choccy.getJava(() -> {
                if (!Choccy.available()) {
                    for (Listener l : listeners) l.message("Couldn't get Java for Choccy Milk (see the log)");
                    return;
                }
                retryLaunch(game, request);
            });
            throw new LaunchException("Getting Java for Choccy Milk (about 50 MB, once)\u2026 the game starts by itself", true);
        }
        String system = game.system().id();
        boolean localOnly = hereOnce.remove(game.path()) || (system.equals("nds") && DsOnline.enabled(config) || BluetoothLink.multiplayerEnabled(config, system))
                || ChoccyPicture.n64OpenGl(config, system);
        Elsewhere away = localOnly ? null : elsewhere.apply(game);
        if (away != null) {
            startElsewhere(game, away);
            throw new LaunchException("Starting on " + away.name() + " (" + away.score() + ")\u2026", true);
        }
        Path core;
        try {
            core = retroArch.choccyCoreFor(game, () -> retryLaunch(game, request));
        } catch (Cores.Downloading d) {
            throw new LaunchException(d.getMessage(), d.queued());
        }
        if (core == null) throw new LaunchException("No core for " + game.system().name() + " found: install one in RetroArch's Online Updater");
        Path log = config.logDir().resolve(game.system().id() + ".log");
        Choccy.Session session;
        try {
            session = Choccy.play(core, game.path(), config.userHome().resolve("saves").resolve(game.system().id()),
                    retroArch.systemDir(), retroArch.choccyOptions(game.system().id()),
                    (px, w, h, a) -> choccyScreen.frame(px, w, h, a), log);
        } catch (IOException e) {
            throw new LaunchException("Choccy Milk didn't start: " + e.getMessage());
        }
        session.onSpeed(pct -> speeds.accept(game.system().id(), pct));
        begin(game, core, session, log, null);
    }

    /** Starts a Choccy Milk game on another computer (in the background); back to playing here when that fails. */
    private void startElsewhere(Game game, Elsewhere away) {
        Thread t = new Thread(() -> {
            try {
                Started st = away.start(game, retroArch.choccyOptions(game.system().id()));
                Path log = config.logDir().resolve(game.system().id() + ".log");
                Choccy.Session session = Choccy.attach(st.process(), (px, w, h, a) -> choccyScreen.frame(px, w, h, a), log);
                synchronized (this) {
                    if (isRunning()) {                          // something else started meanwhile
                        st.process().destroy();
                        return;
                    }
                }
                begin(game, Path.of(st.core().isEmpty() ? "core" : st.core()), session, log, away.name());
                for (Listener l : listeners) l.message(game.name() + " plays on " + away.name() + " (" + away.score() + ")");
            } catch (Exception e) {
                System.out.println("[split] " + away.name() + ": " + e.getMessage());
                for (Listener l : listeners) l.message("Couldn't play on " + away.name() + " (" + e.getMessage() + "): playing here");
                hereOnce.add(game.path());
                try {
                    launch(game);
                } catch (LaunchException e2) {
                    for (Listener l : listeners) l.message(e2.getMessage());
                }
            }
        }, "split-start");
        t.setDaemon(true);
        t.start();
    }

    /** A Choccy Milk game that started (here, or on the computer named {@code on}): watching it to the end. */
    private void begin(Game game, Path core, Choccy.Session session, Path log, String on) {
        String[] look = retroArch.choccyLook(game, core);
        choccyLook.accept(look[0], !look[1].isEmpty());
        final Process p = session.process();
        session.onStartup(text -> { if (choccy == session) choccyStartup.accept(text); });
        session.onNotice(text -> announcer.announce(text, null, false));
        ChoccyCheevos.start(ra, session, game, new ChoccyCheevos.Events() {
            @Override
            public void found(RaConnect.GameSet set) {
                if (set.warning() != null) {
                    announcer.announce("Achievements off: unsupported version of " + set.title(),
                            "RetroAchievements doesn't support this ROM's version (see the log for which ones work)", false);
                    return;
                }
                announcer.announce("RetroAchievements: " + set.title(), set.unlocked().size() + " of "
                        + set.achievements().size() + " achievements unlocked", false);
            }

            @Override
            public void unlocked(RaConnect.Achievement a, int have, int total, String error) {
                announcer.announce(a.title(), "Achievement unlocked \u00B7 " + a.points() + " points \u00B7 " + have + " of " + total
                        + (error != null ? " (not sent: " + error + ")" : ""), true);
            }
        });
        process = p;
        current = game;
        inRetroArch = false;
        choccy = session;
        choccyOn = on;
        System.out.println("[choccy] " + game.name() + " with " + core.getFileName() + (on == null ? "" : " on " + on));
        long startedAt = System.currentTimeMillis();
        for (Listener l : listeners) l.started(game);
        p.onExit().thenAccept(done -> {
            synchronized (Launcher.this) {
                if (process == done) {
                    process = null;
                    current = null;
                    choccy = null;
                }
            }
            int code = done.exitValue();
            lastChoccy = new Object[]{game.name(), on, session.speed()};
            String why = session.ending() == null ? "" : session.ending();
            if (on != null) {                                  // played on another computer: its own problems stay there
                for (Listener l : listeners) l.exited(game, code, false, log);
                return;
            }
            if (why.contains("needs OpenGL")) {
                // a core that draws with the graphics chip: this console plays in RetroArch from now on
                config.set("choccy.hardware." + game.system().id(), "true");
                config.save();
                System.out.println("[choccy] " + why);
                for (Listener l : listeners) l.exited(game, 0, false, log);
                for (Listener l : listeners) l.message(game.system().name() + " needs OpenGL: it plays in RetroArch instead");
                Thread again = new Thread(() -> {
                    try {
                        Thread.sleep(800);
                        launch(game);
                    } catch (Exception e) {
                        for (Listener l : listeners) l.message(e.getMessage());
                    }
                }, "choccy-to-retroarch");
                again.setDaemon(true);
                again.start();
                return;
            }
            boolean quick = code != 0 && System.currentTimeMillis() - startedAt < 4000;
            boolean early = code != 0 && System.currentTimeMillis() - startedAt < 10000;   // a Pi takes a while to start
            if (early && "n64".equals(game.system().id()) && !retroArch.cores().choccyN64Interpreter()
                    && RetroArch.dynarecCrashed(log, code)) {
                // the N64 recompiler crashed (16 KB memory pages on a Raspberry Pi 5, for one): the interpreter from now on
                config.set("choccy.n64.dynarecFailed", "true");
                config.save();
                String advice = Cores.dynarecAdvice();
                System.out.println("[choccy] " + advice);
                for (Listener l : listeners) l.exited(game, 0, false, log);
                for (Listener l : listeners) l.message(advice);
                Thread again = new Thread(() -> {
                    try {
                        Thread.sleep(1500);
                        launch(game);
                    } catch (Exception e) {
                        for (Listener l : listeners) l.message(e.getMessage());
                    }
                }, "choccy-interpreter");
                again.setDaemon(true);
                again.start();
                return;
            }
            for (Listener l : listeners) l.exited(game, code, quick, log);
        });
    }

    /** Save states of the Choccy Milk game ("save", "load", "slotup", "slotdown", "slotN"); false when none runs. */
    public boolean choccyState(String action) {
        Choccy.Session s = choccy;
        if (s == null) return false;
        String text = s.state(action);
        if (text != null) announcer.announce(text, null, false);
        return true;
    }

    /** The Choccy Milk game's save-state slot, or -1 when none runs. */
    public int choccySlot() {
        Choccy.Session s = choccy;
        return s == null ? -1 : s.slot();
    }

    /** A GamePad touch in normalized coordinates of the full core picture. */
    public void choccyTouch(double x, double y, boolean down) {
        Choccy.Session s = choccy;
        if (s != null) s.pointer(x, y, down);
    }

    /** A button for Choccy Milk; false when it isn't running (then the router does as usual). */
    public boolean choccyButton(int player, PadButton b, boolean down) {
        Choccy.Session s = choccy;
        if (s == null) return false;
        s.button(port(player), b, down);
        return true;
    }

    /** A stick for Choccy Milk (and the d-pad too, on consoles without analog sticks). */
    public boolean choccyStick(int player, int stick, float x, float y) {
        Choccy.Session s = choccy;
        Game g = current;
        if (s == null) return false;
        int port = port(player);
        s.stick(port, stick, x, y);
        if (stick == 0 && g != null && Choccy.stickIsDpad(g.system().id())) {
            s.stickAsDpad(port, x, y);
        }
        return true;
    }

    /** Phones are players 1..8, real controllers -1, -2...: both start at port 0. */
    private static int port(int player) {
        return player > 0 ? player - 1 : Math.max(0, -player - 1);
    }

    public synchronized void launch(Game game) throws LaunchException {
        launch(game, false);
    }

    public synchronized void launchDisc(DvdReader.Entry entry) throws LaunchException {
        if (!Files.exists(entry.game().path())) throw new LaunchException("Insert the disc and scan again.");
        if (entry.kind() == DvdReader.Kind.ROM) launch(entry.game());
        else launch(entry.game(), true, entry);
    }

    public static boolean isVideo(Game game) {
        return OpenBased.handles(game) || Reactions.handles(game) || game != null && game.system() == DvdReader.VIDEO;
    }

    private synchronized void launch(Game game, boolean skipRecomp) throws LaunchException {
        launch(game, skipRecomp, null);
    }

    private void launch(Game game, boolean skipRecomp, DvdReader.Entry disc) throws LaunchException {
        if (isRunning()) throw new LaunchException(current.name() + " is already running");
        String lending = lendingTo.get();
        if (lending != null) throw new LaunchException("This WII-UU is playing a game for " + lending + " right now");
        long request = ++launchRequest;
        boolean video = isVideo(game);
        if (disc == null && !video && BluetoothLink.multiplayerEnabled(config, game.system().id())) {
            if (!retroArch.hasCores(game.system())) throw new LaunchException("No Choccy Milk core for Bluetooth multiplayer on this system.");
            if (!BluetoothLink.supported() || !BluetoothLink.validAddress(BluetoothLink.peer(config)))
                throw new LaunchException("Bluetooth multiplayer requires Linux and a paired peer MAC address.");
            launchChoccy(game, request);
            return;
        }
        if (!skipRecomp && config.getBool("recomp.enabled", true) && RecompManager.candidate(game)) {
            queueRecomp(game, request);
            throw new LaunchException("Checking for a native recomp…", true);
        }
        if (disc == null && !video && choccyFor(game)) {
            launchChoccy(game, request);
            return;
        }
        List<String> cmd = null;
        if (disc != null) {
            if (video) cmd = DvdReader.videoCommand(disc);
            else cmd = resolve(physicalDiscCommand(config.command(game.system()), disc), game.system());
        } else if (Reactions.handles(game)) {
            if (reactions == null) throw new LaunchException("Reaction videos aren't available");
            cmd = reactions.command(game);
        } else if (video) {
            if (openBased == null) throw new LaunchException("OpenBased isn't available");
            cmd = openBased.command(game);
        } else if (retroArch.handles(game.system())) {
            try {
                // after downloading a missing core, start the game by itself
                java.awt.Rectangle where = split.apply(game);
                cmd = retroArch.command(game, () -> retryLaunch(game, request), where);
            } catch (Cores.Downloading d) {
                throw new LaunchException(d.getMessage(), d.queued());
            }
        }
        boolean viaRetroArch = cmd != null && !video && disc == null;
        if (cmd == null) {
            String template = config.command(game.system());
            cmd = expand(template, game);
            if (cmd.isEmpty()) throw new LaunchException("No emulator command set for " + game.system().name());
            cmd = resolve(cmd, game.system());
            cmd = mupenFillsScreen(cmd, screenPixels());
            if (virtualPads.getAsBoolean() && !typesKeys.test(game) && config.getBool("mupen.padBinds", true)) {
                List<String> others = Joysticks.others();
                cmd = mupenPads(cmd, others.isEmpty() ? Math.max(1, Joysticks.own()) : 0);
                if (!others.isEmpty() && isMupen(cmd)) {
                    System.out.println("[n64] controllers besides the phones (" + String.join(", ", others) + "): Mupen64Plus sets them up itself");
                }
            }
        }
        InputPatch patch = null;
        if (!viaRetroArch && !video && typesKeys.test(game)) {
            for (InputPatch ip : inputPatches) {
                if (ip.applies(game, cmd)) {
                    patch = ip;
                    cmd = ip.before(game, cmd);
                    break;
                }
            }
        }
        final InputPatch applied = patch;
        cmd = new ArrayList<>(cmd);
        flatpakApp = flatpakId(cmd);
        macApp = macAppName(cmd);
        // own process group (Linux): closing the game then reaches every process the emulator started
        if (LINUX && onPath("setsid") != null) cmd.add(0, "setsid");

        Path log = config.logDir().resolve(game.system().id() + ".log");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        Path dir = game.path().getParent();
        if (dir != null && Files.isDirectory(dir)) pb.directory(dir.toFile());
        pb.redirectErrorStream(true);
        try {
            Files.createDirectories(log.getParent());
            pb.redirectOutput(log.toFile());
        } catch (IOException e) {
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        }
        final Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            if (applied != null) applied.after();
            if (video) throw new LaunchException("The video player didn't start (\"" + cmd.get(LINUX && cmd.get(0).equals("setsid") ? 1 : 0)
                    + "\"): " + e.getMessage());
            throw new LaunchException(game.system().emulator() + " is not installed (\"" + cmd.get(LINUX && cmd.get(0).equals("setsid") ? 1 : 0)
                    + "\"). " + (LINUX ? "Run: wiiuu-emulators --only " + EMU_DIRS.getOrDefault(game.system().emulator(), "?") + "  or set" : "Set")
                    + " the emulator in Settings (F1).");
        }
        process = p;
        current = game;
        inRetroArch = viaRetroArch;
        if (viaRetroArch) System.out.println("[retroarch] " + game.name() + " with " + Path.of(cmd.get(cmd.indexOf("-L") + 1)).getFileName());
        long startedAt = System.currentTimeMillis();
        for (Listener l : listeners) l.started(game);
        p.onExit().thenAccept(done -> {
            synchronized (Launcher.this) {
                if (process == done) {
                    process = null;
                    current = null;
                }
            }
            if (applied != null) applied.after();        // give the user's own controller settings back
            int code = done.exitValue();
            boolean quick = code != 0 && System.currentTimeMillis() - startedAt < 4000;
            for (Listener l : listeners) l.exited(game, code, quick, log);
        });
    }

    /** Download/prepare outside the UI thread, respecting stop() and newer launch requests. */
    private void queueRecomp(Game game, long request) {
        Path home = config.userHome().resolve("recomps");
        Thread t = new Thread(() -> {
            RecompManager.Prepared prepared = null;
            String problem = null;
            try {
                prepared = recomps.prepare(game, home, text -> {
                    synchronized (Launcher.this) {
                        if (request == launchRequest)
                            for (Listener l : listeners) l.message(text);
                    }
                }, choices -> chooseRecomp(game, request, choices));
            } catch (RecompManager.Cancelled e) {
                return;
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                problem = e.getMessage();
                System.out.println("[recomp] " + e);
            }
            synchronized (Launcher.this) {
                if (request != launchRequest || isRunning()) return;
                if (lendingTo.get() != null) {
                    for (Listener l : listeners) l.message("This WII-UU is playing a game for another device");
                    return;
                }
                if (prepared != null && config.getBool("recomp.enabled", true)) {
                    try {
                        startRecomp(game, prepared);
                        return;
                    } catch (IOException e) {
                        problem = e.getMessage();
                    }
                }
                if (problem != null)
                    for (Listener l : listeners) l.message("Recomp unavailable (" + problem + "): using emulator");
                try {
                    launch(game, true);
                } catch (LaunchException e) {
                    for (Listener l : listeners) l.message(e.getMessage());
                }
            }
        }, "recomp-setup");
        t.setDaemon(true);
        t.start();
    }

    private volatile java.util.function.BiFunction<Game, List<RecompManager.Port>,
            java.util.concurrent.CompletableFuture<String>> recompPicker =
            (game, choices) -> java.util.concurrent.CompletableFuture.completedFuture(choices.get(0).id());

    /** The menu presents choices on its own canvas; the setup worker waits, never the UI thread. */
    public void setRecompPicker(java.util.function.BiFunction<Game, List<RecompManager.Port>,
            java.util.concurrent.CompletableFuture<String>> picker) {
        recompPicker = java.util.Objects.requireNonNull(picker);
    }

    private synchronized boolean validRecompRequest(long request) {
        return request == launchRequest && !isRunning();
    }

    private String chooseRecomp(Game game, long request, List<RecompManager.Port> choices) {
        if (!validRecompRequest(request)) return null;
        var answer = recompPicker.apply(game, choices);
        try {
            while (validRecompRequest(request)) {
                try {
                    String selected = answer.get(200, TimeUnit.MILLISECONDS);
                    return validRecompRequest(request) ? selected : null;
                } catch (java.util.concurrent.TimeoutException ignored) {
                    // A stop or newer launch request cancels the visible menu as well.
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.CancellationException e) {
            System.out.println("[recomp] picker: " + e);
        } finally {
            answer.complete(null);
        }
        return null;
    }

    private void startRecomp(Game game, RecompManager.Prepared prepared) throws IOException {
        List<String> cmd = new ArrayList<>();
        if (LINUX && onPath("setsid") != null) cmd.add("setsid");
        cmd.add(prepared.executable().toString());
        Path log = config.logDir().resolve("recomp-" + game.system().id() + ".log");
        Files.createDirectories(log.getParent());
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(prepared.directory().toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        pb.environment().putAll(prepared.environment());
        Process p = pb.start();
        flatpakApp = null;
        macApp = null;
        inRetroArch = false;
        process = p;
        current = game;
        System.out.println("[recomp] " + game.name() + " with " + prepared.executable());
        long startedAt = System.currentTimeMillis();
        for (Listener l : listeners) l.started(game);
        p.onExit().thenAccept(done -> {
            synchronized (Launcher.this) {
                if (process == done) {
                    process = null;
                    current = null;
                }
            }
            int code = done.exitValue();
            for (Listener l : listeners) l.exited(game, code,
                    code != 0 && System.currentTimeMillis() - startedAt < 4000, log);
        });
    }

    private synchronized void retryLaunch(Game game, long request) {
        if (request != launchRequest) return;
        try {
            launch(game, true);
        } catch (LaunchException e) {
            for (Listener l : listeners) l.message(e.getMessage());
        }
    }

    /** Asks the emulator to quit, then force-kills it (and everything it started) if it refuses. */
    public void stop() {
        stop(false);
    }

    /** @param wait block until the emulator is gone (used when WII-UU itself quits) */
    public void stop(boolean wait) {
        Process p;
        String flatpak, mac;
        synchronized (this) {
            launchRequest++;
            p = process;
            flatpak = flatpakApp;
            mac = macApp;
        }
        if (p == null || !p.isAlive()) return;
        Choccy.Session s = choccy;
        if (s != null) {
            // Choccy Milk saves first, then stops; only if it doesn't, it's stopped like any other
            Runnable gently = () -> {
                s.quit();
                try {
                    if (p.waitFor(3, TimeUnit.SECONDS)) return;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (p.pid() > 0) signalTree(p, p.pid(), null, null, true);
                else p.destroy();                               // a game on another computer: just hang up
            };
            if (wait) gently.run();
            else {
                Thread t = new Thread(gently, "choccy-stop");
                t.setDaemon(true);
                t.start();
            }
            return;
        }
        long pid = p.pid();
        // Emulators that fork or show an "are you sure?" dialog survive a plain destroy(), so signal
        // the whole process group / tree, and force it after a grace period.
        signalTree(p, pid, flatpak, mac, false);
        Runnable force = () -> {
            try {
                p.waitFor(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            signalTree(p, pid, flatpak, mac, true);
        };
        if (wait) {
            force.run();
            try {
                p.waitFor(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        } else {
            Thread t = new Thread(force, "emulator-kill");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void signalTree(Process p, long pid, String flatpak, String macApp, boolean force) {
        List<ProcessHandle> tree = p.descendants().toList();
        if (macApp != null) {
            if (!force) {
                // like Cmd+Q, so the emulator can save and shut down cleanly
                quietly("osascript", "-e", "tell application \"" + macApp.replace("\"", "") + "\" to quit");
            }
            // the app's real process, found by the executable inside its .app bundle
            quietly("pkill", force ? "-KILL" : "-TERM", "-f", "/" + macApp + ".app/Contents/MacOS/");
        }
        if (LINUX || MAC) {
            // negative pid = the whole process group created by setsid
            quietly("kill", force ? "-KILL" : "-TERM", "--", "-" + pid);
        } else if (WINDOWS) {
            if (force) quietly("taskkill", "/PID", Long.toString(pid), "/T", "/F");
            else quietly("taskkill", "/PID", Long.toString(pid), "/T");
        }
        if (flatpak != null) quietly("flatpak", "kill", flatpak);   // the flatpak client isn't the emulator
        for (ProcessHandle h : tree) {
            if (force) h.destroyForcibly();
            else h.destroy();
        }
        if (force) p.destroyForcibly();
        else p.destroy();
    }

    private static void quietly(String... cmd) {
        try {
            new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start().waitFor(3, TimeUnit.SECONDS);
        } catch (IOException ignored) {
            // tool not available on this system
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Last meaningful line of the emulator's log, for error messages. */
    public static String lastLogLine(Path log) {
        try {
            List<String> lines = Files.readAllLines(log);
            for (int i = lines.size() - 1; i >= 0; i--) {
                String l = lines.get(i).trim();
                if (!l.isEmpty() && !l.startsWith("ALSA lib")) return l.length() > 160 ? l.substring(0, 160) + "..." : l;
            }
        } catch (IOException | RuntimeException ignored) {
            // no log
        }
        return null;
    }

    // ---- finding emulators ----------------------------------------------------------------

    private static final String OS_NAME = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
    private static final boolean WINDOWS = OS_NAME.contains("win");
    private static final boolean MAC = OS_NAME.contains("mac");
    private static final boolean LINUX = !WINDOWS && !MAC;

    /** emulator name -> folder used by wiiuu-emulators */
    static final Map<String, String> EMU_DIRS = Map.ofEntries(
            Map.entry("Dolphin", "dolphin"), Map.entry("Cemu", "cemu"), Map.entry("Ryujinx", "ryujinx"),
            Map.entry("Azahar", "azahar"), Map.entry("DuckStation", "duckstation"), Map.entry("PCSX2", "pcsx2"),
            Map.entry("RPCS3", "rpcs3"), Map.entry("shadPS4", "shadps4"), Map.entry("PPSSPP", "ppsspp"),
            Map.entry("mGBA", "mgba"), Map.entry("melonDS", "melonds"), Map.entry("Snes9x", "snes9x"),
            Map.entry("Flycast", "flycast"), Map.entry("Mupen64Plus", "mupen64plus"), Map.entry("Mednafen", "mednafen"),
            Map.entry("Mesen", "fceux"));
    /** emulator name -> Flathub id */
    private static final Map<String, String> FLATPAKS = Map.ofEntries(
            Map.entry("Dolphin", "org.DolphinEmu.dolphin-emu"), Map.entry("Cemu", "info.cemu.Cemu"),
            Map.entry("Ryujinx", "io.github.ryubing.Ryujinx"), Map.entry("Azahar", "org.azahar_emu.Azahar"),
            Map.entry("DuckStation", "org.duckstation.DuckStation"), Map.entry("PCSX2", "net.pcsx2.PCSX2"),
            Map.entry("RPCS3", "net.rpcs3.RPCS3"), Map.entry("shadPS4", "net.shadps4.shadPS4"),
            Map.entry("PPSSPP", "org.ppsspp.PPSSPP"), Map.entry("mGBA", "io.mgba.mGBA"),
            Map.entry("melonDS", "net.kuribo64.melonDS"), Map.entry("Snes9x", "com.snes9x.Snes9x"),
            Map.entry("Flycast", "org.flycast.Flycast"));
    /** emulator name -> other program names it is installed under */
    private static final Map<String, List<String>> ALIASES = Map.ofEntries(
            Map.entry("Dolphin", List.of("dolphin-emu", "Dolphin", "dolphin")),
            Map.entry("Cemu", List.of("cemu", "Cemu")), Map.entry("Ryujinx", List.of("Ryujinx", "ryujinx")),
            Map.entry("Azahar", List.of("azahar", "azahar-qt", "citra-qt")),
            Map.entry("DuckStation", List.of("duckstation-qt", "duckstation")), Map.entry("PCSX2", List.of("pcsx2-qt", "pcsx2")),
            Map.entry("RPCS3", List.of("rpcs3")), Map.entry("PPSSPP", List.of("PPSSPPSDL", "ppsspp", "PPSSPPQt")),
            Map.entry("mGBA", List.of("mgba-qt", "mgba")), Map.entry("melonDS", List.of("melonDS", "melonds")),
            Map.entry("Snes9x", List.of("snes9x-gtk", "snes9x")), Map.entry("Mesen", List.of("Mesen", "mesen")));

    /**
     * If the configured program isn't installed, look for the emulator elsewhere: other program
     * names, the wiiuu-emulators folder, Flatpak, and AppImages in ~/Applications.
     */
    List<String> resolve(List<String> cmd, GameSystem system) {
        List<String> out = new ArrayList<>(cmd);
        String prog = out.get(0);
        if (prog.equals("flatpak") || prog.equals("open") || new File(prog).canExecute() || onPath(prog) != null) return out;
        String emu = system.emulator();
        List<String> args = out.subList(1, out.size());
        for (String alias : ALIASES.getOrDefault(emu, List.of())) {
            String found = onPath(alias);
            if (found != null) return join(found, args);
        }
        String dir = EMU_DIRS.get(emu);
        if (dir != null) {
            String data = System.getenv("XDG_DATA_HOME");
            Path base = data != null && !data.isBlank() ? Path.of(data) : Path.of(System.getProperty("user.home"), ".local", "share");
            Path run = base.resolve("wiiuu-emulators").resolve("emulators").resolve(dir).resolve("run");
            if (Files.isExecutable(run)) return join(run.toString(), args);
        }
        String flatpak = FLATPAKS.get(emu);
        if (flatpak != null && onPath("flatpak") != null) {
            try {
                Process p = new ProcessBuilder("flatpak", "info", flatpak).redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    List<String> f = new ArrayList<>(List.of("flatpak", "run", flatpak));
                    f.addAll(args);
                    return f;
                }
            } catch (IOException | InterruptedException ignored) {
                // no flatpak
            }
        }
        File[] apps = new File(System.getProperty("user.home"), "Applications").listFiles();
        if (apps != null) {
            for (File f : apps) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.endsWith(".appimage") && n.contains(emu.toLowerCase(java.util.Locale.ROOT)) && f.canExecute()) {
                    return join(f.getAbsolutePath(), args);
                }
            }
        }
        return out;   // not found: starting it fails with a helpful message
    }

    private static List<String> join(String prog, List<String> args) {
        List<String> l = new ArrayList<>();
        l.add(prog);
        l.addAll(args);
        return l;
    }

    /**
     * Mupen64Plus draws at its configured size (640x480 unless changed), fullscreen or not, so the
     * game sat small in a corner or in a little window. Unless the command sets a size, give it
     * the screen's: {@code --resolution WxH} right after the program.
     */
    /** Whether this runs Mupen64Plus (its program, not one of its libraries or folders). */
    static boolean isMupen(List<String> cmd) {
        for (String arg : cmd) {
            String name = arg.substring(Math.max(arg.lastIndexOf('/'), arg.lastIndexOf('\\')) + 1).toLowerCase(java.util.Locale.ROOT);
            if (name.equals("mupen64plus") || name.equals("mupen64plus.exe") || name.startsWith("mupen64plus-ui-console")) return true;
            if (arg.endsWith("/mupen64plus/run") || arg.endsWith("\\mupen64plus\\run")) return true;   // wiiuu-emulators' wrapper
        }
        return false;
    }

    /**
     * The phones' layout for Mupen64Plus' SDL input plugin, as --set options before the ROM: WII-UU's
     * virtual pad is an Xbox 360 pad with buttons by position (A east, B south, X north, Y west), so
     * the plugin's own "Microsoft X-Box 360 pad" profile, made for a real one, puts N64 A on the
     * phone's B and nothing on its A. SDL numbers the pad's buttons in key-code order (south 0, east
     * 1, north 2, west 3, L 4, R 5, - 6, + 7, home 8, L3 9, R3 10) and its axes X 0, Y 1, ZL 2, RX 3,
     * RY 4, ZR 5; the triggers rest at the negative end.
     *
     * <p>N64 A / B on the phone's A / B, Z on ZL, L / R on L / R (and ZR), Start on +, the C buttons on
     * the right stick and also C-up on X and C-left on Y, the analog stick on the left stick.
     * {@code pads} = 0: another controller is plugged in, so the plugin goes back to setting up
     * every controller itself (the settings are saved, so a layout from an earlier game would stay).
     */
    static List<String> mupenPads(List<String> cmd, int pads) {
        if (!isMupen(cmd) || cmd.isEmpty()) return cmd;
        List<String> set = new ArrayList<>();
        for (int n = 1; n <= 4; n++) {
            String s = "Input-SDL-Control" + n;
            if (pads == 0) {
                set.addAll(List.of("--set", s + "[mode]=2"));
                continue;
            }
            boolean on = n <= pads;
            String[][] p = {
                    {"version", "2"}, {"mode", "0"}, {"device", on ? Integer.toString(n - 1) : "-1"}, {"name", ""},
                    {"plugged", on ? "True" : "False"}, {"plugin", "2"}, {"mouse", "False"},
                    {"AnalogDeadzone", "4096,4096"}, {"AnalogPeak", "32768,32768"},
                    {"DPad R", "hat(0 Right)"}, {"DPad L", "hat(0 Left)"}, {"DPad D", "hat(0 Down)"}, {"DPad U", "hat(0 Up)"},
                    {"Start", "button(7)"}, {"Z Trig", "axis(2+)"}, {"A Button", "button(1)"}, {"B Button", "button(0)"},
                    {"C Button R", "axis(3+,24000)"}, {"C Button L", "button(3) axis(3-,24000)"},
                    {"C Button D", "axis(4+,24000)"}, {"C Button U", "button(2) axis(4-,24000)"},
                    {"R Trig", "button(5) axis(5+)"}, {"L Trig", "button(4)"},
                    {"Mempak switch", ""}, {"Rumblepak switch", ""},
                    {"X Axis", "axis(0-,0+)"}, {"Y Axis", "axis(1-,1+)"}};
            for (String[] kv : p) set.addAll(List.of("--set", s + "[" + kv[0] + "]=" + kv[1]));
        }
        List<String> out = new ArrayList<>(cmd);
        out.addAll(out.size() - 1, set);                          // the ROM stays last
        return out;
    }

    static List<String> mupenFillsScreen(List<String> cmd, java.awt.Dimension screen) {
        if (screen == null || cmd.contains("--resolution")) return cmd;
        for (int i = 0; i < cmd.size(); i++) {
            String arg = cmd.get(i);
            String name = arg.substring(Math.max(arg.lastIndexOf('/'), arg.lastIndexOf('\\')) + 1).toLowerCase(java.util.Locale.ROOT);
            if (!name.startsWith("mupen64plus") || name.endsWith(".so") || name.contains(".so.") || name.endsWith(".dll")) continue;
            List<String> out = new ArrayList<>(cmd);
            out.addAll(i + 1, List.of("--resolution", screen.width + "x" + screen.height));
            return out;
        }
        return cmd;
    }

    /** The main screen's size in real pixels (whatever the display scaling), or null without one. */
    private static java.awt.Dimension screenPixels() {
        try {
            if (java.awt.GraphicsEnvironment.isHeadless()) return null;
            java.awt.DisplayMode m = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDisplayMode();
            return m.getWidth() >= 320 && m.getHeight() >= 240 ? new java.awt.Dimension(m.getWidth(), m.getHeight()) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "open -W -a Dolphin --args ..." -> "Dolphin" (null for anything else). */
    static String macAppName(List<String> cmd) {
        if (!MAC || cmd.isEmpty() || !(cmd.get(0).equals("open") || cmd.get(0).endsWith("/open"))) return null;
        for (int i = 1; i + 1 < cmd.size(); i++) {
            if (cmd.get(i).equals("--args")) break;
            if (cmd.get(i).equals("-a")) {
                String app = cmd.get(i + 1);
                int slash = app.lastIndexOf('/');
                if (slash >= 0) app = app.substring(slash + 1);          // "/Applications/Dolphin.app"
                return app.endsWith(".app") ? app.substring(0, app.length() - 4) : app;
            }
        }
        return null;
    }

    private static String flatpakId(List<String> cmd) {
        if (cmd.size() < 3 || !cmd.get(0).endsWith("flatpak") || !cmd.get(1).equals("run")) return null;
        for (int i = 2; i < cmd.size(); i++) if (!cmd.get(i).startsWith("-")) return cmd.get(i);
        return null;
    }

    static String onPath(String name) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            for (String ext : WINDOWS ? new String[]{"", ".exe", ".cmd", ".bat"} : new String[]{""}) {
                File f = new File(dir, name + ext);
                if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
            }
        }
        return null;
    }

    /** Splits a command template into arguments (honouring quotes) and fills in placeholders. */
    static List<String> expand(String template, Game game) {
        List<String> out = new ArrayList<>();
        for (String tok : tokenize(template)) {
            out.add(tok.replace("{rom}", game.path().toAbsolutePath().toString())
                    .replace("{dir}", String.valueOf(game.path().toAbsolutePath().getParent()))
                    .replace("{name}", game.name()));
        }
        return out;
    }

    /** PCSX2 expects a host drive option before any positional arguments. */
    static List<String> physicalDiscCommand(String template, DvdReader.Entry disc) throws LaunchException {
        List<String> command = expand(template, disc.game());
        if (command.isEmpty()) throw new LaunchException("Set the PCSX2 command in Settings to play this disc.");
        command.removeIf(disc.game().path().toAbsolutePath().toString()::equals);
        int separator = command.lastIndexOf("--");
        if (separator >= 0 && separator == command.size() - 1) command.remove(separator);
        command.add("-disc");
        String device = disc.device();
        command.add(device.matches("[A-Za-z]:") ? device + "\\" : device);
        return command;
    }

    static List<String> tokenize(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inToken = false;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                else cur.append(c);
            } else if (c == '"' || c == '\'') {
                quote = c;
                inToken = true;
            } else if (Character.isWhitespace(c)) {
                if (inToken) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    inToken = false;
                }
            } else {
                cur.append(c);
                inToken = true;
            }
        }
        if (inToken) out.add(cur.toString());
        return out;
    }
}
