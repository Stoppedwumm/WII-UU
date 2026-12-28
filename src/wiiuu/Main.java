package wiiuu;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import wiiuu.core.Config;
import wiiuu.core.Game;
import wiiuu.core.IntegrationApi;
import wiiuu.core.Launcher;
import wiiuu.core.Library;
import wiiuu.core.Updater;
import wiiuu.input.InputRouter;
import wiiuu.input.KeyMap;
import wiiuu.input.VirtualPads;
import wiiuu.net.DsuServer;
import wiiuu.net.GamepadServer;
import wiiuu.screen.AudioStreamer;
import wiiuu.screen.DisplaySleep;
import wiiuu.screen.ScreenStreamer;
import wiiuu.screen.SystemVolume;
import wiiuu.ui.MenuView;
import wiiuu.ui.SettingsScreen;
import wiiuu.ui.UserSelectScreen;
import wiiuu.ui.VolumeOverlay;

/** WII-UU: a Wii U styled emulator launcher with a phone-as-GamePad web server. */
public final class Main implements MenuView.Actions, GamepadServer.Host, Launcher.Listener {
    /** Canonical target release. Build scripts and legacy version checks read this declaration. */
    public static final String VERSION = "3.0.0";
    /** Exact installed version, including beta/run identity from the packaged metadata. */
    public static final String BUILD_VERSION = wiiuu.core.BuildInfo.version();

    private final Config config;
    private final wiiuu.core.CopyParty copyParty;
    private final Library library;
    private final Launcher launcher;
    private final wiiuu.core.OpenBased openBased;
    /** split screens for DS/3DS in RetroArch mode: top on the TV, bottom on the phone */
    private final wiiuu.screen.DualScreen dual;
    /** reasons for no split screens already shown this session (each once) */
    private final java.util.Set<String> shownSplitProblem = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final InputRouter router;
    private final DisplaySleep displaySleep = new DisplaySleep();
    private final VolumeOverlay volumeOverlay = new VolumeOverlay();
    /** A single reader of the physical controllers survives the pre-login to menu transition. */
    private StartupPads startupPads;

    private static final class StartupPads implements wiiuu.input.PadSink {
        private volatile wiiuu.input.PadSink target;
        private wiiuu.input.LocalPads reader;
        StartupPads(wiiuu.input.PadSink target) { this.target = target; }
        void use(wiiuu.input.PadSink next) { target = next; }
        void setConfirmEast(boolean confirmEast) {
            if (reader != null) reader.setConfirmEast(confirmEast);
        }
        @Override public void button(int player, wiiuu.input.PadButton button, boolean down) {
            wiiuu.input.PadSink current = target;
            if (current != null) current.button(player, button, down);
        }
        @Override public void stick(int player, int stick, float x, float y) {
            wiiuu.input.PadSink current = target;
            if (current != null) current.stick(player, stick, x, y);
        }
        @Override public void releaseAll(int player) {
            wiiuu.input.PadSink current = target;
            if (current != null) current.releaseAll(player);
        }
    }
    private GamepadServer server;
    /** Xbox uses WII-UU's live player assignments and post-remap button states. */
    @Override public List<java.util.Map<String, Object>> xboxControllerFrames() {
        GamepadServer current = server;
        return current == null ? List.of() : current.cloudControllerFrames();
    }

    private DsuServer dsuServer;
    private volatile VirtualPads vpads;
    private volatile ScreenStreamer screen;
    /** macOS: whether WII-UU may press keys (Accessibility); null = not checked yet */
    private volatile Boolean macKeysAllowed;
    private boolean macKeysPrompted;
    private JFrame frame;
    private volatile MenuView view;

    private Main(Config config) {
        this.config = config;
        this.copyParty = new wiiuu.core.CopyParty(config.home());
        Runtime.getRuntime().addShutdownHook(new Thread(copyParty::close, "copyparty-cleanup"));
        Runtime.getRuntime().addShutdownHook(new Thread(displaySleep::close, "display-wake"));
        this.library = new Library(config);
        this.launcher = new Launcher(config);
        this.openBased = new wiiuu.core.OpenBased(config, library);
        launcher.setOpenBased(openBased);
        this.reactions = new wiiuu.core.Reactions(config, library);
        this.scraper = new wiiuu.core.Scraper(config);
        this.achievements = new wiiuu.core.Achievements(config);
        wiiuu.ui.IdleArt.setSource(this::idleArt);
        launcher.setReactions(reactions);
        launcher.addListener(reactions);
        launcher.addListener(openBased);
        this.router = new InputRouter(new KeyMap(config),
                () -> launcher.isRunning() || wiiuu.core.PluginStore.externalRunning(config));
        SystemVolume volume = new SystemVolume(level -> SwingUtilities.invokeLater(() -> volumeOverlay.show(frame, level)));
        router.setVolumeGesture(this::volumeContext, points -> {
            Object session = volumeContext();
            SwingUtilities.invokeLater(() -> {
                if (session == null || session != volumeContext()) return;
                if (launcher.activeSession() == session) {
                    Integer level = launcher.changeChoccyVolume(points);
                    if (level != null) {
                        volumeOverlay.showIn(frame, level);
                        return;
                    }
                } else if (view != null && view.changePlaybackVolume(points, volumeOverlay::showIn)) {
                    return;
                }
                volume.turn(points);
            });
        });
        // type each emulator's own default keys (Dolphin, PPSSPP, mGBA, melonDS, ...), so nothing needs mapping
        router.setKeyProfile(() -> {
            Game g = launcher.current();
            if (g == null || launcher.inRetroArch()) return null;     // RetroArch is given WII-UU's own keys
            return KeyMap.profileFor(g.system().id(), config.command(g.system()));
        });
        // Typing keys into emulators is the fallback for when real virtual controllers aren't available:
        // input.keys = auto (default: only without virtual pads) | on | off; system.<id>.keys overrides.
        router.setKeysEnabled(() -> !wiiuu.core.PluginStore.externalRunning(config) && typesKeysFor(launcher.current()));
        // Choccy Milk plays inside WII-UU: the pads go straight to it (HOME: back to the menu)
        router.setPadSink(new InputRouter.PadSink() {
            @Override
            public boolean button(int player, wiiuu.input.PadButton b, boolean down) {
                MenuView current = view;
                if (current != null && current.embeddedButton(player, b, down)) return true;
                // HOME also ends a video (mpv, VLC...), the only way out with just a controller
                Game g = launcher.current();
                boolean video = Launcher.isVideo(g);
                if (b == wiiuu.input.PadButton.HOME && (launcher.inChoccy() || video)) {
                    if (down) closeGame();
                    return true;
                }
                if (!launcher.inChoccy()) return false;
                return launcher.choccyButton(player, b, down);
            }

            @Override
            public boolean stick(int player, int stick, float x, float y) {
                MenuView current = view;
                if (current != null && current.embeddedStick(player, stick, x, y)) return true;
                return launcher.inChoccy() && launcher.choccyStick(player, stick, x, y);
            }
        });
        launcher.setTypesKeys(this::typesKeysFor);
        launcher.addListener(this);
        wiiuu.screen.WinScript.setDir(config.home().resolve("bin"));
        wiiuu.screen.VirtualDisplay.recover(config);
        dual = new wiiuu.screen.DualScreen(config);
        // the TV's area is taken before the displays change (it's where WII-UU's window is)
        launcher.setSplit(g -> {
            java.awt.Rectangle r = dual.prepare(g, frame == null ? null : frame.getGraphicsConfiguration().getBounds());
            String why = dual.problem();
            if (r == null && why != null && shownSplitProblem.add(why)) {
                // say it where it's seen: RetroArch covers the TV, so on the phone too
                String msg = "Both DS screens stay on the TV: " + why.replace("; the TV shows both screens", "");
                if (server != null) server.notice(msg);
                SwingUtilities.invokeLater(() -> view.showToast(msg));
            }
            return r;
        });
        Runtime.getRuntime().addShutdownHook(new Thread(dual::end, "split-cleanup"));
    }

    private Object volumeContext() {
        Object game = launcher.activeSession();
        if (game != null) return game;
        MenuView current = view;
        Object app = current == null ? null : current.volumeContext();
        return app != null ? app : wiiuu.core.PluginStore.runningSession(config);
    }

    /** Whether WII-UU types keys into this game's emulator (else the phone is a virtual controller or DSU). */
    private boolean typesKeysFor(Game g) {
        if (g == null) return true;
        // video players only know keys
        if (Launcher.isVideo(g)) return config.getBool("system.openbased.keys", true);
        if (wiiuu.core.Buzz.active(config, g)) return true;       // PCSX2's Buzz! buzzers are bound to keys
        String perSystem = config.get("system." + g.system().id() + ".keys", null);
        if (perSystem != null) return Boolean.parseBoolean(perSystem.trim());
        return switch (config.get("input.keys", "auto").trim().toLowerCase()) {
            case "on", "true" -> true;
            case "off", "false" -> false;
            default -> vpads == null || !vpads.usable();
        };
    }

    public static void main(String[] args) throws Exception {
        // the phone server sends small packets at once (read when the HTTP server first loads)
        System.setProperty("sun.net.httpserver.nodelay", "true");
        Path home = Config.defaultHome();
        Boolean fullscreen = null;
        Integer port = null;
        boolean noServer = false, setup = false, noIntro = false, appliance = false, oemSettings = false;
        boolean oemSelfTest = false;
        String snapshot = null, snapshotView = "home", requestedUser = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--fullscreen" -> fullscreen = true;
                case "--windowed" -> fullscreen = false;
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--no-server" -> noServer = true;
                case "--home" -> home = Paths.get(args[++i]);
                case "--user" -> requestedUser = args[++i];
                case "--list-users" -> {
                    for (Config.Users.Profile p : Config.Users.list(home))
                        System.out.println(p.id() + "\t" + p.name());
                    return;
                }
                case "--snapshot" -> snapshot = args[++i];
                case "--snapshot-view" -> snapshotView = args[++i];
                case "--write-icon" -> {
                    String out = args[++i];
                    // .ico (Windows shortcuts, several sizes) or .png
                    if (out.toLowerCase(java.util.Locale.ROOT).endsWith(".ico")) writeIco(Paths.get(out));
                    else ImageIO.write(appIcon(256), "png", Paths.get(out).toFile());
                    return;
                }
                case "--upgrade", "--check-update" -> {
                    System.exit(cliUpgrade(new Config(home), args[i].equals("--upgrade")));
                }
                case "--split-check" -> {
                    wiiuu.screen.VirtualDisplay.check(new Config(home));
                    return;
                }
                case "--install-virtual-display" -> {
                    System.out.println(wiiuu.screen.VirtualDisplay.installWindows(new Config(home)));
                    return;
                }
                case "--virtual-display-off" -> {
                    // after installing the virtual display driver: keep the desktop as it was until a game needs it
                    int n = wiiuu.screen.VirtualDisplay.switchOffVirtual(new Config(home));
                    System.out.println(n > 0 ? "Virtual display switched off (WII-UU switches it on for split DS/3DS screens)" : "No virtual display was on");
                    return;
                }
                case "--changelog" -> {
                    // all of it, or only what's newer than a version: --changelog 1.9.0
                    String since = i + 1 < args.length && args[i + 1].matches("\\d+(\\.\\d+)*") ? args[++i] : null;
                    System.out.println(wiiuu.core.Changelog.text(wiiuu.core.Changelog.bundled().between(since, null)));
                    return;
                }
                case "--theme-check" -> {
                    System.exit(themeCheck(new Config(home), i + 1 < args.length ? args[++i] : null));
                }
                case "--scrape" -> {
                    System.exit(cliScrape(new Config(home)));
                }
                case "--theme-reference" -> {
                    System.out.print(wiiuu.ui.Themes.reference());
                    return;
                }
                case "--build-info" -> {
                    System.out.println(wiiuu.core.BuildInfo.description());
                    System.out.println("Built: " + wiiuu.core.BuildInfo.builtAt() + " · " + wiiuu.core.BuildInfo.branch());
                    return;
                }
                case "--version" -> {
                    System.out.println("WII-UU " + BUILD_VERSION);
                    return;
                }
                case "--help", "-h" -> {
                    System.out.println("""
                            WII-UU %s - Wii U style emulator launcher
                              --fullscreen / --windowed   override the saved window mode
                              --port N                    GamePad web server port (default 8080)
                              --no-server                 do not start the phone GamePad server
                              --home DIR                  settings folder (default ~/.wiiuu)
                              --user ID                   select a local WII-UU user without prompting
                              --list-users                 list profile IDs and names
                              --build-info               show channel, commit and build date
                              --check-update / --upgrade  check for / install a newer version (with its notes)
                              --changelog [VERSION]       what changed (since VERSION)
                              --appliance                 start fullscreen without first-run or update prompts
                              --setup                     start with the setup guide (after the first-boot intro)
                              --no-intro                  with --setup: straight to the guide, no intro
                              --scrape                    find covers online for the games that have none
                              --theme-check FILE|NAME     check a theme (.wtheme) and show its colours
                              --theme-reference           everything the theme language knows
                              --fps                       print the menu's frame rate (every two seconds)
                              --install-virtual-display   Windows: install the virtual display (split DS/3DS screens)
                              --virtual-display-off       Windows: switch the virtual display off (split screens)
                            Keys: arrows move, Enter opens, Esc back, F1 settings, F2 GamePad, F5 refresh,
                                  F11 fullscreen, Ctrl+Q closes a running game.""".formatted(BUILD_VERSION));
                    return;
                }
                case "--appliance" -> appliance = true;
                case "--oem-settings" -> oemSettings = true;
                case "--oem-self-test" -> oemSelfTest = true;
                case "--setup" -> setup = true;
                case "--no-intro" -> noIntro = true;
                case "--fps" -> System.setProperty("wiiuu.fps", "true");
                default -> {
                    // -Dname=value after "wiiuu" (the launcher passes it here, not to Java)
                    int eq = args[i].indexOf('=');
                    if (args[i].startsWith("-D") && eq > 2) System.setProperty(args[i].substring(2, eq), args[i].substring(eq + 1));
                    else if (args[i].startsWith("-D") && args[i].length() > 2) System.setProperty(args[i].substring(2), "true");
                    else System.err.println("Ignoring unknown option " + args[i]);
                }
            }
        }
        // Process USB demo reset/restore before opening any settings, databases or plugin files.
        wiiuu.core.DemoDevice.applyPending(home);
        StartupPads preLoginPads = null;
        if (requestedUser != null) {
            // Explicit CLI selection remains useful for automated launchers and unattended tests.
            Config.Users.select(home, requestedUser);
        } else if (!oemSelfTest && !oemSettings && snapshot == null && !GraphicsEnvironment.isHeadless()
                && Config.Users.chooserRequired(home)) {
            // Gate the launch BEFORE constructing Main, scanning games or starting user-bound services.
            // The previous JOptionPane did not accept gamepad input and sat outside the WII-UU UI.
            Config loginSettings = new Config(home);
            InputRouter loginRouter = new InputRouter(new KeyMap(loginSettings), () -> false);
            preLoginPads = new StartupPads(loginRouter);
            // LocalPads works on Linux; the same reader is handed to the real menu after selection.
            wiiuu.input.LocalPads loginPads = new wiiuu.input.LocalPads(preLoginPads,
                    "east".equalsIgnoreCase(loginSettings.get("input.padConfirm", "south").trim()));
            preLoginPads.reader = loginPads;
            loginPads.start();
            boolean loginFullscreen = fullscreen != null ? fullscreen
                    : (appliance || "1".equals(System.getenv("WIIUU_CONSOLE"))
                            || loginSettings.getBool("ui.fullscreen", false));
            String picked = UserSelectScreen.choose(home, loginRouter, loginFullscreen);
            if (picked == null) {
                // A cancelled login must never start the previously active profile.
                Config.Users.requireChooserOnNextBoot(home);
                if ("1".equals(System.getenv("WIIUU_CONSOLE"))) System.exit(11);
                return;
            }
            Config.Users.select(home, picked);
        }
        Config config = new Config(home);
        if (oemSelfTest) {
            wiiuu.ui.OemSelfTest.show(config);
            return;
        }
        useGraphicsCard(config);
        if (appliance && fullscreen == null) fullscreen = true;
        if (port != null) config.set("server.port", port.toString());
        if (fullscreen != null) config.set("ui.fullscreen", fullscreen.toString());
        freshInstall = !Files.exists(home.resolve("config.properties"));
        if (freshInstall) config.save();
        // never ran before (install.sh may already have written settings): the setup guide
        firstRun = config.get("app.lastVersion", null) == null && !config.getBool("ui.setupDone", false);
        // Settings > System > Restart into the setup guide
        boolean guideAsked = config.getBool("ui.setupNext", false) || setup;

        Main app = new Main(config);
        app.startupPads = preLoginPads;
        if (snapshot == null && !oemSelfTest)
            wiiuu.core.Diagnostics.start(config, BUILD_VERSION);
        if (snapshot != null) {
            app.snapshot(Paths.get(snapshot), snapshotView);
            System.exit(0);
        }
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("WII-UU needs a desktop session (no display found).");
            System.exit(1);
        }
        boolean startServer = !noServer && config.getBool("server.enabled", true);
        SwingUtilities.invokeAndWait(app::createWindow);
        if (oemSettings) {
            SwingUtilities.invokeLater(app::openSettings);
            return;
        }
        // 3.0.0's own opening, once, after installing it or updating to it; the setup guide follows on a first boot
        boolean intros = !noIntro && config.getBool("ui.firstBootIntro", true), guide = guideAsked || (firstRun && !appliance);
        if (intros && !appliance && app.view.startReturnIntro(BUILD_VERSION, guide)) guide = false;
        // the first boot (or a restart into the guide): the fast-cut intro, then the setup guide
        if (guide && intros) SwingUtilities.invokeLater(app.view::startFirstBoot);
        else if (guide) SwingUtilities.invokeLater(app.view::startGuide);
        app.library.addListener(s -> SwingUtilities.invokeLater(() -> app.view.setSnapshot(s)));
        // new games without covers: look for some (wiiuu --scrape, or Settings > Games, does it on request)
        app.library.addListener(s -> {
            if (app.scraper.automatic()) app.findCovers(false);
        });
        // RetroAchievements: your progress on these games
        app.library.addListener(s -> app.achievements.refresh(app.allGames()));
        app.library.rescanAsync();
        wiiuu.core.DiscWatcher.start(() -> app.launcher.current() != null,
                root -> SwingUtilities.invokeLater(() -> app.view.discInserted(root)));
        app.openBased.refreshAsync();
        app.reactions.refreshAsync();
        if (startServer) app.startServer();
        if (!appliance) {
            if (config.getBool("update.check", true)) app.checkForUpdateQuietly();
            app.showWhatsNewAfterUpdate();
        }
        IntegrationApi.start(config, "wiiuu", BUILD_VERSION, app.library, game -> true, new IntegrationApi.Controls() {
            @Override public Game current() { return app.launcher.current(); }
            @Override public boolean launch(Game game) {
                try {
                    app.launcher.launch(game);
                    return true;
                } catch (Launcher.LaunchException e) {
                    System.err.println("[integration] " + e.getMessage());
                    return e.accepted();
                }
            }
            @Override public void stop() { app.closeGame(); }
        });
    }

    private void startServer() {
        DsuServer dsu = null;
        if (config.getBool("dsu.enabled", true)) {
            dsu = new DsuServer();
            dsu.setMotionSigns(config.get("dsu.motionSigns", "+++ +++"));
            try {
                // loopback only: emulators on this PC connect to 127.0.0.1:26760
                dsu.start(config.get("dsu.bind", DsuServer.loopback()), config.getInt("dsu.port", 26760));
            } catch (IOException e) {
                System.err.println("[dsu] could not start: " + e.getMessage());
                dsu = null;
            }
        }
        dsuServer = dsu;
        ScreenStreamer screen = config.getBool("stream.enabled", true) ? new ScreenStreamer(config, launcher::current) : null;
        this.screen = screen;
        if (screen != null) {
            screen.setRetroArch(launcher::inRetroArch);
            screen.setExternalXbox(() -> wiiuu.core.PluginStore.externalRunning(config));
            screen.setChoccy(launcher::inChoccy, launcher::choccyTouch);
            screen.setDualScreen(dual);
        }
        router.setKeysPermitted(() -> !Boolean.FALSE.equals(macKeysAllowed));
        if (screen != null) {
            screen.setOnBlocked(msg -> SwingUtilities.invokeLater(() -> view.showToast(
                    System.getProperty("os.name", "").toLowerCase().contains("mac")
                            ? "GamePad screen is black: allow Screen Recording for WII-UU (Settings F1 > System > macOS permissions)"
                            : "GamePad screen is black: screen capture seems blocked")));
        }
        server = new GamepadServer(config, library, launcher, router, this, screen, dsu);
        server.onRelayChanged(() -> SwingUtilities.invokeLater(() -> {
            GamepadServer current = server;
            if (current != null) view.setRelay(current.relayPairingUrl(), current.relayActive());
        }));
        // killed from outside (Console Mode's session, the system shutting down): the phones still hear it
        GamepadServer phones = server;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> phones.announceClosing("quit"), "tell-phones"));
        if (config.getBool("audio.enabled", true)) {
            server.setAudio(new AudioStreamer(config, screen != null ? screen::macAudioHelper : () -> null));
        }
        if (config.getBool("input.gamepad", true)) {
            VirtualPads v = new VirtualPads();
            if (v.start(config.home())) {
                vpads = v;
                server.setVirtualPads(v);
                launcher.setVirtualPads(v::usable);
                System.out.println("[input] phones appear as virtual Xbox 360 controllers");
            } else {
                System.out.println("[input] virtual controllers unavailable (" + v.problem() + "); typing keys instead");
            }
        }
        // controllers plugged into a Mac (Linux: the virtual controllers' helper above takes them)
        if (vpads == null && config.getBool("input.controllersAsPlayers", true)
                && System.getProperty("os.name", "").toLowerCase().contains("mac")) {
            GamepadServer sink = server;
            Thread t = new Thread(() -> new wiiuu.input.MacPads().start(config, sink.controllerSink()), "mac-pads-start");
            t.setDaemon(true);                              // building the helper the first time takes a while
            t.start();
        }
        try {
            server.start(config.port());
            SwingUtilities.invokeLater(() -> view.setServer(server.url(), server.pairingUrl(), server.code(), server.requiresCode()));
        } catch (IOException e) {
            server = null;
            SwingUtilities.invokeLater(() -> view.showToast("GamePad server could not use port " + config.port() + ": " + e.getMessage()));
        }
    }

    @Override
    public void embeddedInputChanged(boolean active) {
        router.setMenuSuspended(active);
    }

    @Override
    public boolean embeddedGameRunning() {
        MenuView current = view;
        return current != null && current.embeddedGameRunning();
    }

    private void createWindow() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // default look and feel is fine
        }
        view = new MenuView(config, this);
        launcher.setRecompPicker(view::chooseNativePort);
        view.setAchievements(achievements);
        launcher.setChoccyScreen((px, w, h, aspect) -> {
            Game game = launcher.current();
            boolean split = config.getBool("choccy.splitScreens", true) && game != null && "nds".equals(game.system().id()) && h >= 2;
            if (split) view.choccyFrame(px, w, h / 2, 4f / 3);
            else view.choccyFrame(px, w, h, aspect);
            ScreenStreamer s = screen;                  // the phones get the game's own picture, not a screen capture
            if (s != null) s.directFrame(px, w, h, aspect);
        });
        launcher.setChoccyStartup(view::choccyStarting);
        view.setChoccyKeys((b, down) -> launcher.choccyButton(1, b, down));
        launcher.setChoccyLook(view::choccyLook);
        view.setChoccyWhere(() -> {
            String on = launcher.choccyOn(), label = whereLabel;
            if (on == null && label == null) return null;
            String score = label == null ? null : label.split(" \u00B7 ")[0];        // "9/10": the banner is short
            return "on " + (on == null ? "this computer" : on) + (score == null ? "" : " (" + score + ")");
        });
        // sharing the work: a Choccy Milk game may play on a linked WII-UU that scores clearly better
        launcher.onChoccySpeed((system, pct) -> wiiuu.net.SplitPlay.recordSpeed(config, system, pct));
        launcher.setLendingTo(() -> {
            GamepadServer g = server;
            return g == null || g.split() == null ? null : g.split().lendingTo();
        });
        launcher.setElsewhere(game -> {
            GamepadServer g = server;
            wiiuu.net.SplitPlay sp = g == null ? null : g.split();
            whereLabel = null;
            if (sp == null || !config.getBool("choccy.split", false)) return null;
            wiiuu.net.SplitPlay.Rating best = sp.better(game.system().id());
            if (best == null) {
                wiiuu.net.SplitPlay.Rating here = sp.here(game.system().id());
                whereLabel = here.usable() ? here.label() : null;
                return null;
            }
            whereLabel = best.label();
            return new Launcher.Elsewhere() {
                @Override
                public String name() {
                    return best.name();
                }

                @Override
                public String score() {
                    return best.label();
                }

                @Override
                public Launcher.Started start(wiiuu.core.Game gm, java.util.Map<String, String> options) throws java.io.IOException {
                    wiiuu.net.SplitPlay.Away a = sp.open(best.link(), gm, options);
                    return new Launcher.Started(a.process(), a.core());
                }
            };
        });
        view.setChoccyStates(launcher::choccyState);
        launcher.setAnnouncer((title, text, trophy) -> {
            view.choccyAnnounce(title, text, trophy);
            GamepadServer s = server;
            if (s != null && trophy) s.notice("\uD83C\uDFC6 " + title + " (" + text + ")");     // the phones show it too
        });
        achievements.addListener(() -> SwingUtilities.invokeLater(view::repaint));
        router.setMenu(view);
        // real USB / Bluetooth controllers in the menu too (Linux)
        if (startupPads != null) {
            // Do not start a second Linux evdev reader. Honor the signed-in user's input setting.
            startupPads.setConfirmEast("east".equalsIgnoreCase(config.get("input.padConfirm", "south").trim()));
            startupPads.use(config.getBool("input.localPads", true) ? router : null);
        } else if (config.getBool("input.localPads", true)) {
            new wiiuu.input.LocalPads(router, "east".equalsIgnoreCase(config.get("input.padConfirm", "south").trim())).start();
        }
        frame = new JFrame(config.get("oem.model", "WII-UU"));
        frame.setIconImages(appIcons());          // every size, so Windows' taskbar and Alt+Tab never rescale
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                quit();
            }

            @Override
            public void windowActivated(WindowEvent e) {
                view.focusActiveApp();
            }
        });
        frame.setContentPane(view);
        frame.setMinimumSize(new Dimension(960, 540));
        frame.setSize(1280, 720);
        frame.setLocationRelativeTo(null);
        applyFullscreen(config.getBool("ui.fullscreen", false));
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e -> {
            if (frame.isActive() && view.standbyKey(e)) return true;
            if (e.getID() == KeyEvent.KEY_PRESSED && e.getKeyCode() == KeyEvent.VK_F11 && frame.isActive()) {
                applyFullscreen(!frame.isUndecorated());
                return true;
            }
            return false;
        });
        view.requestFocusInWindow();
    }

    private void applyFullscreen(boolean on) {
        if (frame.isDisplayable() && frame.isUndecorated() == on) return;
        if (frame.isDisplayable()) frame.dispose();
        frame.setUndecorated(on);
        if (on) {
            // cover the screen ourselves too: without a window manager (a bare X session) "maximized" does nothing
            java.awt.GraphicsConfiguration gc = frame.getGraphicsConfiguration();
            if (gc != null) frame.setBounds(gc.getBounds());
            frame.setExtendedState(Frame.MAXIMIZED_BOTH);
        } else {
            frame.setExtendedState(Frame.NORMAL);
            frame.setSize(1280, 720);
            frame.setLocationRelativeTo(null);
        }
        frame.setVisible(true);
        view.requestFocusInWindow();
    }

    // ---- MenuView.Actions ---------------------------------------------------------------

    @Override
    public void standbyChanged(Runnable wake) {
        router.setStandby(wake);
        displaySleep.setSleeping(wake != null);
    }

    @Override
    public void launch(Game game) {
        try {
            launcher.launch(game);
        } catch (Launcher.LaunchException e) {
            dual.end();
            view.showToast(e.getMessage());
        }
    }

    @Override
    public String launchDisc(wiiuu.core.DvdReader.Entry entry) {
        try {
            launcher.launchDisc(entry);
            return null;
        } catch (Launcher.LaunchException e) {
            return e.getMessage();
        }
    }

    @Override
    public void openSettings() {
        view.openSettings(settingsServices());
        view.requestFocusInWindow();
    }

    @Override
    public void openAchievements(Game game) {
        view.openAchievements(settingsServices(), game);
        view.requestFocusInWindow();
    }

    private SettingsScreen.Services settingsServices() {
        return new SettingsScreen.Services(config, openBased, () -> server == null ? null : server.url(),
                () -> view.startGuide(), this::restartIntoGuide, this::restartForUser,
                new Updater(config, BUILD_VERSION), () -> {
                    quitReason = "update";
                    quit();
                }, () -> {
            // everything is saved as it changes; what the menu shows may have changed too
            view.setSoundsEnabled(config.getBool("ui.sounds", true));
            view.setMusicEnabled(config.getBool("ui.music", true));
            library.rescanAsync();
            openBased.refreshAsync();
            reactions.refreshAsync();
        }, scraper, () -> findCovers(true), achievements, this::askPhone, () -> phoneForm != null,
                () -> server != null && view.padCount() > 0, () -> server, launcher::ra);
    }

    private final wiiuu.core.Reactions reactions;
    private final wiiuu.core.Scraper scraper;
    private final wiiuu.core.Achievements achievements;
    private long playStarted;
    /** games the automatic cover search tried already (this session): not again after every scan */
    private final java.util.Set<Path> coversTried = java.util.concurrent.ConcurrentHashMap.newKeySet();

    // ---- typing sign-ins on the phone ----------------------------------------------------------------

    private volatile GamepadServer.Form phoneForm;
    private volatile long phoneFormAt;

    @Override
    public GamepadServer.Form form() {
        if (phoneForm != null && System.currentTimeMillis() - phoneFormAt > 10 * 60_000) phoneForm = null;   // asked long ago
        return phoneForm;
    }

    /** Asks the phones for a sign-in (Settings: "Enter on your phone"); null id: stop asking. */
    void askPhone(String id) {
        if (id == null) {
            phoneForm = null;
            return;
        }
        List<GamepadServer.Field> f = switch (id) {
            case "ra" -> List.of(
                    field("ra.user", "User name", false),
                    field("ra.apikey", "Web API key (retroachievements.org > Settings > Keys)", true),
                    field("ra.password", "Password (for RetroArch, optional)", true));
            case "ss" -> List.of(
                    field("scraper.ss.devid", "Developer id", false),
                    field("scraper.ss.devpassword", "Developer password", true),
                    field("scraper.ss.user", "Your user name (optional)", false),
                    field("scraper.ss.password", "Your password (optional)", true));
            default -> List.of();
        };
        String title = id.equals("ra") ? "RetroAchievements sign-in" : "ScreenScraper account";
        String note = "Typed here instead of on the TV. Leave a secret empty to keep the one that's set.";
        phoneForm = new GamepadServer.Form(id, title, note, f);
        phoneFormAt = System.currentTimeMillis();
    }

    private GamepadServer.Field field(String key, String label, boolean secret) {
        String v = config.get(key, "");
        return new GamepadServer.Field(key, label, secret, secret ? "" : v, !v.isBlank());
    }

    @Override
    public GamepadServer.FormResult submitForm(String id, java.util.Map<String, String> values) {
        GamepadServer.Form f = form();
        if (f == null || !f.id().equals(id)) return new GamepadServer.FormResult(false, "The TV isn't asking for that any more");
        for (GamepadServer.Field fd : f.fields()) {
            String v = values.getOrDefault(fd.key(), "").trim();
            if (fd.secret() && v.isEmpty()) continue;                 // keeps the one that's set
            config.set(fd.key(), v.isEmpty() ? null : v);
        }
        config.save();
        String message;
        boolean ok = true;
        if (id.equals("ra")) {
            message = achievements.check();
            ok = message.startsWith("Signed in");
            if (ok) achievements.refresh(allGames());
        } else message = "Saved";
        if (ok) phoneForm = null;
        String said = message;
        boolean good = ok;
        SwingUtilities.invokeLater(() -> view.phoneFormDone(f.title(), said, good));
        return new GamepadServer.FormResult(ok, message);
    }

    /** After a game: what you unlocked on RetroAchievements while playing, then your progress again. */
    private void afterPlaying() {
        if (!achievements.enabled() || playStarted == 0) return;
        int minutes = (int) ((System.currentTimeMillis() - playStarted) / 60_000) + 2;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(4000);                                  // the emulator's last unlocks reach the site
            } catch (InterruptedException e) {
                return;
            }
            List<wiiuu.core.Achievements.Unlock> got = achievements.recent(minutes);
            if (!got.isEmpty()) SwingUtilities.invokeLater(() -> view.achievementsUnlocked(got));
            achievements.refresh(allGames());
        }, "achievements-after");
        t.setDaemon(true);
        t.start();
    }

    private List<Game> allGames() {
        List<Game> all = new java.util.ArrayList<>();
        for (var e : library.snapshot().games().entrySet()) all.addAll(e.getValue());
        return all;
    }

    /**
     * Looks for missing covers in the background (asked = from Settings: every game again, and it
     * always says how it went; else after a scan, only games not tried yet, and only if it found some).
     */
    private void findCovers(boolean asked) {
        if (scraper.running()) return;
        List<Game> todo = allGames().stream().filter(wiiuu.core.Scraper::wantsCover)
                .filter(g -> asked || !coversTried.contains(g.path())).toList();
        if (todo.isEmpty()) {
            if (asked) SwingUtilities.invokeLater(() -> view.showToast("Every game has a cover already"));
            return;
        }
        Thread t = new Thread(() -> {
            wiiuu.core.Scraper.Progress p = scraper.run(todo, pr -> {
                if (pr.current() != null) coversTried.add(pr.current().path());
            });
            if (p.found() > 0) library.rescanAsync();
            if (asked || p.found() > 0) {
                String msg = p.found() == 0 ? "No covers found for " + p.total() + (p.total() == 1 ? " game" : " games")
                        : "Found " + p.found() + (p.found() == 1 ? " cover" : " covers") + " (of " + p.total() + ")";
                SwingUtilities.invokeLater(() -> view.showToast(msg));
            }
        }, "covers");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Pictures for the idle sketch where WII-UU decorates the menu: covers it finds right now for
     * games that have none (when it may), then covers you have; their games' names and colours.
     */
    private List<wiiuu.ui.IdleArt.Art> idleArt(int count) {
        List<wiiuu.ui.IdleArt.Art> out = new java.util.ArrayList<>();
        List<Game> all = new java.util.ArrayList<>(allGames());
        java.util.Collections.shuffle(all);
        if (scraper.automatic() && !scraper.running()) {
            int tries = 0, found = 0;
            for (Game g : all) {
                if (out.size() >= count || tries >= count * 2) break;
                if (!wiiuu.core.Scraper.wantsCover(g) || coversTried.contains(g.path())) continue;
                tries++;
                coversTried.add(g.path());
                try {
                    Path p = scraper.find(g);
                    if (p != null) {
                        found++;
                        wiiuu.ui.IdleArt.Art a = art(g, p);
                        if (a != null) out.add(a);
                    }
                } catch (IOException | InterruptedException e) {
                    break;                                  // offline: the ones it has will do
                }
            }
            if (found > 0) library.rescanAsync();           // and they're really on the menu now
        }
        for (Game g : all) {
            if (out.size() >= count) break;
            if (g.system() == wiiuu.core.Systems.OPENBASED || g.system() == wiiuu.core.Systems.REACTIONS) continue;
            for (Path c : g.covers()) {
                if (!Files.isRegularFile(c)) continue;
                wiiuu.ui.IdleArt.Art a = art(g, c);
                if (a != null && out.stream().noneMatch(o -> o.title().equals(a.title()))) out.add(a);
                break;
            }
        }
        // games without a cover: drawn in their console's colour
        for (Game g : all) {
            if (out.size() >= count) break;
            if (g.system() == wiiuu.core.Systems.OPENBASED || g.system() == wiiuu.core.Systems.REACTIONS) continue;
            if (out.stream().noneMatch(o -> o.title().equals(g.name()))) out.add(new wiiuu.ui.IdleArt.Art(g.name(), g.system().shortName(), g.system().color(), null));
        }
        return out;
    }

    private static wiiuu.ui.IdleArt.Art art(Game g, Path cover) {
        try {
            java.awt.image.BufferedImage img = ImageIO.read(cover.toFile());
            if (img == null) return null;
            if (img.getHeight() > 260) {                        // small: it's printed on a little sheet
                int w = Math.max(1, img.getWidth() * 260 / img.getHeight());
                java.awt.image.BufferedImage small = new java.awt.image.BufferedImage(w, 260, java.awt.image.BufferedImage.TYPE_INT_RGB);
                java.awt.Graphics2D gr = small.createGraphics();
                gr.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                gr.drawImage(img, 0, 0, w, 260, null);
                gr.dispose();
                img = small;
            }
            return new wiiuu.ui.IdleArt.Art(g.name(), g.system().shortName(), g.system().color(), img);
        } catch (IOException e) {
            return null;
        }
    }

    /** Idle play, or a reaction video: what the GamePad's WII-UU logo says. */
    @Override
    public GamepadServer.Idle idle() {
        GamepadServer.Idle scene = view == null ? null : view.idleState();
        if (scene != null && scene.migrationId() != null) return scene;
        wiiuu.core.Reactions.Now now = reactions.now();
        if (now != null) return new GamepadServer.Idle(now.title(), 0, now.text(), now.id(), now.mood(), null, true);
        return scene;
    }

    @Override
    public void skipMigration(String id) {
        if (view != null) view.skipMigration(id);
    }

    @Override
    public boolean idleCatch() {
        return view != null && view.catchCheat();
    }

    /** Why WII-UU is about to quit, for the phones ("WII-UU is restarting", ...). */
    private String quitReason = "quit";

    /** Settings > System > Restart into the setup guide. */
    private void restartIntoGuide() {
        quitReason = "restart";
        config.set("ui.setupNext", "true");
        config.save();
        try {
            Updater.restartAfterExit();
        } catch (IOException e) {
            System.err.println("[restart] could not start WII-UU again: " + e.getMessage());
        }
        quit();
    }

    /** Restart all profile-bound services (achievements, plugins, credentials, saves) before switching. */
    private void restartForUser() {
        quitReason = "restart";
        try {
            Updater.restartAfterExit();
        } catch (IOException e) {
            System.err.println("[users] restart failed; restart WII-UU manually: " + e.getMessage());
        }
        quit();
    }

    @Override
    public void quit() {
        if (view != null) view.shutdownEmbeddedPlugin();
        launcher.stop(true);        // make sure the emulator is really gone before we exit
        if (server != null) {
            server.announceClosing(quitReason);
            server.stop();
        }
        if (dsuServer != null) dsuServer.stop();
        if (vpads != null) vpads.stop();
        System.exit(0);
    }

    @Override
    public void toggleCopyParty() {
        copyParty.toggle(message -> SwingUtilities.invokeLater(() -> {
            if (view != null) view.showCopyPartyNotice(message);
        }));
    }

    @Override
    public String copyPartyStatus() { return copyParty.status(); }

    @Override
    public void refresh() {
        library.rescanAsync();
        openBased.refreshAsync();
        reactions.refreshAsync();
    }

    /**
     * Console mode: WII-UU exits with a code that tells wiiuu-session what to do next
     * (see console/wiiuu-session): 10 = desktop mode, 11 = shut down, 12 = restart.
     */
    @Override
    public void power(String action) {
        if ("signout".equals(action)) {
            // Persist the next-boot chooser request before stopping anything.
            // On a write error leave the console running rather than pretending to log out.
            try {
                Config.Users.requireChooserOnNextBoot(config.home());
            } catch (IOException e) {
                view.showToast("Could not sign out: " + e.getMessage());
                return;
            }
        }
        int code = switch (action) {
            case "desktop" -> 10;
            case "shutdown" -> 11;
            case "restart" -> 12;
            case "signout" -> "1".equals(System.getenv("WIIUU_CONSOLE")) ? 11 : 0;
            default -> 0;
        };
        if (view != null) view.shutdownEmbeddedPlugin();
        launcher.stop(true);
        if (server != null) {
            server.announceClosing(action);
            server.stop();
        }
        if (dsuServer != null) dsuServer.stop();
        if (vpads != null) vpads.stop();
        System.exit(code);
    }

    @Override
    public String choccyState(String action) {
        return launcher.choccyState(action) ? null : "Save states are for games in Choccy Milk";
    }

    @Override
    public String choccyWhere() {
        if (!launcher.inChoccy()) return null;
        String on = launcher.choccyOn(), label = whereLabel;
        int speed = launcher.choccySpeed();
        return "Playing on " + (on == null ? "this computer" : on) + (label == null ? "" : " \u00B7 " + label)
                + (speed >= 0 ? " \u00B7 running at " + speed + "%" : "");
    }

    /** the score of where the Choccy Milk game plays (with "Play on the best computer" on), for showing it */
    private volatile String whereLabel;

    @Override
    public int choccySlot() {
        return launcher.choccySlot();
    }

    @Override
    public void closeGame() {
        launcher.stop();
    }

    // ---- GamepadServer.Host -------------------------------------------------------------

    @Override
    public String launchFromPad(Game game) {
        CompletableFuture<String> result = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            if (view.youtubeTvShowing()) {
                result.complete("Press HOME to close YouTube TV before launching a game.");
                return;
            }
            try {
                launcher.launch(game);
                result.complete(null);
            } catch (Launcher.LaunchException e) {
                view.showToast(e.getMessage());
                result.complete(e.getMessage());
            }
        });
        return result.join();
    }

    @Override
    public wiiuu.core.OpenBased openBased() {
        return openBased;
    }

    @Override
    public String setUpOpenBased(String url, String token) {
        url = url.trim();
        if (url.isEmpty()) {
            config.set("openbased.url", null);
            config.set("openbased.token", null);
            config.save();
            openBased.refresh();
            return null;
        }
        if (!token.isBlank() && !token.trim().startsWith("ob_pat_")) {
            return "That isn't an OpenBased personal access token (they start with ob_pat_)";
        }
        String oldUrl = config.get("openbased.url", null), oldToken = config.get("openbased.token", null);
        config.set("openbased.url", url);
        if (!token.isBlank()) {
            // a token made by hand: not WII-UU's own (which it would revoke on sign-out)
            config.set("openbased.token", token.trim());
            config.set("openbased.tokenId", null);
            config.set("openbased.user", null);
        }
        if (!wiiuu.core.OpenBased.configured(config)) {
            config.set("openbased.url", oldUrl);
            return "Enter a personal access token too";
        }
        openBased.refresh();
        String why = openBased.problem();
        if (why != null && oldUrl != null && oldToken != null) {
            // keep what worked before
            config.set("openbased.url", oldUrl);
            config.set("openbased.token", oldToken);
            openBased.refreshAsync();
            reactions.refreshAsync();
            return why;
        }
        config.save();
        if (why == null) SwingUtilities.invokeLater(() -> view.showToast("OpenBased: " + openBased.count() + " videos"));
        return why;
    }

    @Override
    public void padsChanged(int connected) {
        SwingUtilities.invokeLater(() -> {
            if (view != null) view.setPads(connected);
        });
    }

    // ---- Launcher.Listener --------------------------------------------------------------

    @Override
    public void started(Game game) {
        dual.begin();
        playStarted = System.currentTimeMillis();
        SwingUtilities.invokeLater(() -> {
            view.setPlaying(game);
            if (launcher.inChoccy()) {
                view.choccyStarting(launcher.choccyStartup());
                if ((frame.getExtendedState() & Frame.ICONIFIED) != 0)
                    frame.setExtendedState(frame.getExtendedState() & ~Frame.ICONIFIED);
                frame.toFront();
                view.requestFocusInWindow();
            }
            // (a Choccy Milk game plays in WII-UU's own window)
            if (config.getBool("ui.minimizeOnLaunch", true) && !launcher.inChoccy()) frame.setState(Frame.ICONIFIED);
        });
        if (typesKeysFor(game)) checkMacKeys();
    }

    /**
     * macOS: the phone's buttons are typed as keys, which macOS only lets through with the
     * Accessibility permission. Without it the keys vanish without any error, so ask a small helper
     * (judged by macOS as WII-UU) and say what to do. The first time, macOS also shows its own dialog.
     */
    private void checkMacKeys() {
        ScreenStreamer s = screen;
        java.nio.file.Path helper = s == null ? null : s.macTrustHelper();
        if (helper == null) return;
        Thread t = new Thread(() -> {
            boolean prompt;
            synchronized (this) {
                prompt = !macKeysPrompted;
                macKeysPrompted = true;
            }
            try {
                Process p = new ProcessBuilder(prompt ? java.util.List.of(helper.toString(), "--prompt") : java.util.List.of(helper.toString()))
                        .redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes()).trim();
                if (!p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) return;
                boolean allowed = !out.endsWith("no");
                macKeysAllowed = allowed;
                if (!allowed) {
                    System.out.println("[input] macOS blocks WII-UU's keys: Accessibility permission missing");
                    SwingUtilities.invokeLater(() -> view.showToast(MAC_KEYS_HELP));
                }
            } catch (IOException | InterruptedException e) {
                System.err.println("[input] could not check the Accessibility permission: " + e.getMessage());
            }
        }, "mac-keys-check");
        t.setDaemon(true);
        t.start();
    }

    public static final String MAC_KEYS_HELP = "GamePad buttons are blocked: turn on WII-UU under System Settings > Privacy & Security"
            + " > Accessibility (if it is already on, turn it off and on again)";

    @Override
    public void message(String text) {
        SwingUtilities.invokeLater(() -> view.showToast(text));
    }

    @Override
    public void exited(Game game, int exitCode, boolean quickFailure, Path log) {
        dual.ended(exitCode, log);
        Object[] last = launcher.lastChoccy();
        if (last != null && game.name().equals(last[0])) {          // where it played, for Settings > Share the work
            int speed = (Integer) last[2];
            config.set("choccy.split.last", last[0] + " played on " + (last[1] == null ? "this computer" : last[1])
                    + (whereLabel == null ? "" : " (" + whereLabel + ")") + (speed >= 0 ? ", running at " + speed + "%" : ""));
            config.save();
        }
        afterPlaying();
        // N64 in RetroArch: the core crashed getting OpenGL (old or missing graphics driver): use the
        // software renderer from now on (Settings > Games > N64 renderer) and start the game again
        boolean retryN64 = quickFailure && "n64".equals(game.system().id())
                && "auto".equals(config.get("retroarch.n64.renderer", "auto"))
                && !config.getBool("retroarch.n64.glFailed", false) && wiiuu.core.RetroArch.openGlFailed(log);
        if (retryN64) {
            config.set("retroarch.n64.glFailed", "true");
            config.save();
            System.out.println("[retroarch] N64: OpenGL failed (" + log + "); switching to the software renderer");
        }
        // ...or its recompiler crashed (some ARM systems): the interpreter, slower but safe
        boolean retryCpu = !retryN64 && quickFailure && "n64".equals(game.system().id())
                && "auto".equals(config.get("retroarch.n64.cpu", "auto"))
                && !config.getBool("retroarch.n64.dynarecFailed", false) && wiiuu.core.RetroArch.dynarecCrashed(log, exitCode);
        if (retryCpu) {
            config.set("retroarch.n64.dynarecFailed", "true");
            config.save();
            System.out.println("[retroarch] N64: the recompiler crashed (" + log + "); switching to the interpreter");
        }
        SwingUtilities.invokeLater(() -> {
            if (retryN64 || retryCpu) {
                view.setPlaying(null);
                view.showToast(retryN64 ? "The N64 core couldn't use OpenGL here: trying again with the software renderer"
                        : "The N64 core's recompiler crashed here: trying again with its interpreter");
                javax.swing.Timer again = new javax.swing.Timer(1500, e -> launch(game));
                again.setRepeats(false);
                again.start();
                return;
            }
            view.setPlaying(null);
            frame.setState(Frame.NORMAL);
            frame.toFront();
            frame.requestFocus();
            view.requestFocusInWindow();
            if (quickFailure) {
                String why = Launcher.lastLogLine(log);
                view.showToast(game.system().emulator() + " stopped (error " + exitCode + ")"
                        + (why != null ? ": " + why : " - see " + log));
            }
        });
    }

    // ---- updates ------------------------------------------------------------------------

    /**
     * The first start after an update shows what changed since the version that ran before
     * (ui.whatsNew=false: only a toast).
     */
    private static boolean freshInstall, firstRun;

    private void showWhatsNewAfterUpdate() {
        String before = config.get("app.lastVersion", null);
        if (BUILD_VERSION.equals(before)) return;
        config.set("app.lastVersion", BUILD_VERSION);
        config.save();
        if (freshInstall || firstRun || (before != null && !Updater.newer(BUILD_VERSION, before))) return;     // first install, or a downgrade
        java.util.List<wiiuu.core.Changelog.Entry> all = wiiuu.core.Changelog.bundled().between(before, BUILD_VERSION);
        // updated from a version that didn't keep track: this version's notes
        java.util.List<wiiuu.core.Changelog.Entry> notes = before == null && all.size() > 1 ? all.subList(0, 1) : all;
        if (notes.isEmpty()) return;
        // after the start-up animation and the setup guide (--setup), so it doesn't cover them
        javax.swing.Timer wait = new javax.swing.Timer(500, null);
        wait.addActionListener(e -> {
            if (view.isBooting() || view.introShowing() || view.guideShowing()) return;
            wait.stop();
            if (!config.getBool("ui.whatsNew", true)) {
                view.showToast("Updated to WII-UU " + BUILD_VERSION + " - what's new: Settings (F1) > System");
                return;
            }
            wiiuu.ui.ChangelogDialog.show(frame, "What's new in WII-UU " + BUILD_VERSION,
                    before == null ? "WII-UU was updated to " + BUILD_VERSION + "."
                            : "WII-UU was updated from " + before + " to " + BUILD_VERSION + ".", notes, false);
        });
        wait.start();
    }

    /** Background check at start; a newer version shows a toast pointing at Settings. */
    private void checkForUpdateQuietly() {
        Thread t = new Thread(() -> {
            try {
                Updater.Release rel = new Updater(config, BUILD_VERSION).check();
                if (rel != null) {
                    SwingUtilities.invokeLater(() -> view.showToast("WII-UU " + rel.version()
                            + " is available - Settings (F1) > System > Check for updates"));
                }
            } catch (Exception ignored) {
                // offline or site unreachable: try again next start
            }
        }, "update-check");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Linux: draws through OpenGL, on the graphics chip, instead of on the processor (X11 /
     * XRender), which on a Raspberry Pi with a 4K TV is the difference between a smooth menu and a
     * stuttering one. Java falls back to its usual drawing by itself where OpenGL can't be used.
     *
     * <p>ui.opengl: auto (the default) uses it when there is a graphics chip with a driver
     * (/dev/dri/renderD*, or NVIDIA's own driver): without one, OpenGL is done in software and is
     * slower than the usual drawing. true / false force it (Settings > System), as does
     * -Dsun.java2d.opengl=... Has to happen before anything starts Java's graphics.
     */
    private static void useGraphicsCard(Config config) {
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux")) return;
        if (System.getProperty("sun.java2d.opengl") != null) return;          // the user's own choice
        String mode = config.get("ui.opengl", "auto").trim().toLowerCase(java.util.Locale.ROOT);
        boolean on = switch (mode) {
            case "true", "on", "yes" -> true;
            case "false", "off", "no" -> false;
            default -> graphicsChip();
        };
        if (on) System.setProperty("sun.java2d.opengl", "True");             // "True": says in the log whether it worked
        else System.out.println("[graphics] drawing without OpenGL" + (mode.equals("auto") ? " (no graphics chip driver found)" : ""));
    }

    /** For Settings: whether automatic mode found a graphics chip. */
    public static boolean graphicsChipFound() {
        return graphicsChip();
    }

    /** Whether Linux has a graphics chip with a working driver (not just software OpenGL). */
    static boolean graphicsChip() {
        String sw = System.getenv("LIBGL_ALWAYS_SOFTWARE");
        if (sw != null && !sw.isBlank() && !sw.equals("0")) return false;
        if (Files.exists(Paths.get("/dev/nvidia0"))) return true;
        try (var list = Files.list(Paths.get("/dev/dri"))) {
            return list.anyMatch(p -> p.getFileName().toString().startsWith("renderD"));
        } catch (IOException e) {
            return false;
        }
    }

    /** {@code wiiuu --upgrade} / {@code --check-update} from a terminal. */
    /** wiiuu --scrape: looks for covers for every game without one, saying how it goes. */
    private static int cliScrape(Config config) {
        Library lib = new Library(config);
        lib.rescan();
        List<Game> all = new java.util.ArrayList<>();
        for (var e : lib.snapshot().games().entrySet()) all.addAll(e.getValue());
        wiiuu.core.Scraper s = new wiiuu.core.Scraper(config);
        long missing = all.stream().filter(wiiuu.core.Scraper::wantsCover).count();
        System.out.println(all.size() + " games, " + missing + " without a cover");
        wiiuu.core.Scraper.Progress p = s.run(all, pr -> {
            if (pr.current() != null) System.out.printf("[%d/%d] %-8s %-40s %s%n", pr.done(), pr.total(), pr.current().system().shortName(),
                    pr.current().name(), pr.cover() != null ? "found" : "-");
        });
        System.out.println("Found " + p.found() + " of " + p.total() + " covers");
        return 0;
    }

    /** wiiuu --theme-check: works a theme out and prints its colours (as swatches), or what's wrong with it. */
    private static int themeCheck(Config config, String what) {
        if (what == null) {
            System.err.println("wiiuu --theme-check FILE.wtheme (or the name of an installed theme)");
            return 2;
        }
        String text, name;
        try {
            Path f = Paths.get(what);
            if (Files.isRegularFile(f)) {
                text = Files.readString(f);
                name = f.getFileName().toString().replaceFirst("\\.wtheme$", "");
            } else {
                wiiuu.ui.Themes.Entry e = wiiuu.ui.Themes.find(config, what);
                if (e == null) {
                    System.err.println("No theme file or installed theme called " + what);
                    return 2;
                }
                text = wiiuu.ui.Themes.read(e);
                name = e.id();
            }
        } catch (IOException e) {
            System.err.println("Can't read " + what + ": " + e.getMessage());
            return 2;
        }
        boolean colour = System.console() != null && System.getenv("NO_COLOR") == null;
        for (boolean systemDark : new boolean[]{false, true}) {
            try {
                wiiuu.ui.ThemeScript.Result r = wiiuu.ui.Themes.evaluate(text, name, systemDark);
                if (systemDark && !r.followsSystem()) break;          // the same either way
                System.out.println(r.name() + (r.author() != null ? " by " + r.author() : "") + " - "
                        + (r.dark() ? "dark" : "light") + (r.followsSystem() ? " (when the computer is " + (systemDark ? "dark)" : "light)") : ""));
                for (var e : r.colours().entrySet()) System.out.println("  " + swatch(e.getValue(), colour) + " " + String.format("%-18s %s", e.getKey(), hex(e.getValue())));
                for (var e : r.consoles().entrySet()) System.out.println("  " + swatch(e.getValue(), colour) + " " + String.format("console %-10s %s", e.getKey(), hex(e.getValue())));
                if (!r.fonts().isEmpty()) System.out.println("  font: " + String.join(", ", r.fonts()));
                for (String w : r.warnings()) System.out.println("  warning: " + w);
            } catch (wiiuu.ui.ThemeScript.Error e) {
                String[] lines = text.split("\n", -1);
                System.err.println(name + ".wtheme, " + e);
                if (e.line - 1 < lines.length) {
                    System.err.println("  " + lines[e.line - 1].replace('\t', ' '));
                    System.err.println("  " + " ".repeat(Math.max(0, e.column - 1)) + "^");
                }
                return 1;
            }
        }
        return 0;
    }

    private static String swatch(java.awt.Color c, boolean ansi) {
        if (!ansi) return "";
        return "\u001b[48;2;" + c.getRed() + ";" + c.getGreen() + ";" + c.getBlue() + "m    \u001b[0m";
    }

    private static String hex(java.awt.Color c) {
        return c.getAlpha() == 255 ? String.format("#%06X", c.getRGB() & 0xFFFFFF)
                : String.format("#%06X%02X", c.getRGB() & 0xFFFFFF, c.getAlpha());
    }

    private static int cliUpgrade(Config config, boolean install) {
        Updater u = new Updater(config, BUILD_VERSION);
        try {
            System.out.println("WII-UU " + BUILD_VERSION + ": checking " + u.channel() + " channel (" + u.feedUrl() + ")");
            Updater.Release rel = u.check();
            if (rel == null) {
                System.out.println("You have the newest version.");
                return 0;
            }
            System.out.println("Version " + rel.version() + " is available.");
            var notes = u.notes(rel);
            if (!notes.isEmpty()) System.out.println("\nWhat's new:\n\n" + wiiuu.core.Changelog.text(notes) + "\n");
            if (!install) return 0;
            System.out.println("Downloading " + rel.zipUrl());
            Path dir = u.download(rel);
            System.out.println("Checksum OK. Running the installer (settings, ROMs, paired phones are kept)...");
            return u.installNow(dir);
        } catch (Exception e) {
            System.err.println("Upgrade failed: " + e.getMessage());
            return 1;
        }
    }

    // ---- misc ---------------------------------------------------------------------------

    private static final int[] ICON_SIZES = {16, 20, 24, 32, 40, 48, 64, 128, 256};

    private static java.util.List<java.awt.Image> appIcons() {
        java.util.List<java.awt.Image> out = new java.util.ArrayList<>();
        for (int s : ICON_SIZES) out.add(appIcon(s));
        return out;
    }

    /** A Windows icon file with every size as PNG (the format Windows Vista and newer read). */
    private static void writeIco(Path out) throws IOException {
        java.util.List<byte[]> pngs = new java.util.ArrayList<>();
        for (int s : ICON_SIZES) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            ImageIO.write(appIcon(s), "png", b);
            pngs.add(b.toByteArray());
        }
        java.nio.ByteBuffer ico = java.nio.ByteBuffer.allocate(6 + 16 * pngs.size()
                + pngs.stream().mapToInt(a -> a.length).sum()).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        ico.putShort((short) 0).putShort((short) 1).putShort((short) pngs.size());   // reserved, type icon, count
        int offset = 6 + 16 * pngs.size();
        for (int i = 0; i < pngs.size(); i++) {
            int s = ICON_SIZES[i];
            ico.put((byte) (s >= 256 ? 0 : s)).put((byte) (s >= 256 ? 0 : s))       // 0 means 256
                    .put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32)
                    .putInt(pngs.get(i).length).putInt(offset);
            offset += pngs.get(i).length;
        }
        for (byte[] png : pngs) ico.put(png);
        Files.write(out, ico.array());
    }

    private static BufferedImage appIcon(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.scale(size / 64.0, size / 64.0);
        g.setPaint(new GradientPaint(0, 0, new Color(0x3FC4F5), 0, 64, new Color(0x0090D0)));
        g.fill(new RoundRectangle2D.Float(2, 2, 60, 60, 18, 18));
        g.setColor(Color.WHITE);
        g.fill(new RoundRectangle2D.Float(14, 18, 36, 28, 8, 8));
        g.setColor(new Color(0x0090D0));
        g.fill(new RoundRectangle2D.Float(20, 23, 24, 18, 4, 4));
        g.dispose();
        return img;
    }

    /** Renders the menu to a PNG without a window (used for docs and testing). */
    private void snapshot(Path out, String which) throws IOException {
        MenuView v = new MenuView(config, this);
        v.setSize(1600, 900);
        v.setSnapshot(library.rescan());
        v.setServer("http://" + GamepadServer.lanAddress() + ":" + config.port() + "/",
                "http://" + GamepadServer.lanAddress() + ":" + config.port() + "/?code=4821", "4821", true);
        switch (which) {
            case "games" -> v.activate();
            case "pad" -> v.toggleGamepadInfo();
            case "power" -> v.showPowerMenu();
            case "playing" -> {
                v.activate();
                var s = library.snapshot();
                s.games().values().stream().filter(l -> !l.isEmpty()).findFirst().ifPresent(l -> v.setPlaying(l.get(0)));
            }
            default -> { }
        }
        v.settle();
        BufferedImage img = new BufferedImage(1600, 900, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        v.paint(g);
        g.dispose();
        ImageIO.write(img, "png", out.toFile());
        System.out.println("wrote " + out);
    }
}
