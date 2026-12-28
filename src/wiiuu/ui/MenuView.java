package wiiuu.ui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.Transparency;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import wiiuu.core.Config;
import wiiuu.core.Game;
import wiiuu.core.GameSystem;
import wiiuu.core.Library;
import wiiuu.core.Systems;
import wiiuu.engine.SystemTheme;
import wiiuu.input.InputRouter;
import wiiuu.net.QrCode;

/**
 * The whole TV screen, painted by hand in a Wii U Menu style: a light, softly striped
 * background, a paged 5x3 grid of rounded tiles with a gliding blue cursor, and a dock.
 */
public final class MenuView extends JComponent implements InputRouter.MenuActions {

    public interface Actions {
        void launch(Game game);

        default String launchDisc(wiiuu.core.DvdReader.Entry entry) { return "DVD playback is unavailable."; }

        void openSettings();

        default void openAchievements(Game game) { openSettings(); }

        void quit();

        /**
         * Console mode (WII-UU started as the whole session by wiiuu-console): "desktop" switches to
         * the desktop session, "restart" and "shutdown" restart or power off the computer.
         */
        default void power(String action) {
            quit();
        }

        void refresh();

        default void toggleCopyParty() {}
        default String copyPartyStatus() { return ""; }

        void closeGame();
        default void embeddedInputChanged(boolean active) {}
        default void standbyChanged(Runnable wake) {}
        /** Active WII-UU-managed GamePads in their assigned player slots. */
        default List<Map<String, Object>> xboxControllerFrames() { return List.of(); }


        /** OpenBased, for its cinema screen (null: none). */
        default wiiuu.core.OpenBased openBased() {
            return null;
        }
    }

    // ---- colours: one set per theme (see applyTheme); only changed on the Swing thread ------
    static Color ACCENT, TEXT, TEXT_DIM, CARD;
    private static Color DIVIDER, DOT_OFF, ICON, BUTTON, BG_TOP, BG_BOTTOM, STRIPE, BLOOM, BLOOM_ACCENT,
            SHELF, OUTLINE, SHADOW_RGB, DIM, TOAST, BOOT_TOP, BOOT_BOTTOM, BOOT_FADE;
    private static int shadowBoost = 1;
    static boolean dark;

    static {
        applyTheme(false);
    }

    /** WII-UU's shared light and dark colours. */
    static Map<String, Color> builtInColours(boolean darkTheme) {
        return MenuPalette.colours(darkTheme);
    }

    /** Switches every colour of the menu between the light and the dark set. */
    static void applyTheme(boolean darkTheme) {
        usePalette(builtInColours(darkTheme), darkTheme, Map.of(), List.of());
    }

    /** a theme's own tile colours by console id (empty with the built-in themes) */
    private static volatile Map<String, Color> consoleColours = Map.of();
    /** bumped whenever the colours change, for pictures cached elsewhere (the setup guide) */
    static volatile int themeVersion;
    /** whether a theme file (not the built-in light / dark) is in use */
    static volatile boolean customTheme;

    private static void usePalette(Map<String, Color> c, boolean darkTheme, Map<String, Color> consoles, List<String> fonts) {
        dark = darkTheme;
        ACCENT = c.get("accent");
        TEXT = c.get("text");
        TEXT_DIM = c.get("text-dim");
        CARD = c.get("card");
        DIVIDER = c.get("divider");
        DOT_OFF = c.get("dot");
        ICON = c.get("icon");
        BUTTON = c.get("button");
        BG_TOP = c.get("background-top");
        BG_BOTTOM = c.get("background-bottom");
        STRIPE = c.get("stripes");
        BLOOM = c.get("glow");
        BLOOM_ACCENT = c.get("accent-glow");
        SHELF = c.get("shelf");
        OUTLINE = c.get("outline");
        SHADOW_RGB = c.get("shadow");
        shadowBoost = darkTheme ? 3 : 1;
        DIM = c.get("dim");
        TOAST = c.get("toast");
        BOOT_TOP = c.get("boot-top");
        BOOT_BOTTOM = c.get("boot-bottom");
        BOOT_FADE = c.get("boot-fade");
        consoleColours = consoles;
        if (FONT != null) {                              // (not yet while the class itself starts up)
            String family = FONT;
            for (String f : fonts) {
                if (fontInstalled(f)) {
                    family = f;
                    break;
                }
            }
            if (!family.equals(fontFamily)) {
                fontFamily = family;
                FONTS.family(family);
            }
        }
        themeVersion++;
    }

    /** A quiet button's fill, for buttons that sit on a card. */
    static Color button() {
        return BUTTON;
    }

    private static BufferedImage sharedBackdrop;
    private static int sharedBackdropVersion = -1;

    /** The menu's own background (gradient, pinstripes, blooms), for full-window screens outside the menu. */
    static void paintBackdrop(Graphics2D g, int w, int h) {
        if (sharedBackdrop == null || sharedBackdropVersion != themeVersion
                || sharedBackdrop.getWidth() != Math.max(1, w) || sharedBackdrop.getHeight() != Math.max(1, h)) {
            sharedBackdrop = renderBackground(w, h);
            sharedBackdropVersion = themeVersion;
        }
        g.drawImage(sharedBackdrop, 0, 0, null);
    }

    /** Applies ui.theme before there is a menu to do it (the user picker). A broken theme file means the system's look. */
    static void applyConfiguredTheme(Config config) {
        String mode = config.get("ui.theme", "auto").trim().toLowerCase(Locale.ROOT);
        boolean systemDark = !mode.equals("light") && !mode.equals("dark") && SystemTheme.isDark();
        customTheme = false;
        applyTheme(mode.equals("dark") || systemDark);
        if (List.of("dark", "light", "auto", "").contains(mode)) return;
        try {
            Themes.Entry e = Themes.find(config, mode);
            if (e == null) return;
            ThemeScript.Result r = Themes.evaluate(Themes.read(e), e.id(), systemDark);
            usePalette(r.colours(), r.dark(), r.consoles(), r.fonts());
            customTheme = true;
        } catch (ThemeScript.Error | java.io.IOException err) {
            System.err.println("[theme] " + mode + ": " + err);
        }
    }

    static Color bgTop() {
        return BG_TOP;
    }

    static Color bgBottom() {
        return BG_BOTTOM;
    }

    /** A console's tile colour: the theme's, or the console's own. */
    static Color colorOf(GameSystem s) {
        Color c = consoleColours.get(s.id());
        return c != null ? c : s.color();
    }

    private volatile String themeMode = "";
    private Thread themeWatcher;
    /** the theme file in use, and when it was last changed (for reloading it when it's saved) */
    private volatile Themes.Entry themeEntry;
    private volatile long themeStamp;
    private volatile boolean themeFollowsSystem;
    private volatile String themeProblem;

    /**
     * ui.theme: "light", "dark", "auto" to follow the system's appearance (checked again every
     * 15 seconds, so switching the Mac or PC to dark mode switches WII-UU too), or a theme's id
     * (see {@link Themes}): a theme file, which WII-UU reloads within a second of it being saved.
     */
    public void setThemeMode(String mode) {
        mode = mode == null ? "auto" : mode.trim().toLowerCase(Locale.ROOT);
        themeMode = mode;
        themeEntry = null;
        switch (mode) {
            case "dark" -> setTheme(true);
            case "light" -> setTheme(false);
            case "auto", "" -> setTheme(SystemTheme.isDark());
            default -> {
                Themes.Entry e = Themes.find(config, mode);
                if (e == null) {
                    toastWhenShown("There is no theme \"" + mode + "\" - using the system's look");
                    setTheme(SystemTheme.isDark());
                } else {
                    themeEntry = e;
                    loadTheme(e, false);
                }
            }
        }
        if (themeWatcher == null) {
            themeWatcher = new Thread(this::watchTheme, "theme-watch");
            themeWatcher.setDaemon(true);
            themeWatcher.start();
        }
    }

    /** Follows the system's dark mode (every 15 s) and the theme file being saved (every second). */
    private void watchTheme() {
        long lastSystem = 0;
        while (true) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            Themes.Entry e = themeEntry;
            if (e != null && e.file() != null && stamp(e.file()) != themeStamp) {
                SwingUtilities.invokeLater(() -> {
                    if (themeEntry == e) loadTheme(e, true);
                });
                continue;
            }
            long now = System.currentTimeMillis();
            if (now - lastSystem < 15_000) continue;
            lastSystem = now;
            String mode = themeMode;
            boolean follows = mode.equals("auto") || mode.isEmpty() || e != null && themeFollowsSystem;
            if (!follows) continue;
            boolean d = SystemTheme.isDark();
            SwingUtilities.invokeLater(() -> {
                if (!themeMode.equals(mode)) return;
                if (themeEntry != null) {
                    if (d != dark) loadTheme(themeEntry, false);
                } else {
                    setTheme(d);
                }
            });
        }
    }

    private static long stamp(java.nio.file.Path f) {
        try {
            return java.nio.file.Files.getLastModifiedTime(f).toMillis() ^ java.nio.file.Files.size(f);
        } catch (java.io.IOException e) {
            return -1;
        }
    }

    /** Uses a theme file; on a mistake keeps the colours as they are and says what's wrong. */
    private void loadTheme(Themes.Entry e, boolean reloaded) {
        if (e.file() != null) themeStamp = stamp(e.file());
        try {
            ThemeScript.Result r = Themes.evaluate(Themes.read(e), e.id(), SystemTheme.isDark());
            themeFollowsSystem = r.followsSystem();
            themeProblem = null;
            customTheme = true;
            usePalette(r.colours(), r.dark(), r.consoles(), r.fonts());
            redrawAll();
            for (String w : r.warnings()) System.out.println("[theme] " + e.id() + ": " + w);
            if (reloaded) showToast("Theme \"" + r.name() + "\" reloaded");
        } catch (ThemeScript.Error err) {
            themeProblem = (e.file() != null ? e.file().getFileName() : e.id()) + ", " + err;
            System.err.println("[theme] " + themeProblem);
            // the short version on screen (the whole message is in the log and from wiiuu --theme-check)
            String why = err.getMessage().replaceFirst("(: use |: [a-z]+\\().*$", "");
            String toast = (e.file() != null ? e.file().getFileName() : e.id()) + " line " + err.line + ": " + why;
            toastWhenShown(toast.length() > 86 ? toast.substring(0, 85) + "…" : toast);
            if (!customTheme && !reloaded) setTheme(SystemTheme.isDark());
        } catch (java.io.IOException err) {
            showToast("Can't read the theme: " + err.getMessage());
        }
    }

    /** A toast now, or (while WII-UU is still starting) once the menu is on screen. */
    private void toastWhenShown(String text) {
        if (isShowing() && !booting) {
            showToast(text, 8000);
            return;
        }
        javax.swing.Timer wait = new javax.swing.Timer(500, null);
        wait.addActionListener(ev -> {
            if (!isShowing() || booting) return;
            wait.stop();
            showToast(text, 8000);
        });
        wait.start();
    }

    /** What's wrong with the theme in use, or null (for Settings). */
    public String themeProblem() {
        return themeProblem;
    }

    /** Switches the theme while running: every cached picture is redrawn in the new colours. */
    public void setTheme(boolean darkTheme) {
        if (darkTheme == dark && !customTheme) return;
        customTheme = false;
        applyTheme(darkTheme);
        redrawAll();
    }

    private void redrawAll() {
        synchronized (sprites) {
            sprites.clear();
            spriteBytes = 0;
        }
        bg = null;
        topKey = dockKey = bootCacheKey = null;
        repaint();
    }

    private static final int COLS = 5, ROWS = 3, PER_PAGE = COLS * ROWS;
    static final String FONT = pickFont();
    /** the font in use: WII-UU's choice, or the theme's */
    private static volatile String fontFamily = FONT;
    /** Sprites are drawn at the selected (largest) size so zooming in never upsamples. */
    private static final float SPRITE_SCALE = 1.06f;
    private static final UiFonts FONTS = new UiFonts(FONT);

    private enum Screen { HOME, GAMES }

    private enum Dock {
        GAMEPAD("GamePad"), SETTINGS("Settings"), REFRESH("Refresh"), POWER("Power");
        final String label;

        Dock(String label) {
            this.label = label;
        }
    }

    private static final class Tile {
        final GameSystem system;
        final Game game;
        final int count;
        XboxCloudFavorites.Favorite favorite;
        BufferedImage favoriteCover;
        float scale = 1f;

        Object id() {
            return favorite != null ? "xcloud:" + favorite.id() : game != null ? game.path() : system.id();
        }

        Tile(GameSystem system, Game game, int count) {
            this.system = system;
            this.game = game;
            this.count = count;
        }
    }

    private record Layout(float w, float h, float topH, float gridX, float gridY, float gridW, float gridH,
                          float cellW, float cellH, float tileW, float tileH, float dockY, float dockH) {}

    private final Config config;
    private final Actions actions;
    private volatile Library.Snapshot snap = new Library.Snapshot(0, Map.of());
    private Screen screen = Screen.HOME;
    private GameSystem openSystem;
    /** OpenBased's cinema screen, while it's open */
    private volatile Cinema cinema;
    private int homeSel;
    private final List<Tile> tiles = new ArrayList<>();
    private int sel;
    private boolean inDock;
    private int dockSel;
    private volatile List<wiiuu.core.PluginStore.Entry> dockPlugins = List.of();

    /** Activation updates the dock immediately; inactive store entries never appear here. */
    public void reloadPluginDock() {
        dockPlugins = wiiuu.core.PluginStore.active(config);
        dockSel = Math.min(dockSel, dockCount() - 1);
        dockKey = null;
        if (screen == Screen.HOME && !tiles.isEmpty()) setSnapshot(snap);
        repaint();
    }
    private int dockCount() { return Dock.values().length + dockPlugins.size(); }
    private int dockStart() { return dockSel / 8 * 8; }
    private int dockEnd() { return Math.min(dockStart() + 8, dockCount()); }
    private String dockLabel(int index) {
        return index < Dock.values().length ? Dock.values()[index].label : dockPlugins.get(index - Dock.values().length).name();
    }


    // animation state
    private float scrollPage;
    private final float[] hl = new float[4];
    private boolean hlInit;
    private long lastSecond;

    // boot animation (seconds): logo, then the menu fades in at REVEAL and pops its tiles in
    private static final double BOOT_REVEAL = 2.9, BOOT_END = 3.7;
    private boolean booting;
    private long bootStart;              // System.nanoTime() of t = 0, set once the window is shown
    private long revealAt;               // ms, tiles pop in one after another from here
    private boolean chimed, revealed;
    private static final double BOOT_DELAY = 0.3;
    private BufferedImage bootBg, bootLogoImg, bootSheenImg, bootTagImg;
    private String bootCacheKey;
    private boolean musicEnabled;
    private String musicChoice;              // the ui.musicTrack setting now loaded
    private volatile int musicGen;           // bumped on every change; stale renders are dropped
    private volatile short[] upNext;         // "all": the next track, ready when the current one ends
    private volatile String upNextId;
    private volatile String musicTitle;      // what's playing, for the visualizer
    private final Visualizer viz = new Visualizer();
    private boolean vizOn;                   // the strip behind the tiles (ui.visualizer)
    private boolean vizFull;                 // full screen (V)

    // overlays / status
    private boolean showPad;
    private NativePortPicker nativePortPicker;
    private record NativePortPicker(Game game, List<wiiuu.core.RecompManager.Port> choices,
                                    java.util.concurrent.CompletableFuture<String> answer) {}
    private int nativePortSel;

    /** Called by the setup worker; all picker state belongs to the Swing event thread. */
    public java.util.concurrent.CompletableFuture<String> chooseNativePort(Game game, List<wiiuu.core.RecompManager.Port> choices) {
        var answer = new java.util.concurrent.CompletableFuture<String>();
        SwingUtilities.invokeLater(() -> {
            if (answer.isDone()) return;
            if (nativePortPicker != null) finishNativePort(null);
            if (playing != null || choices.isEmpty()) { answer.complete(null); return; }
            nativePortPicker = new NativePortPicker(game, List.copyOf(choices), answer);
            nativePortSel = 0;
            confirmQuit = false;
            showPad = false;
            vizFull = false;
            if (idleGames != null) endIdle();
            lastInput = System.currentTimeMillis();
            requestFocusInWindow();
            Sfx.select();
            repaint();
        });
        answer.whenComplete((selected, error) -> SwingUtilities.invokeLater(() -> {
            if (nativePortPicker != null && nativePortPicker.answer() == answer) {
                nativePortPicker = null;
                repaint();
            }
        }));
        return answer;
    }

    private void finishNativePort(String selected) {
        NativePortPicker picker = nativePortPicker;
        if (picker == null) return;
        nativePortPicker = null;
        if (selected == null) Sfx.back(); else Sfx.select();
        picker.answer().complete(selected);
        repaint();
    }

    private void moveNativePort(int delta) {
        int next = Math.max(0, Math.min(nativePortPicker.choices().size() - 1, nativePortSel + Integer.signum(delta)));
        if (next == nativePortSel) Sfx.bump(); else { nativePortSel = next; Sfx.move(); }
        repaint();
    }

    private boolean confirmQuit;            // the Power menu is open
    private boolean sleeping;
    private int wakeKey = KeyEvent.VK_UNDEFINED;
    private int powerSel;
    /** started by wiiuu-console as the whole session (SteamOS-style console mode) */
    static final boolean CONSOLE = "1".equals(System.getenv("WIIUU_CONSOLE"));

    private record PowerItem(String label, String action) {}

    private static List<PowerItem> powerItems() {
        return CONSOLE
                ? List.of(new PowerItem("Desktop Mode", "desktop"), new PowerItem("Restart", "restart"),
                        new PowerItem("Shut Down", "shutdown"),
                        new PowerItem("Sign Out & Shut Down", "signout"), new PowerItem("Sleep", "sleep"), new PowerItem("Cancel", null))
                : List.of(new PowerItem("Quit WII-UU", "quit"),
                        new PowerItem("Sign Out & Quit", "signout"), new PowerItem("Sleep", "sleep"), new PowerItem("Cancel", null));
    }

    /** Finish the active local user session and show the chooser on the next boot. */
    public void signOut() {
        actions.power("signout");
    }

    /** Opens the Power menu (the dock's Power button). */
    public void showPowerMenu() {
        confirmQuit = true;
        powerSel = 0;
        repaint();
    }

    private void choosePower(int i) {
        PowerItem item = powerItems().get(i);
        if (item.action() == null) {
            back();
            return;
        }
        if (item.action().equals("sleep")) {
            confirmQuit = false;
            sleeping = true;
            actions.standbyChanged(this::wakeStandby);
            MenuAudio.get().stopEffects();
            updateMusic();
            repaint();
            return;
        }
        Sfx.select();
        if (item.action().equals("quit")) actions.quit();
        else actions.power(item.action());
    }

    private boolean wakeStandby() {
        if (!sleeping) return false;
        sleeping = false;
        lastInput = System.currentTimeMillis();
        actions.standbyChanged(null);
        updateMusic();
        requestFocusInWindow();
        repaint();
        return true;
    }

    public boolean standbyKey(KeyEvent event) {
        int type = event.getID();
        if (wakeKey != KeyEvent.VK_UNDEFINED) {
            if (type == KeyEvent.KEY_TYPED) return true;
            if (event.getKeyCode() == wakeKey) {
                if (type == KeyEvent.KEY_RELEASED) wakeKey = KeyEvent.VK_UNDEFINED;
                return true;
            }
        }
        if (sleeping) {
            if (type == KeyEvent.KEY_PRESSED) {
                wakeKey = event.getKeyCode();
                wakeStandby();
            }
            return true;
        }
        return false;
    }
    private String toast;
    private long toastUntil;
    private Game playing;
    private int pads;
    private volatile String padUrl = "";
    private String padCode = "";
    private boolean padNeedsCode = true;
    private volatile QrCode qr;
    private volatile boolean serverOn;

    private final Map<Path, BufferedImage> covers = new ConcurrentHashMap<>();
    private final Set<Path> loading = ConcurrentHashMap.newKeySet();
    private static final BufferedImage NO_COVER = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
    private final ExecutorService coverLoader = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "covers");
        t.setDaemon(true);
        return t;
    });
    private BufferedImage bg;
    private BufferedImage topCache, dockCache;
    private volatile GraphicsConfiguration gc;

    // Tile sprites are rendered off the Swing thread and kept in a size-bounded LRU cache,
    // so opening a system or flipping pages never blocks input.
    private static final long SPRITE_BUDGET_BYTES = 128L << 20;
    private final LinkedHashMap<Object, BufferedImage> sprites = new LinkedHashMap<>(64, 0.75f, true);
    private long spriteBytes;
    private final Set<Object> spritePending = ConcurrentHashMap.newKeySet();
    private final ExecutorService spriteRenderer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tile-sprites");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private boolean syncSprites; // snapshots render inline
    private String topKey, dockKey;

    /**
     * A menu that is only drawn into pictures (the first-boot intro's shots): no sound, input,
     * timer or music, and the theme as it is.
     */
    MenuView(Config config, boolean preview) {
        this(config, preview, null);
    }

    /** Offscreen preview with injectable actions, for controller/power UI tests. */
    MenuView(Config config, boolean preview, Actions previewActions) {
        this.config = config;
        reloadPluginDock();
        this.actions = previewActions == null ? new Actions() {
            @Override public void launch(Game game) { }
            @Override public void openSettings() { }
            @Override public void quit() { }
            @Override public void refresh() { }
            @Override public void power(String action) { }
            @Override public void closeGame() { }
        } : previewActions;
        setOpaque(true);
        booting = false;
        revealed = true;
        musicEnabled = false;
    }

    public MenuView(Config config, Actions actions) {
        this.config = config;
        reloadPluginDock();
        this.actions = actions;
        setFocusable(true);
        setFocusTraversalKeysEnabled(false);
        setOpaque(true);
        MenuAudio.get().setOutput(config.get(wiiuu.core.AudioOutput.KEY, wiiuu.core.AudioOutput.DEFAULT));
        Sfx.setEnabled(config.getBool("ui.sounds", true));
        setThemeMode(config.get("ui.theme", "auto"));
        booting = config.getBool("ui.bootAnimation", true);
        if (booting) Sfx.prepareBoot();
        revealed = !booting;
        MenuAudio.get().setMusicVolume(config.getInt("ui.musicVolume", 45) / 100f);
        setMusicEnabled(config.getBool("ui.music", true));
        installInput();
        Timer timer = new Timer(16, e -> tick());
        timer.start();
    }

    // ---- state from the app -------------------------------------------------------------

    public void setSnapshot(Library.Snapshot s) {
        String keepSystem = screen == Screen.GAMES && openSystem != null ? openSystem.id() : null;
        Path keepGame = screen == Screen.GAMES && sel < tiles.size() ? tiles.get(sel).game.path() : null;
        Object keepHome = screen == Screen.HOME && sel < tiles.size() ? tiles.get(sel).id() : null;
        snap = s;
        covers.clear();
        if (keepSystem != null) {
            openSystem = Systems.byId(keepSystem).orElse(null);
            buildGameTiles();
            sel = 0;
            for (int i = 0; i < tiles.size(); i++) if (tiles.get(i).game.path().equals(keepGame)) sel = i;
        } else {
            buildHomeTiles();
            sel = 0;
            for (int i = 0; i < tiles.size(); i++) if (tiles.get(i).id().equals(keepHome)) sel = i;
        }
        scrollPage = page();
        repaint();
    }

    public void setPlaying(Game g) {
        if (g != null) {
            wakeStandby();
            if (dvdReader != null && !dvdReader.playingFromCollection(g)) closeNativePlugin();
        }
        if (g == null) {
            choccyScreen.clear();                         // Choccy Milk's last picture goes with its game
        }
        if (g == null && playing != null) {
            mascot.sayOne("Welcome back! How was it?", "Back already? Did you win?", "Welcome back! I kept your seat warm.");
            mascotKey = null;
        }
        if (g != null && nativePortPicker != null) finishNativePort(null);
        Game previous = playing;
        playing = g;
        if (g == null && dvdReader != null) dvdReader.playbackEnded(previous);
        showPad = false;
        confirmQuit = false;
        updateMusic();
        repaint();
    }

    public void setPads(int connected) {
        if (connected > pads) {
            Sfx.chime();
            showToast(connected == 1 ? "GamePad connected" : connected + " GamePads connected");
            showPad = false;
        } else if (connected < pads) {
            showToast("GamePad disconnected");
        }
        pads = connected;
        repaint();
    }

    private volatile String localPairing;
    private Rectangle2D pairingQrHit, pairingLinkHit;
    private volatile String relayPairing;
    private volatile boolean relayEnabled;
    private volatile QrCode relayQr;
    public void showPadOverlay() { showPad = true; repaint(); }

    public void setRelay(String url, boolean enabled) {
        relayEnabled = enabled;
        relayPairing = url;
        pairingQrHit = pairingLinkHit = null;
        relayQr = url == null ? null : QrCode.encode(url);
        repaint();
    }

    public void setServer(String url, String pairingUrl, String code, boolean needsCode) {
        serverOn = url != null;
        padUrl = url == null ? "" : url;
        localPairing = pairingUrl;
        pairingQrHit = pairingLinkHit = null;
        padCode = code == null ? "" : code;
        padNeedsCode = needsCode;
        qr = pairingUrl == null ? null : QrCode.encode(pairingUrl);
        repaint();
    }

    // ---- first boot: fast-cut intro, then the setup guide ------------------------------------

    private Intro intro;
    /** the next intro is 3.0.0's own, not the first boot's trailer */
    private boolean returnPending;
    private boolean introPending;
    private volatile BufferedImage[] introShots;
    private volatile short[] introJingle;
    private boolean shotsStarted;
    private long bootEndedAt;

    /** The first boot: the intro after the start-up animation, then the setup guide. */
    public void startFirstBoot() {
        introPending = true;
        guidePending = true;
        updateMusic();
        repaint();
        makeIntroBeat();     // first, before the start-up animation gets going (it doesn't depend on the pictures)
    }

    /** This version's own opening, if it has one that hasn't been seen: once, after installing or updating. */
    public boolean startReturnIntro(String version, boolean guide) {
        if (!ReturnIntro.due(version, config)) return false;
        introPending = returnPending = true;
        guidePending |= guide;
        updateMusic();
        repaint();
        Thread t = new Thread(() -> introJingle = ReturnIntro.score(), "intro-score");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** An intro is about to play or playing. */
    public boolean introShowing() {
        return introPending || intro != null;
    }

    private void makeIntroBeat() {
        if (introJingle != null) return;
        Thread t = new Thread(() -> {
            FirstBootIntro plan = new FirstBootIntro(new BufferedImage[4], 0);
            introJingle = Tunes.introJingle(FirstBootIntro.BPM, plan.impactBeat(), plan.cutBeats());
        }, "intro-beat");
        t.setDaemon(true);
        t.start();
    }

    /** ↑ ↑ ↓ ↓ ← → ← → B A in the menu: the first-boot intro once more (without the guide after it). */
    private static final String SECRET = "UUDDLRLRBA";
    private final StringBuilder secretSoFar = new StringBuilder();
    private long introShotDelay = 1500;

    /** Notes one menu input towards the secret code; true when it completes it. */
    private boolean secret(char c) {
        if (booting || intro != null || introPending || guide != null || playing != null) return false;
        secretSoFar.append(c);
        if (secretSoFar.length() > SECRET.length()) secretSoFar.deleteCharAt(0);
        if (!secretSoFar.toString().equals(SECRET)) return false;
        secretSoFar.setLength(0);
        Sfx.chime();
        showToast("★ Secret found! Here's the intro once more ★");
        introPending = true;
        shotsStarted = false;
        bootEndedAt = 0;
        introShots = null;
        introShotDelay = 0;                              // nothing else is starting up now
        makeIntroBeat();
        updateMusic();
        repaint();
        return true;
    }

    /** Advances the intro; true while it owns the screen (the menu then does nothing else). */
    private boolean tickIntro() {
        if (introPending && !returnPending && !shotsStarted && getWidth() > 0 && isShowing()) {
            shotsStarted = true;
            renderIntroShots(getWidth(), getHeight());
        }
        if (introPending && !booting) {
            if (bootEndedAt == 0) bootEndedAt = System.currentTimeMillis();
            // wait for the menu pictures and the beat, but never long
            if ((returnPending ? introJingle : introShots) == null && System.currentTimeMillis() - bootEndedAt < 4000) return false;
            introPending = false;
            if (returnPending) {
                intro = new ReturnIntro();
                config.set(ReturnIntro.SEEN, "true");
                config.save();
            } else {
                FirstBootIntro trailer = new FirstBootIntro(introShots != null ? introShots : new BufferedImage[4], gameCount());
                if (!guidePending) trailer.tagline("Have fun playing.");
                intro = trailer;
            }
            introDiv = introFrames = 0;
            short[] beat = introJingle;
            if (beat != null) MenuAudio.get().play(beat, 0.9f);
        }
        if (intro == null) return false;
        if (intro.done()) {
            intro = null;
            introShots = null;
            introBuf = null;
            if (returnPending) introJingle = null;          // the trailer has its own
            returnPending = false;
            updateMusic();
            repaint();
            return false;
        }
        repaint();
        return true;
    }

    /** Any button during the intro skips to the setup guide. */
    private boolean skipIntro() {
        if (intro == null) return false;
        intro.skip();
        MenuAudio.get().stopEffects();
        repaint();
        return true;
    }

    /**
     * Takes the intro's pictures of the menu in the background, while the start-up animation runs:
     * the home screen, the console with the most games, the GamePad screen and page two (or the
     * power menu), drawn by a silent copy of the menu; and makes the intro's beat.
     */
    private void renderIntroShots(int w, int h) {
        java.awt.GraphicsConfiguration conf = getGraphicsConfiguration();
        Thread t = new Thread(() -> {
            Sfx.quiet = Thread.currentThread();
            MenuView v = new MenuView(config, true);
            try {
                Thread.sleep(introShotDelay);               // let the library scan and the GamePad server start first
                while (introJingle == null) Thread.sleep(100);
                // at most 960 wide: a quarter of the work at 1080p (a sixteenth at 4K) and little memory,
                // so the start-up animation keeps running smoothly; the intro zooms through them quickly
                double scale = Math.min(1, 960.0 / w);
                v.setSize((int) Math.round(w * scale), (int) Math.round(h * scale));
                v.setSnapshot(snap);
                v.serverOn = serverOn;
                v.padUrl = padUrl;
                v.padCode = padCode;
                v.padNeedsCode = padNeedsCode;
                v.qr = qr;
                BufferedImage[] shots = new BufferedImage[4];
                shots[0] = v.shot(conf);
                Thread.sleep(250);                           // breathers: the start-up animation runs meanwhile
                int best = -1, most = 0;
                for (int i = 0; i < v.tiles.size(); i++) {
                    if (v.tiles.get(i).count > most) {
                        most = v.tiles.get(i).count;
                        best = i;
                    }
                }
                if (best >= 0) {
                    v.sel = best;
                    v.activate();
                    Thread.sleep(500);                       // covers load in the background
                    shots[1] = v.shot(conf);
                    Thread.sleep(250);
                    v.back();
                }
                if (v.serverOn && v.qr != null) {            // without the server the cut flashes a console instead
                    v.toggleGamepadInfo();
                    shots[2] = v.shot(conf);
                    v.toggleGamepadInfo();
                    Thread.sleep(250);
                }
                if (v.pageCount() > 1) v.page(1);
                else v.showPowerMenu();
                shots[3] = v.shot(conf);
                introShots = shots;
            } catch (Exception | OutOfMemoryError e) {
                System.err.println("[intro] " + e);
            } finally {
                v.shutdownPreview();
                Sfx.quiet = null;
            }
        }, "intro-shots");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** The menu as it looks now (settled), as a picture for the intro. */
    private BufferedImage shot(java.awt.GraphicsConfiguration conf) {
        settle();
        int w = getWidth(), h = getHeight();
        BufferedImage img = conf != null ? conf.createCompatibleImage(w, h) : new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        paint(g);
        g.dispose();
        return img;
    }

    private void shutdownPreview() {
        coverLoader.shutdownNow();
        spriteRenderer.shutdownNow();
    }

    // ---- playing by itself when idle ------------------------------------------------------

    /** Tetris or Pong, played by WII-UU itself after ui.idleGames minutes (default 3) without input */
    private IdleGames idleGames;
    private BufferedImage idleBuf;
    private long lastInput = System.currentTimeMillis();
    private volatile wiiuu.net.GamepadServer.Idle idleSnap;

    /**
     * The phone caught WII-UU cheating (from the GamePad server's thread): busts it on the TV.
     * Not a button press: the idle game goes on.
     */
    public boolean catchCheat() {
        java.util.concurrent.CompletableFuture<Boolean> caught = new java.util.concurrent.CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            IdleGames g = idleGames;
            caught.complete(g != null && g.catchCheat());
            repaint();
        });
        try {
            return caught.get(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            return false;
        }
    }

    /** For the GamePad page: what WII-UU is playing and saying, or null. */
    public wiiuu.net.GamepadServer.Idle idleState() {
        var scene = migrationSnap;
        return scene == null ? idleSnap : scene;
    }

    private boolean idleOwnMusic;                           // an idle sketch plays its own (the menu's pauses)

    private void endIdle() {
        idleGames.stop();
        idleGames = null;
        if (idleOwnMusic) {
            idleOwnMusic = false;
            updateMusic();
        }
    }

    private String idleNow;

    // ---- Choccy Milk: games playing inside WII-UU's window ----------------------------------------------

    private final wiiuu.engine.GameScreen choccyScreen = new wiiuu.engine.GameScreen();
    private java.util.function.BiConsumer<wiiuu.input.PadButton, Boolean> choccyKeys = (b, d) -> { };

    public void setChoccyKeys(java.util.function.BiConsumer<wiiuu.input.PadButton, Boolean> keys) {
        choccyKeys = keys;
    }

    private java.util.function.Consumer<String> choccyStates = a -> { };

    /** Where F2 / F4 / F6 / F7 (save state, load state, slot down / up) go in a Choccy Milk game. */
    public void setChoccyStates(java.util.function.Consumer<String> states) {
        choccyStates = states;
    }

    /** A frame from Choccy Milk (on its reading thread). */
    /** The next Choccy Milk game's upscaler and widescreen stretch. */
    public void choccyLook(String filter, boolean stretch) {
        choccyScreen.look(filter, stretch);
    }

    public void choccyStarting(String message) {
        choccyScreen.starting(message);
        repaint();
    }

    public void choccyFrame(int[] rgb, int w, int h, float aspect) {
        if (playing == null) return;
        choccyScreen.frame(rgb, w, h, aspect);
        repaint();
    }

    /** A card over the Choccy Milk game (an achievement unlocked...). */
    public void choccyAnnounce(String title, String text, boolean trophy) {
        choccyScreen.announce(title, text, trophy, trophy ? 6000 : 4000);
        repaint();
    }

    private void choccyKey(int code, boolean down) {
        wiiuu.input.PadButton b = wiiuu.engine.GameScreen.key(code);
        if (b != null) choccyKeys.accept(b, down);
    }

    /** The game, as big as fits at its aspect ratio, on black; "Choccy Milk" for a moment at the start. */
    private void paintChoccy(Graphics2D g, int w, int h) {
        String where = choccyWhere.get();
        choccyScreen.paint(g, w, h, "Choccy Milk  \u00B7  " + (where == null ? "" : where + "  \u00B7  ")
                + "HOME (or Esc): back to WII-UU  \u00B7  F2 / F4: save / load state", font(Font.BOLD, h * 0.028f));
    }

    private volatile java.util.function.Supplier<String> choccyWhere = () -> null;

    /** Where the Choccy Milk game plays ("on Desktop (9/10 · Superb)"), for the banner at its start; null: say nothing. */
    public void setChoccyWhere(java.util.function.Supplier<String> where) {
        choccyWhere = where;
    }

    // ---- the boss fight (Settings > Developer) -------------------------------------------------------

    private volatile BossFight boss;

    /** Starts the boss fight against WII-UU (it has a gun). */
    void startBoss() {
        IdleGames.musicAllowed = musicEnabled;
        boss = new BossFight(() -> {
            boss = null;
            lastInput = System.currentTimeMillis();
            updateMusic();
            mascot.say("Good fight. No hard feelings? ...I'm keeping the gun.");
            repaint();
        });
        updateMusic();
        repaint();
    }                                 // started from Settings > Developer

    private GamepadLayoutEditor layoutEditor;

    void openGamepadLayoutEditor() {
        if (layoutEditor != null) return;
        layoutEditor = new GamepadLayoutEditor(config, () -> {
            remove(layoutEditor);
            layoutEditor = null;
            lastInput = System.currentTimeMillis();
            revalidate();
            requestFocusInWindow();
            repaint();
        });
        setLayout(new java.awt.BorderLayout());
        add(layoutEditor, java.awt.BorderLayout.CENTER);
        revalidate();
        layoutEditor.transferFocus();
        repaint();
    }

    private MigrationPanel.Playback migration;
    private volatile wiiuu.net.GamepadServer.Idle migrationSnap;

    void startMigration(MigrationPanel.Playback playback) {
        migration = playback;
        migrationSnap = playback.gamepadState();
        setCursor(java.awt.Cursor.getDefaultCursor());
        requestFocusInWindow();
        repaint();
    }

    void endMigration(MigrationPanel.Playback playback, String message) {
        if (migration != playback) return;
        migration = null;
        migrationSnap = null;
        lastInput = System.currentTimeMillis();
        if (message != null) {
            if (settings != null) settings.reloadFromOutside(message);
            else showToast(message);
        }
        repaint();
    }

    public void skipMigration(String id) {
        SwingUtilities.invokeLater(() -> {
            if (migration != null) migration.skip(this, id);
        });
    }

    /** Starts an idle activity right away (by its id; "" = the usual shuffle), once the menu is free. */
    void startIdle(String kind) {
        idleNow = kind;
        repaint();
    }

    private boolean canIdle() {
        return embeddedApp == null && !booting && intro == null && !introPending && guide == null && !guidePending && settings == null && nativePlugin == null && xcloudPanel == null && boss == null
                && playing == null && nativePortPicker == null && !showPad && !confirmQuit && !vizFull && isShowing();
    }

    /** Any input: counts as someone being there; while WII-UU plays by itself, takes over (and does nothing else). */
    private boolean wakeIdle() {
        lastInput = System.currentTimeMillis();
        if (layoutEditor != null || migration != null) return true;
        if (idleGames == null) return false;
        String bye = idleGames.goodbye();
        endIdle();
        idleSnap = null;
        idleBuf = null;
        Sfx.select();
        showToast("WII-UU: \u201c" + bye + "\u201d");
        repaint();
        return true;
    }

    /** Starts, runs or ends the idle games; true while they own the screen. */
    private boolean tickIdle() {
        long now = System.currentTimeMillis();
        if (!canIdle()) {
            lastInput = now;                                 // a game, a dialog: the wait starts again afterwards
            if (idleGames != null) {
                endIdle();
                idleSnap = null;
                repaint();
            }
            return false;
        }
        if (idleGames == null && idleNow != null) {
            idleGames = new IdleGames(idleNow);
            idleNow = null;
        }
        if (idleGames == null) {
            int minutes = config.getInt("ui.idleGames", 3);
            long wait = Long.getLong("wiiuu.idleSeconds", minutes * 60L) * 1000;      // -Dwiiuu.idleSeconds: for trying it out
            if (minutes <= 0 || now - lastInput < wait) return false;
            idleGames = new IdleGames();
        }
        IdleGames.musicAllowed = musicEnabled;
        idleGames.step(now);
        if (idleGames.ownMusic() != idleOwnMusic) {
            idleOwnMusic = !idleOwnMusic;
            updateMusic();
        }
        IdleGames.Line l = idleGames.line();
        idleSnap = new wiiuu.net.GamepadServer.Idle(idleGames.gameName(), idleGames.score(), l.text(), l.id(), l.mood(),
                idleGames.cheatPhase(), false);
        repaint();
        return true;
    }

    /** The idle game, drawn small (a retro picture, and cheap) and enlarged pixel by pixel. */
    private void paintIdle(Graphics2D g, int w, int h) {
        int div = Math.max(1, (int) Math.ceil(w / 640.0));
        int bw = (w + div - 1) / div, bh = (h + div - 1) / div;
        if (idleBuf == null || idleBuf.getWidth() != bw || idleBuf.getHeight() != bh) {
            idleBuf = gc != null ? gc.createCompatibleImage(bw, bh) : new BufferedImage(bw, bh, BufferedImage.TYPE_INT_RGB);
        }
        Graphics2D b = idleBuf.createGraphics();
        idleGames.paint(b, bw, bh, pads == 0);
        b.dispose();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(idleBuf, 0, 0, bw * div, bh * div, null);
    }

    // ---- settings ------------------------------------------------------------------------

    // ---- WII-UU, the little helper in the corner -----------------------------------------------------

    private final Mascot mascot = new Mascot();
    private boolean greeted;
    private long mascotFrom;                                // when it could first be seen
    private Object mascotKey;                               // what's selected, and since when
    private long mascotKeyAt;
    private final java.util.Set<Object> mascotTalkedAbout = new java.util.HashSet<>();
    private boolean mascotSawPad, mascotSawQuit;

    private boolean mascotShown() {
        return config.getBool("ui.mascot", true) && revealed && !booting && intro == null && guide == null
                && playing == null && !vizFull && getWidth() > 0;
    }

    /** What it notices: hello, the GamePad code, the power menu, and what you rest on. True if it spoke. */
    private boolean tickMascot() {
        long now = System.currentTimeMillis();
        if (mascotFrom == 0) mascotFrom = now;
        if (!greeted && now - mascotFrom > 1500) {
            greeted = true;
            mascot.say(Mascot.greeting());
            return true;
        }
        if (showPad != mascotSawPad) {
            mascotSawPad = showPad;
            if (showPad) mascot.sayOne("Point your phone's camera at the code!", "Scan me! Well, the code. Not me.");
            return showPad;
        }
        if (confirmQuit != mascotSawQuit) {
            mascotSawQuit = confirmQuit;
            if (confirmQuit) mascot.sayOne("Leaving already?", "Noooo, stay a little!", "Okay... I'll be here.");
            return confirmQuit;
        }
        if (showPad || confirmQuit || settings != null) return false;
        Object key = inDock ? "dock" + dockSel : sel >= 0 && sel < tiles.size() ? tiles.get(sel).id() : null;
        if (key == null) return false;
        if (!key.equals(mascotKey)) {
            mascotKey = key;
            mascotKeyAt = now;
            return false;
        }
        // rested on something for a moment, and it's been quiet a while: a word about it (once each)
        if (now - mascotKeyAt < 1800 || mascot.quietFor() < 20000 || mascotTalkedAbout.contains(key)) return false;
        mascotTalkedAbout.add(key);
        String line = inDock ? (dockSel < Dock.values().length ? dockLine(Dock.values()[dockSel]) : "Open " + dockLabel(dockSel) + " from the bottom bar.") : tileLine(tiles.get(sel));
        if (line == null || random.nextInt(3) == 0) return false;          // not about everything
        mascot.say(line);
        return true;
    }

    private final java.util.Random random = new java.util.Random();

    private String tileLine(Tile t) {
        if (t.game != null) {
            String name = t.game.name();
            if (name.length() > 28) name = name.substring(0, 26) + "\u2026";
            String[] lines = {name + "? Classic.", "Ooh, " + name + ". Good one.", name + "! Press A, you know you want to."};
            return lines[random.nextInt(lines.length)];
        }
        if (t.favorite != null) return t.favorite.name() + " · X: Unpin";
        if (t.system == null) return null;
        String s = t.system.shortName();
        if (t.system.id().equals("reactions")) return "Reaction videos! I'm in those, you know.";
        if (t.system.id().equals("openbased")) return "OpenBased: videos, on a console. Fancy.";
        if (t.count == 0) return "No " + s + " games yet. Copy some into roms/" + t.system.id() + " and press \u2212.";
        String[] lines = {s + "! Good taste.", t.count == 1 ? "One " + s + " game. Quality over quantity." : t.count + " " + s + " games in there!",
                "Ooh, " + s + ". I remember that one."};
        return lines[random.nextInt(lines.length)];
    }

    private static String dockLine(Dock d) {
        return switch (d) {
            case GAMEPAD -> "Your phone can be the GamePad. Scan the code!";
            case SETTINGS -> "Settings! I'll come with you.";
            case REFRESH -> "Tap to refresh games. Hold to start or stop copyparty.";
            case POWER -> "Don't press that. Or do. I'm not your boss.";
        };
    }

    private void paintMascot(Graphics2D g, Layout L) {
        if (!mascotShown()) return;
        float s = L.h * 0.046f;
        float footX = Math.max(L.w * 0.03f + s * 1.4f, L.w * 0.07f), footY = L.h - L.dockH * 0.27f - s * 0.25f;
        if (hlInit) mascot.look(hl[0] + hl[2] / 2, hl[1] + hl[3] / 2);
        float shelfX = (float) (dockRect(L, dockStart()).getX() - dockRect(L, dockStart()).getWidth() * 0.9f);
        float bubbleW = Math.max(L.w * 0.16f, shelfX - (footX + s * 1.8f) - s * 0.5f);
        mascot.paint(g, footX, footY, s, false, bubbleW);
    }

    // ---- RetroAchievements --------------------------------------------------------------------------

    private wiiuu.core.Achievements achievements;

    public void setAchievements(wiiuu.core.Achievements a) {
        achievements = a;
    }

    /** A phone filled in a sign-in the TV asked for. */
    public void phoneFormDone(String title, String message, boolean ok) {
        showToast(title + ": " + message);
        if (ok) Sfx.chime();
        else Sfx.bump();
        if (settings != null) settings.reloadFromOutside(title + ": " + message);
        repaint();
    }

    /** After a game: what you unlocked (toast, and WII-UU is impressed). */
    public void achievementsUnlocked(List<wiiuu.core.Achievements.Unlock> got) {
        int points = 0;
        for (wiiuu.core.Achievements.Unlock u : got) points += u.points();
        showToast(got.size() == 1 ? "Achievement unlocked: " + got.get(0).title() + " (" + points + " points)"
                : got.size() + " achievements unlocked (" + points + " points)");
        Sfx.chime();
        mascot.say(got.size() == 1 ? "You got \u201c" + got.get(0).title() + "\u201d! Nice."
                : got.size() + " achievements in one go? Show-off.");
        repaint();
    }

    private SettingsScreen settings;
    private volatile NativePluginScreen nativePlugin;
    private DvdReaderPanel dvdReader;
    private volatile EmbeddedAppSession embeddedApp;
    private volatile XboxCloudNativeScreen xcloudPanel;
    private volatile YouTubeTvSession youtubeTv;

    public Object volumeContext() {
        Object app = embeddedApp;
        if (app == null) app = youtubeTv;
        if (app == null) app = xcloudPanel;
        if (app == null) app = nativePlugin;
        if (app == null) app = cinema;
        return app != null ? app : boss;
    }

    public boolean changePlaybackVolume(int delta, java.util.function.BiConsumer<java.awt.Window, Integer> overlay) {
        if (youtubeTv != null) {
            youtubeTv.changeVolume(delta);
            return true;
        }
        if (xcloudPanel != null && xcloudPanel.changeVolume(delta, overlay)) return true;
        if (embeddedApp != null) {
            Integer level = embeddedApp.changeVolume(delta);
            if (level != null) {
                overlay.accept(SwingUtilities.getWindowAncestor(this), level);
                return true;
            }
        }
        return false;
    }

    public boolean youtubeTvShowing() {
        return youtubeTv != null;
    }

    private void openYouTubeTv(wiiuu.core.PluginStore.Entry entry) {
        var bounds = getGraphicsConfiguration().getBounds();
        var position = new java.awt.Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
        youtubeTv = new YouTubeTvSession();
        updateMusic();
        youtubeTv.start(config, entry, position, (session, problem) -> {
            if (youtubeTv != session) return;
            youtubeTv = null;
            lastInput = System.currentTimeMillis();
            updateMusic();
            requestFocusInWindow();
            if (problem != null) showToast(problem, 8000);
            repaint();
        });
        repaint();
    }

    private void closeXboxCloud() {
        if (xcloudPanel == null) return;
        xcloudPanel.close();
        xcloudPanel = null;
        updateMusic();
        if (screen == Screen.HOME) setSnapshot(snap);
        lastInput = System.currentTimeMillis();
        requestFocusInWindow();
        repaint();
    }

    private void openXboxCloud(wiiuu.core.PluginStore.Entry entry) {
        if (xcloudPanel != null) return;
        xcloudPanel = new XboxCloudNativeScreen(config, entry, this::repaint, this::closeXboxCloud, actions::xboxControllerFrames);
        xcloudPanel.onStreamActivity(this::updateMusic);
        Sfx.select();
        repaint();
    }

    private void openEmbeddedPlugin(wiiuu.core.PluginStore.Entry entry) {
        if (embeddedApp != null || !wiiuu.core.PluginStore.enabled(config, entry)) return;
        try {
            var owner = SwingUtilities.getWindowAncestor(this);
            embeddedApp = EmbeddedAppSession.open(entry, config,
                    owner instanceof javax.swing.JFrame f ? f : null, this::closeEmbeddedPlugin);
            actions.embeddedInputChanged(true);
            setLayout(new java.awt.BorderLayout());
            add(embeddedApp.component(), java.awt.BorderLayout.CENTER);
            updateMusic();
            revalidate();
            embeddedApp.component().requestFocusInWindow();
            repaint();
        } catch (RuntimeException e) { showToast("Could not open " + entry.name() + ": " + e.getMessage()); }
    }

    private void closeEmbeddedPlugin() {
        EmbeddedAppSession app = embeddedApp;
        if (app == null) return;
        app.closeAndWait();
        embeddedApp = null;
        actions.embeddedInputChanged(false);
        remove(app.component());
        lastInput = System.currentTimeMillis();
        updateMusic();
        revalidate();
        requestFocusInWindow();
        repaint();
    }

    public void shutdownEmbeddedPlugin() {
        EmbeddedAppSession app = embeddedApp;
        if (app != null) app.closeAndWait();
        if (dvdReader != null) dvdReader.close();
    }

    public boolean embeddedGameRunning() {
        EmbeddedAppSession app = embeddedApp;
        return app != null && app.gameRunning();
    }

    public boolean embeddedButton(int player, wiiuu.input.PadButton button, boolean down) {
        EmbeddedAppSession app = embeddedApp;
        if (app == null) return false;
        SwingUtilities.invokeLater(() -> {
            if (embeddedApp == app) app.button(player, button, down);
        });
        return true;
    }

    public boolean embeddedStick(int player, int stick, float x, float y) {
        EmbeddedAppSession app = embeddedApp;
        if (app == null) return false;
        SwingUtilities.invokeLater(() -> {
            if (embeddedApp == app) app.stick(player, stick, x, y);
        });
        return true;
    }

    public void focusActiveApp() {
        EmbeddedAppSession app = embeddedApp;
        if (app != null) app.component().requestFocusInWindow();
        else requestFocusInWindow();
    }

    private void closeNativePlugin() {
        if (nativePlugin == null) return;
        if (dvdReader != null) {
            dvdReader.close();
            dvdReader = null;
        } else {
            nativePlugin.close();
        }
        nativePlugin = null;
        lastInput = System.currentTimeMillis();
        updateMusic();
        repaint();
    }
    private void openNativePlugin(wiiuu.core.PluginStore.Entry entry) {
        nativePlugin = new NativePluginScreen(entry.name(), this::repaint, this::closeNativePlugin);
        nativePlugin.start(config, entry);
        repaint();
    }

    private void openDvdReader() {
        dvdReader = new DvdReaderPanel(this::repaint, this::closeNativePlugin, actions::launchDisc, actions::closeGame);
        nativePlugin = dvdReader.screen();
        updateMusic();
        dvdReader.scan();
    }


    /** A disc was put in and mounted at {@code root} (null: it couldn't be). */
    public void discInserted(java.nio.file.Path root) {
        if (root == null) {
            showToast("Couldn't open the disc. Make sure udisks2 is installed, then put it in again.", 6000);
            return;
        }
        if (dvdReader != null) {
            dvdReader.discInserted();
            return;
        }
        boolean on = wiiuu.core.PluginStore.active(config).stream().anyMatch(wiiuu.core.PluginStore.Entry::discPlugin);
        String name = root.getFileName() == null ? "" : ": " + root.getFileName();
        showToast("Disc ready" + name + (on ? " - open DVD Reader" : " - turn on DVD Reader in Settings (F1) > System > Plugin store"), 6000);
    }

    /** Shows the settings on the TV (F1, the dock's Settings, or Main). */
    public void openSettings(SettingsScreen.Services services) {
        openSettings(services, false, null);
    }

    /** Opens the viewer directly, retaining the current game library and cursor. */
    public void openAchievements(SettingsScreen.Services services, Game game) {
        openSettings(services, true, game);
    }

    private void openSettings(SettingsScreen.Services services, boolean achievementsOnly, Game game) {
        if (settings != null || embeddedApp != null || nativePlugin != null || xcloudPanel != null || youtubeTv != null
                || guide != null || intro != null || booting || playing != null) return;
        settings = new SettingsScreen(this, services, achievementsOnly, game);
        repaint();
    }

    public boolean settingsShowing() {
        return settings != null;
    }

    // ---- setup guide ---------------------------------------------------------------------

    private SetupGuide guide;
    private boolean guidePending;

    /** Shows the setup guide (once the start-up animation is over); first start, or Settings. */
    public void startGuide() {
        guidePending = true;
        repaint();
    }

    /** Whether the setup guide is on screen (or about to be). */
    public boolean guideShowing() {
        return guide != null || guidePending;
    }

    boolean gameRunning() { return playing != null; }

    public int padCount() {
        return pads;
    }

    QrCode pairingQr() {
        if (!serverOn) return null;
        return relayEnabled ? relayQr : qr;
    }

    String pairingUrl() {
        if (!serverOn) return "";
        if (relayEnabled) return relayPairing == null ? "" : relayPairing;
        return localPairing != null ? localPairing : padUrl;
    }

    /** Both pairing surfaces use the exact QR URL, including its code or relay capability. */
    void openPairingInBrowser() {
        String url = pairingUrl();
        if (url.isBlank()) { showToast("The GamePad server is off"); return; }
        Thread browser = new Thread(() -> {
            try {
                java.net.URI target = java.net.URI.create(url);
                if (!"http".equalsIgnoreCase(target.getScheme()) && !"https".equalsIgnoreCase(target.getScheme()))
                    throw new IllegalArgumentException("Unsupported pairing address");
                if (!java.awt.Desktop.isDesktopSupported()
                        || !java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE))
                    throw new UnsupportedOperationException("No desktop browser");
                java.awt.Desktop.getDesktop().browse(target);
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> showToast("Could not open the browser. Open the pairing link manually."));
            }
        }, "pairing-browser");
        browser.setDaemon(true);
        browser.start();
    }

    private boolean pairingHit(double x, double y) {
        return showPad && serverOn && (pairingQrHit != null && pairingQrHit.contains(x, y)
                || pairingLinkHit != null && pairingLinkHit.contains(x, y));
    }

    String pairingCode() {
        return padCode;
    }

    boolean pairingNeedsCode() {
        return padNeedsCode;
    }

    int gameCount() {
        int n = 0;
        for (var e : snap.games().entrySet()) if (e.getKey() != Systems.OPENBASED && e.getKey() != Systems.REACTIONS) n += e.getValue().size();
        return n;
    }

    /** True while the start-up animation plays. */
    public boolean isBooting() {
        return booting;
    }

    public void showToast(String text) {
        showToast(text, 3200);
    }

    private void showToast(String text, long ms) {
        toast = text;
        toastUntil = System.currentTimeMillis() + ms;
        repaint();
    }

    public void setSoundsEnabled(boolean on) {
        Sfx.setEnabled(on);
    }

    /** Background music on the menu; it fades out while a game runs. */
    public void setMusicEnabled(boolean on) {
        musicEnabled = on;
        vizOn = config.getBool("ui.visualizer", true);
        String choice = config.get("ui.musicTrack", MenuTracks.DEFAULT).trim();
        if (on && !booting && !choice.equals(musicChoice)) {
            musicChoice = choice;
            int gen = ++musicGen;
            upNext = null;
            if (choice.equals(ExtendedMix.ID)) {
                MenuAudio.get().onLoopEnd(null);
                playMix(gen, 0, null, true);
                updateMusic();
                return;
            }
            List<String> list = MenuTracks.playlist(musicFolder());
            boolean all = choice.equals(MenuTracks.ALL);
            String first = all ? MenuTracks.DEFAULT : list.contains(choice) ? choice : MenuTracks.DEFAULT;
            MenuAudio.get().onLoopEnd(null);
            renderMusic(gen, first, (loop, id) -> {
                MenuAudio.get().setMusic(loop, id);
                musicTitle = MenuTracks.name(first, musicFolder());
                SwingUtilities.invokeLater(this::updateMusic);
                if (all) takeTurns(gen, list, list.indexOf(first));
            });
        }
        updateMusic();
    }

    /** Each track plays twice, then the next one fades in. */
    private void takeTurns(int gen, List<String> list, int playing) {
        if (list.size() < 2) return;
        int next = (playing + 1) % list.size();
        renderMusic(gen, list.get(next), (loop, id) -> {
            upNext = loop;
            upNextId = id;
            MenuAudio.get().onLoopEnd(times -> {
                short[] n = upNext;
                if (times < 2 || n == null || gen != musicGen) return;
                upNext = null;
                MenuAudio.get().setMusic(n, upNextId);
                musicTitle = MenuTracks.name(list.get(next), musicFolder());
                takeTurns(gen, list, next);
            });
        });
    }

    /**
     * The Extended Mix, a segment at a time: segment {@code i} is made in the background and queued
     * to follow the one playing; when it starts, the next one is made. {@code track} is segment i's
     * track when the previous segment already made it.
     */
    private void playMix(int gen, int i, short[] track, boolean first) {
        Thread t = new Thread(() -> {
            ExtendedMix.Segment seg;
            try {
                seg = ExtendedMix.segment(i, track);
            } catch (RuntimeException | OutOfMemoryError e) {
                return;                                    // the segment playing goes on looping
            }
            if (gen != musicGen) return;
            Runnable started = () -> {
                musicTitle = seg.title();
                playMix(gen, i + 1, seg.following(), false);
            };
            if (first) {
                MenuAudio.get().setMusic(seg.pcm(), "mix:" + seg.index());
                started.run();
                SwingUtilities.invokeLater(this::updateMusic);
            } else {
                MenuAudio.get().queue(seg.pcm(), "mix:" + seg.index(), started);
            }
        }, "menu-mix");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** Renders (up to a few seconds on a Pi) off the Swing thread; WII-UU's own tune if it fails. */
    private void renderMusic(int gen, String id, java.util.function.BiConsumer<short[], String> then) {
        Thread t = new Thread(() -> {
            String made = id;
            short[] loop = MenuTracks.load(id, musicFolder());
            if (loop == null) loop = MenuTracks.load(made = MenuTracks.DEFAULT, null);
            if (loop != null && gen == musicGen) then.accept(loop, made);
        }, "menu-music");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private java.nio.file.Path musicFolder() {
        return config.home().resolve("music");
    }

    private void updateMusic() {
        // not while the first boot's intro (with its own beat) is pending or playing
        MenuAudio.get().musicOn(!sleeping && musicEnabled && revealed && playing == null && intro == null && !introPending && !idleOwnMusic && boss == null
                && cinema == null && embeddedApp == null && youtubeTv == null && dvdReader == null
                && (xcloudPanel == null || !xcloudPanel.streamActive()));
    }

    private void buildHomeTiles() {
        tiles.clear();
        boolean hideEmpty = config.getBool("ui.hideEmpty", false);
        for (GameSystem s : Systems.MENU) {
            int n = snap.of(s).size();
            if (config.hidden(s) || (hideEmpty && n == 0)) continue;
            if (s == Systems.OPENBASED && !wiiuu.core.OpenBased.configured(config)) continue;   // a channel once set up
            if (s == Systems.REACTIONS && n == 0) continue;                                        // once there's a pack
            tiles.add(new Tile(s, null, n));
        }
        if (wiiuu.core.PluginStore.active(config).stream().anyMatch(p -> p.id().equals("xcloud"))) {
            XboxCloudFavorites pins = new XboxCloudFavorites(config.userHome());
            for (var favorite : pins.all()) {
                Tile tile = new Tile(null, null, 0);
                tile.favorite = favorite;
                tiles.add(tile);
                coverLoader.execute(() -> {
                    BufferedImage art = pins.cachedCover(favorite.id());
                    SwingUtilities.invokeLater(() -> { tile.favoriteCover = art; repaint(); });
                });
            }
        }
    }

    private void buildGameTiles() {
        tiles.clear();
        if (openSystem == null) return;
        for (Game g : snap.of(openSystem)) tiles.add(new Tile(openSystem, g, 0));
    }

    // ---- MenuActions --------------------------------------------------------------------

    private final RefreshHold refreshHold = new RefreshHold();

    private boolean refreshAvailable() {
        return !modal() && settings == null && guide == null && !booting && intro == null
                && !introPending && migration == null && nativePlugin == null && xcloudPanel == null
                && embeddedApp == null && youtubeTv == null && layoutEditor == null && boss == null && cinema == null
                && !vizFull && idleGames == null;
    }

    private boolean refreshSelected() {
        return inDock && dockSel == Dock.REFRESH.ordinal();
    }

    private long holdTime() { return System.nanoTime() / 1_000_000; }

    private void beginRefresh(String source) {
        if (refreshAvailable()) {
            lastInput = System.currentTimeMillis();
            refreshHold.begin(source, holdTime());
        }
    }

    private void finishRefresh(String source) {
        if (!refreshHold.is(source)) return;
        if (!refreshAvailable()) { refreshHold.cancel(); return; }
        if (refreshHold.tick(holdTime())) toggleCopyParty();
        if (refreshHold.release(source)) refresh();
    }

    private void toggleCopyParty() {
        Sfx.select();
        actions.toggleCopyParty();
        repaint();
    }

    public void showCopyPartyNotice(String text) {
        showToast(text, 15000);
    }

    private boolean modal() {
        return playing != null || showPad || confirmQuit || nativePortPicker != null;
    }

    @Override
    public void navigate(int dx, int dy) {
        if (youtubeTv != null) {
            if (dy < 0) youtubeTv.send(YouTubeTvSession.Key.Up);
            else if (dy > 0) youtubeTv.send(YouTubeTvSession.Key.Down);
            else if (dx < 0) youtubeTv.send(YouTubeTvSession.Key.Left);
            else if (dx > 0) youtubeTv.send(YouTubeTvSession.Key.Right);
            return;
        }
        if (nativePortPicker != null) { moveNativePort(dy != 0 ? dy : dx); return; }
        hoveredAchievementGame = null;
        if (embeddedApp != null) return;
        // The changelog is a separate Swing window, not an in-menu overlay.
        // Its controller focus must take precedence over menu navigation.
        if (ChangelogDialog.controllerNavigate(dx, dy)) return;
        if (xcloudPanel != null && migration == null) { xcloudPanel.navigate(dx, dy); return; }
        if (nativePlugin != null && migration == null) { nativePlugin.navigate(dx, dy); return; }
        if (wakeIdle()) return;
        if (skipBoot()) return;
        if (skipIntro()) return;
        if (settings != null) {
            settings.navigate(dx, dy);
            settings.touch();
            repaint();
            return;
        }
        if (cinema != null && playing == null) {
            cinema.navigate(dx, dy);
            repaint();
            return;
        }
        secret(dy < 0 ? 'U' : dy > 0 ? 'D' : dx < 0 ? 'L' : 'R');
        if (guide != null) {
            guide.navigate(dx, dy);
            repaint();
            return;
        }
        if (confirmQuit) {
            int n = powerItems().size(), step = dy != 0 ? dy : dx;
            int next = Math.max(0, Math.min(n - 1, powerSel + step));
            if (next == powerSel) Sfx.bump();
            else {
                powerSel = next;
                Sfx.move();
            }
            repaint();
            return;
        }
        if (modal()) return;
        if (inDock) {
            if (dy < 0 && !tiles.isEmpty()) {
                inDock = false;
                Sfx.move();
            } else if (dx != 0 && dockSel + dx >= 0 && dockSel + dx < dockCount()) {
                dockSel += dx;
                Sfx.move();
            } else {
                Sfx.bump();
            }
            repaint();
            return;
        }
        if (tiles.isEmpty()) {
            if (dy > 0) {
                inDock = true;
                Sfx.move();
            } else Sfx.bump();
            repaint();
            return;
        }
        int page = sel / PER_PAGE, local = sel % PER_PAGE, row = local / COLS, col = local % COLS;
        int last = tiles.size() - 1;
        int target = sel;
        if (dx > 0) {
            if (col < COLS - 1 && sel + 1 <= last) target = sel + 1;
            else if ((page + 1) * PER_PAGE <= last) target = Math.min(last, (page + 1) * PER_PAGE + row * COLS);
        } else if (dx < 0) {
            if (col > 0) target = sel - 1;
            else if (page > 0) target = (page - 1) * PER_PAGE + row * COLS + COLS - 1;
        } else if (dy > 0) {
            int lastOnPage = Math.min(last, page * PER_PAGE + PER_PAGE - 1);
            if (row < ROWS - 1 && sel + COLS <= lastOnPage) target = sel + COLS;
            else if (row < ROWS - 1 && (lastOnPage % PER_PAGE) / COLS > row) target = lastOnPage;
            else {
                inDock = true;
                Sfx.move();
                repaint();
                return;
            }
        } else if (dy < 0) {
            if (row > 0) target = sel - COLS;
        }
        if (target == sel) Sfx.bump();
        else {
            sel = target;
            Sfx.move();
        }
        repaint();
    }

    @Override
    public void activate() {
        if (youtubeTv != null) { youtubeTv.send(YouTubeTvSession.Key.Enter); return; }
        if (nativePortPicker != null) { finishNativePort(nativePortPicker.choices().get(nativePortSel).id()); return; }
        if (xcloudPanel != null && migration == null) { xcloudPanel.activate(); return; }
        if (nativePlugin != null && migration == null) { nativePlugin.activate(); return; }
        if (migration != null) { migration.confirm(this); return; }
        if (wakeIdle()) return;
        if (skipBoot()) return;
        if (skipIntro()) return;
        if (settings != null) {
            settings.activate();
            settings.touch();
            repaint();
            return;
        }
        if (cinema != null && playing == null) {
            cinema.activate();
            repaint();
            return;
        }
        if (secret('A')) return;
        if (guide != null) {
            guide.activate();
            repaint();
            return;
        }
        if (vizFull) {
            back();
            return;
        }
        if (confirmQuit) {
            choosePower(powerSel);
            return;
        }
        if (showPad) {
            showPad = false;
            Sfx.back();
            repaint();
            return;
        }
        if (playing != null) return;
        if (inDock) {
            Sfx.select();
            if (dockSel >= Dock.values().length) {
                wiiuu.core.PluginStore.Entry plugin = dockPlugins.get(dockSel - Dock.values().length);
                if (plugin.embeddedPlugin()) { openEmbeddedPlugin(plugin); return; }
                if (plugin.nativePlugin()) { openNativePlugin(plugin); return; }
                if (plugin.discPlugin()) { openDvdReader(); return; }
                if (plugin.tvPlugin()) { openYouTubeTv(plugin); return; }
                if (plugin.externalPlugin() && plugin.id().equals("xcloud")) {
                    openXboxCloud(plugin);
                    return;
                }
                wiiuu.core.PluginStore.launch(config, plugin,
                        message -> SwingUtilities.invokeLater(() -> showToast(message)));
                return;
            }
            switch (Dock.values()[dockSel]) {
                case GAMEPAD -> showPad = true;
                case SETTINGS -> SwingUtilities.invokeLater(actions::openSettings);
                case REFRESH -> refresh();
                case POWER -> {
                    confirmQuit = true;
                    powerSel = 0;
                }
            }
            repaint();
            return;
        }
        if (sel >= tiles.size()) {
            Sfx.bump();
            return;
        }
        Tile t = tiles.get(sel);
        Sfx.select();
        if (t.favorite != null) {
            wiiuu.core.PluginStore.active(config).stream().filter(p -> p.id().equals("xcloud")).findFirst().ifPresent(entry -> {
                openXboxCloud(entry);
                if (xcloudPanel != null) xcloudPanel.launchFavorite(t.favorite);
            });
            return;
        }
        if (screen == Screen.HOME && t.system == Systems.OPENBASED && actions.openBased() != null) {
            homeSel = sel;
            cinema = new Cinema(this, actions.openBased(), actions::launch);   // the lights go down
            updateMusic();
        } else if (screen == Screen.HOME) {
            homeSel = sel;
            openSystem = t.system;
            screen = Screen.GAMES;
            buildGameTiles();
            sel = 0;
            scrollPage = 0;
            hlInit = false;
            if (tiles.isEmpty()) inDock = false;
            String why = wiiuu.core.OpenBased.lastProblem();
            if (t.system == Systems.OPENBASED && tiles.isEmpty() && why != null) showToast(why);
        } else {
            actions.launch(t.game);
        }
        repaint();
    }

    @Override
    public void back() {
        if (youtubeTv != null) { youtubeTv.send(YouTubeTvSession.Key.Escape); return; }
        if (nativePortPicker != null) { finishNativePort(null); return; }
        if (xcloudPanel != null && migration == null) { xcloudPanel.back(); return; }
        if (dvdReader != null && migration == null) { dvdReader.back(); return; }
        if (nativePlugin != null && migration == null) { closeNativePlugin(); return; }
        if (migration != null) { migration.back(this); return; }
        if (wakeIdle()) return;
        if (skipBoot()) return;
        if (skipIntro()) return;
        if (settings != null) {
            settings.back();
            settings.touch();
            repaint();
            return;
        }
        if (cinema != null && playing == null) {
            cinema.back();
            repaint();
            return;
        }
        secret('B');
        if (guide != null) {
            guide.back();
            repaint();
            return;
        }
        if (vizFull) {
            vizFull = false;
            repaint();
            return;
        }
        if (confirmQuit || showPad) {
            confirmQuit = false;
            showPad = false;
            Sfx.back();
        } else if (playing != null) {
            return;
        } else if (inDock && !tiles.isEmpty()) {
            inDock = false;
            Sfx.back();
        } else if (screen == Screen.GAMES) {
            screen = Screen.HOME;
            inDock = false;
            buildHomeTiles();
            sel = Math.min(homeSel, Math.max(0, tiles.size() - 1));
            scrollPage = page();
            hlInit = false;
            Sfx.back();
        } else {
            Sfx.bump();
        }
        repaint();
    }

    @Override
    public void page(int delta) {
        if (nativePortPicker != null) { moveNativePort(delta); return; }
        if (xcloudPanel != null && migration == null) { xcloudPanel.page(delta); return; }
        if (nativePlugin != null && migration == null) { nativePlugin.page(delta); return; }
        if (wakeIdle()) return;
        if (skipBoot()) return;
        if (skipIntro()) return;
        if (settings != null) {
            settings.page(delta);
            settings.touch();
            repaint();
            return;
        }
        if (cinema != null && playing == null) {
            cinema.page(delta);
            repaint();
            return;
        }
        if (guide != null) {
            guide.page(delta);
            repaint();
            return;
        }
        if (modal() || tiles.isEmpty()) return;
        int pages = pageCount();
        int p = page() + delta;
        if (p < 0 || p >= pages) {
            Sfx.bump();
            return;
        }
        inDock = false;
        sel = Math.min(tiles.size() - 1, p * PER_PAGE + sel % PER_PAGE);
        Sfx.move();
        repaint();
    }

    private Game hoveredAchievementGame;

    private boolean gameActionsAvailable() {
        return screen == Screen.GAMES && !modal() && !booting && !introPending
                && intro == null && guide == null && !guidePending && settings == null
                && embeddedApp == null && nativePlugin == null && xcloudPanel == null && migration == null
                && boss == null && cinema == null && !vizFull && idleGames == null;
    }

    private boolean hasAchievementAction(int index) {
        return gameActionsAvailable() && index >= 0 && index < tiles.size()
                && wiiuu.core.Achievements.supports(tiles.get(index).game);
    }

    private int achievementActionIndex() {
        if (!gameActionsAvailable()) return -1;
        if (hoveredAchievementGame != null) {
            for (int i = 0; i < tiles.size(); i++)
                if (hoveredAchievementGame.equals(tiles.get(i).game) && hasAchievementAction(i)) return i;
        }
        return !inDock && hasAchievementAction(sel) ? sel : -1;
    }

    private Rectangle2D achievementActionRect(Layout layout, int index) {
        Rectangle2D tile = tileRect(layout, index, scrollPage);
        double h = Math.max(19, tile.getHeight() * 0.20), w = tile.getWidth() * 0.90;
        return new Rectangle2D.Double(tile.getCenterX() - w / 2,
                tile.getMaxY() - h - tile.getHeight() * 0.055, w, h);
    }

    private void hoverAchievementGame(int x, int y) {
        Game next = null;
        if (gameActionsAvailable()) {
            Layout layout = geom();
            for (int i = Math.max(0, (int) Math.floor(scrollPage) * PER_PAGE);
                 i < Math.min(tiles.size(), ((int) Math.ceil(scrollPage) + 1) * PER_PAGE); i++) {
                if (hasAchievementAction(i) && tileRect(layout, i, scrollPage).contains(x, y)) {
                    next = tiles.get(i).game;
                    break;
                }
            }
        }
        if (!java.util.Objects.equals(next, hoveredAchievementGame)) {
            hoveredAchievementGame = next;
            repaint();
        }
    }

    private boolean openGameAchievements(int index) {
        if (!hasAchievementAction(index)) return false;
        Game game = tiles.get(index).game;
        sel = index;
        inDock = false;
        hoveredAchievementGame = null;
        Sfx.select();
        actions.openAchievements(game);
        repaint();
        return true;
    }

    private boolean clickAchievementAction(int x, int y) {
        int index = achievementActionIndex();
        return index >= 0 && achievementActionRect(geom(), index).contains(x, y) && openGameAchievements(index);
    }

    private void paintGameAchievementAction(Graphics2D g, Layout layout) {
        int index = achievementActionIndex();
        if (index < 0) return;
        Rectangle2D button = achievementActionRect(layout, index);
        if (button.getMaxX() <= 0 || button.getMinX() >= layout.w) return;
        RoundRectangle2D shape = new RoundRectangle2D.Double(button.getX(), button.getY(),
                button.getWidth(), button.getHeight(), button.getHeight(), button.getHeight());
        g.setColor(new Color(18, 28, 44, 238));
        g.fill(shape);
        g.setColor(new Color(255, 213, 79));
        g.setStroke(new BasicStroke(1.4f));
        g.draw(shape);
        g.setStroke(new BasicStroke(1));
        float h = (float) button.getHeight();
        g.setColor(Color.WHITE);
        drawFitted(g, "Y  Achievements", Font.BOLD, (float) button.getCenterX(),
                (float) button.getCenterY(), (float) button.getWidth() * 0.87f, h * 0.52f);
    }

    private boolean canUnpinHomeFavorite() {
        return screen == Screen.HOME && !inDock && sel >= 0 && sel < tiles.size()
                && tiles.get(sel).favorite != null && !modal() && !booting && !introPending
                && intro == null && guide == null && !guidePending && settings == null
                && nativePlugin == null && xcloudPanel == null && migration == null
                && boss == null && cinema == null && !vizFull && idleGames == null;
    }

    private boolean unpinHomeFavorite() {
        if (!canUnpinHomeFavorite()) return false;
        var favorite = tiles.get(sel).favorite;
        try {
            XboxCloudFavorites pins = new XboxCloudFavorites(config.userHome());
            if (pins.contains(favorite.id())) pins.toggle(favorite.id(), favorite.name(), favorite.cover());
            int previous = sel;
            setSnapshot(snap);
            sel = Math.max(0, Math.min(previous, tiles.size() - 1));
            scrollPage = page();
            hlInit = false;
            Sfx.select();
            showToast("Unpinned " + favorite.name());
        } catch (java.io.IOException error) {
            showToast("Could not remove pin: " + error.getMessage());
        }
        repaint();
        return true;
    }

    /** Every phone / controller button: the setup guide's controller test sees them all. */
    @Override
    public boolean pressed(int player, wiiuu.input.PadButton b, boolean down) {
        if (down) lastInput = System.currentTimeMillis();
        if (youtubeTv != null) {
            if (b == wiiuu.input.PadButton.HOME && down) youtubeTv.close();
            // A and B use activate/back. The router already handles direction repeat.
            return b != wiiuu.input.PadButton.A && b != wiiuu.input.PadButton.B;
        }
        String refreshSource = "pad:" + player + ":" + b;
        if (!down && refreshHold.is(refreshSource)) {
            finishRefresh(refreshSource);
            return true;
        }
        if (nativePortPicker != null) {
            // Let the router deliver normal A/B and direction navigation, but absorb other shortcuts.
            if (b == wiiuu.input.PadButton.HOME) { if (down) back(); return true; }
            if (b == wiiuu.input.PadButton.PLUS) { if (down) activate(); return true; }
            if (b == wiiuu.input.PadButton.X || b == wiiuu.input.PadButton.Y || b == wiiuu.input.PadButton.MINUS) return true;
            return false;
        }
        if (ChangelogDialog.controllerButton(b, down)) return true;
        if (xcloudPanel != null && migration == null) {
            if (b == wiiuu.input.PadButton.HOME) {
                if (down) closeXboxCloud();
                return true;
            }
            if (b == wiiuu.input.PadButton.X) {
                if (down) xcloudPanel.toggleFocusedFavorite();
                return true;
            }
        }
        if (migration != null) {
            if (down) {
                if (b == wiiuu.input.PadButton.A || b == wiiuu.input.PadButton.PLUS) migration.confirm(this);
                else if (b == wiiuu.input.PadButton.B || b == wiiuu.input.PadButton.HOME) migration.back(this);
            }
            return true;
        }
        if (boss != null) {
            BossFight f = boss;
            SwingUtilities.invokeLater(() -> f.pad(b, down));
            return true;
        }
        if (b == wiiuu.input.PadButton.Y && !inDock && hasAchievementAction(sel)) {
            if (down) openGameAchievements(sel);
            return true;
        }
        if (b == wiiuu.input.PadButton.X && canUnpinHomeFavorite()) {
            if (down) unpinHomeFavorite();
            return true;
        }
        if (refreshAvailable() && (b == wiiuu.input.PadButton.MINUS
                || (b == wiiuu.input.PadButton.A && refreshSelected()))) {
            if (down) beginRefresh(refreshSource);
            return true;
        }
        if (guide == null || booting || intro != null) return false;
        boolean used = guide.pressed(player, b, down);
        if (used) repaint();
        return used;
    }

    @Override
    public void toggleGamepadInfo() {
        if (nativePortPicker != null) return;
        if (xcloudPanel != null || nativePlugin != null) { return; }
        if (wakeIdle()) return;
        if (skipBoot()) return;
        if (skipIntro()) return;
        if (settings != null) {
            settings.plus();
            settings.touch();
            repaint();
            return;
        }
        if (guide != null) return;
        if (playing != null || confirmQuit) return;
        showPad = !showPad;
        if (showPad) Sfx.select();
        else Sfx.back();
        repaint();
    }

    @Override
    public void refresh() {
        if (nativePortPicker != null) return;
        if (wakeIdle()) return;
        if (settings != null) return;
        showToast("Looking for games...");
        actions.refresh();
    }

    private int page() {
        return tiles.isEmpty() ? 0 : sel / PER_PAGE;
    }

    private int pageCount() {
        return Math.max(1, (tiles.size() + PER_PAGE - 1) / PER_PAGE);
    }

    // ---- keyboard & mouse ---------------------------------------------------------------

    private void installInput() {
        addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if (nativePortPicker != null) return;
                if (xcloudPanel != null && xcloudPanel.keyTyped(e.getKeyChar())) {
                    repaint();
                } else if (migration == null && guide != null && guide.wantsKeys()) {
                    guide.keyTyped(e.getKeyChar());
                    repaint();
                } else if (migration == null && settings != null && settings.wantsKeys()) {
                    settings.keyTyped(e.getKeyChar());
                    settings.touch();
                    repaint();
                }
            }

            @Override
            public void keyReleased(KeyEvent e) {
                if (refreshHold.is("key:" + e.getKeyCode())) {
                    finishRefresh("key:" + e.getKeyCode());
                    return;
                }
                if (boss != null) boss.key(e.getKeyCode(), false);
                if (choccyScreen.showing() && playing != null) choccyKey(e.getKeyCode(), false);
            }

            @Override
            public void keyPressed(KeyEvent e) {
                if (youtubeTv != null) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE || e.getKeyCode() == KeyEvent.VK_F10) youtubeTv.close();
                    return;
                }
                if (nativePortPicker != null) {
                    switch (e.getKeyCode()) {
                        case KeyEvent.VK_UP, KeyEvent.VK_LEFT, KeyEvent.VK_W, KeyEvent.VK_A, KeyEvent.VK_PAGE_UP -> moveNativePort(-1);
                        case KeyEvent.VK_DOWN, KeyEvent.VK_RIGHT, KeyEvent.VK_S, KeyEvent.VK_D, KeyEvent.VK_PAGE_DOWN -> moveNativePort(1);
                        case KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> activate();
                        case KeyEvent.VK_ESCAPE, KeyEvent.VK_BACK_SPACE -> back();
                        default -> { }
                    }
                    return;
                }
                if (xcloudPanel != null && (xcloudPanel.keyPressed(e) || xcloudPanel.wantsKeys())) {
                    repaint();
                    return;
                }
                if (migration != null) {
                    switch (e.getKeyCode()) {
                        case KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> activate();
                        case KeyEvent.VK_ESCAPE, KeyEvent.VK_BACK_SPACE -> back();
                        default -> { }
                    }
                    return;
                }
                if (boss != null) {
                    boss.key(e.getKeyCode(), true);
                    return;
                }
                if (choccyScreen.showing() && playing != null) {
                    String state = switch (e.getKeyCode()) {          // save states, with RetroArch's keys
                        case KeyEvent.VK_F2 -> "save";
                        case KeyEvent.VK_F4 -> "load";
                        case KeyEvent.VK_F6 -> "slotdown";
                        case KeyEvent.VK_F7 -> "slotup";
                        default -> null;
                    };
                    if (state != null) choccyStates.accept(state);
                    else if (e.getKeyCode() == KeyEvent.VK_ESCAPE) actions.closeGame();
                    else choccyKey(e.getKeyCode(), true);
                    return;
                }
                if (wakeIdle()) return;
                if (skipBoot()) return;
                if (guide != null && guide.wantsKeys()) {
                    guide.keyPressed(e);
                    repaint();
                    return;
                }
                if (settings != null) {
                    settings.touch();
                    repaint();
                    if (settings.wantsKeys()) {
                        settings.keyPressed(e);
                        return;
                    }
                    if (e.getKeyCode() == KeyEvent.VK_F1) {
                        settings.close();
                        return;
                    }
                }
                if (e.isControlDown() && e.getKeyCode() == KeyEvent.VK_Q) {
                    if (playing != null) actions.closeGame();
                    return;
                }
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_LEFT, KeyEvent.VK_A -> navigate(-1, 0);
                    case KeyEvent.VK_RIGHT, KeyEvent.VK_D -> navigate(1, 0);
                    case KeyEvent.VK_UP, KeyEvent.VK_W -> navigate(0, -1);
                    case KeyEvent.VK_DOWN, KeyEvent.VK_S -> navigate(0, 1);
                    case KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> {
                        if (refreshAvailable() && refreshSelected()) beginRefresh("key:" + e.getKeyCode());
                        else {
                            activate();
                            if (sleeping) wakeKey = e.getKeyCode();
                        }
                    }
                    case KeyEvent.VK_ESCAPE, KeyEvent.VK_BACK_SPACE -> back();
                    case KeyEvent.VK_PAGE_UP, KeyEvent.VK_Q -> page(-1);
                    case KeyEvent.VK_PAGE_DOWN, KeyEvent.VK_E -> page(1);
                    case KeyEvent.VK_F1 -> actions.openSettings();
                    case KeyEvent.VK_F2 -> toggleGamepadInfo();
                    case KeyEvent.VK_F5 -> {
                        if (refreshAvailable()) beginRefresh("key:" + e.getKeyCode());
                        else refresh();
                    }
                    case KeyEvent.VK_V -> toggleVisualizer();
                    case KeyEvent.VK_X -> unpinHomeFavorite();
                    case KeyEvent.VK_Y -> { if (!inDock) openGameAchievements(sel); }
                    default -> { }
                }
            }
        });
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                if (wakeStandby()) return;
                if (youtubeTv != null) {
                    if (e.getButton() == MouseEvent.BUTTON3) youtubeTv.close();
                    return;
                }
                if (nativePortPicker != null) {
                    if (e.getButton() == MouseEvent.BUTTON3) back();
                    else if (e.getButton() == MouseEvent.BUTTON1) {
                        List<Rectangle2D> rows = nativePortRects();
                        int first = nativePortFirst();
                        for (int i = 0; i < rows.size(); i++) if (rows.get(i).contains(e.getPoint())) {
                            nativePortSel = first + i;
                            activate();
                            break;
                        }
                    }
                    return;
                }
                if (migration != null) {
                    if (e.getButton() == MouseEvent.BUTTON1) migration.click(MenuView.this, e.getX(), e.getY());
                    return;
                }
                if (boss != null) return;
                if (xcloudPanel != null) {
                    if (e.getButton() == MouseEvent.BUTTON3) closeXboxCloud();
                    else if (e.getButton() == MouseEvent.BUTTON1) xcloudPanel.click(e.getX(), e.getY());
                    return;
                }
                if (nativePlugin != null) {
                    if (e.getButton() == MouseEvent.BUTTON3) back();
                    else if (e.getButton() == MouseEvent.BUTTON1) nativePlugin.click(e.getX(), e.getY());
                    return;
                }
                if (wakeIdle()) return;
                if (skipBoot()) return;
                if (skipIntro()) return;
                if (settings != null) {
                    settings.click(e.getX(), e.getY());
                    settings.touch();
                    repaint();
                    return;
                }
                if (guide != null) {
                    guide.click(e.getX(), e.getY());
                    repaint();
                    return;
                }
                if (showPad) {
                    if (e.getButton() == MouseEvent.BUTTON1 && pairingHit(e.getX(), e.getY())) {
                        Sfx.select(); openPairingInBrowser();
                    } else { showPad = false; repaint(); }
                    return;
                }
                if (playing != null) return;
                if (cinema != null) {
                    if (e.getButton() == MouseEvent.BUTTON3) cinema.back();
                    else cinema.click(e.getX(), e.getY(), e.getClickCount());
                    repaint();
                    return;
                }
                if (vizFull) {
                    back();
                    return;
                }
                if (mascotShown() && !showPad && !confirmQuit && mascot.hit(e.getX(), e.getY())) {
                    mascot.sayOne(Mascot.POKED);
                    Sfx.select();
                    repaint();
                    return;
                }
                if (showPad || confirmQuit) {
                    if (confirmQuit) {
                        List<Rectangle2D> rs = powerRects();
                        for (int i = 0; i < rs.size(); i++) {
                            if (rs.get(i).contains(e.getPoint())) {
                                powerSel = i;
                                choosePower(i);
                                return;
                            }
                        }
                    }
                    back();
                    return;
                }
                if (e.getButton() == MouseEvent.BUTTON1 && clickAchievementAction(e.getX(), e.getY())) return;
                Layout L = geom();
                for (int i = dockStart(); i < dockEnd(); i++) {
                    if (dockRect(L, i).contains(e.getPoint())) {
                        inDock = true;
                        dockSel = i;
                        if (refreshSelected() && e.getButton() == MouseEvent.BUTTON1) beginRefresh("mouse");
                        else activate();
                        repaint();
                        return;
                    }
                }
                for (int i = 0; i < tiles.size(); i++) {
                    if (tileRect(L, i, scrollPage).contains(e.getPoint())) {
                        boolean again = !inDock && sel == i;
                        inDock = false;
                        sel = i;
                        if (again || e.getClickCount() >= 2) activate();
                        else Sfx.move();
                        repaint();
                        return;
                    }
                }
                if (e.getButton() == MouseEvent.BUTTON3) back();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && refreshHold.is("mouse")) {
                    if (dockRect(geom(), Dock.REFRESH.ordinal()).contains(e.getPoint())) finishRefresh("mouse");
                    else refreshHold.cancel();
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (refreshHold.is("mouse") && !dockRect(geom(), Dock.REFRESH.ordinal()).contains(e.getPoint()))
                    refreshHold.cancel();
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                if (sleeping || nativePortPicker != null) return;
                hoverAchievementGame(e.getX(), e.getY());
                int index = achievementActionIndex();
                boolean achievementLink = index >= 0 && achievementActionRect(geom(), index).contains(e.getPoint());
                boolean link = achievementLink || (settings == null && (guide != null ? guide.pairingHit(e.getX(), e.getY()) : pairingHit(e.getX(), e.getY())));
                setCursor(java.awt.Cursor.getPredefinedCursor(link ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (refreshHold.is("mouse")) refreshHold.cancel();
                hoveredAchievementGame = null;
                repaint();
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                if (wakeStandby()) return;
                if (youtubeTv != null) return;
                if (nativePortPicker != null) { moveNativePort(e.getWheelRotation()); return; }
                hoveredAchievementGame = null;
                if (xcloudPanel != null) { xcloudPanel.page(e.getWheelRotation()); return; }
                if (nativePlugin != null) { nativePlugin.page(e.getWheelRotation()); return; }
                if (wakeIdle()) return;
                if (settings != null) {
                    settings.wheel(e.getWheelRotation());
                    settings.touch();
                    repaint();
                    return;
                }
                if (cinema != null && playing == null) {
                    cinema.wheel(e.getWheelRotation());
                    repaint();
                    return;
                }
                if (!modal() && guide == null && intro == null && !booting && e.getY() >= geom().dockY) {
                    inDock = true;
                    dockSel = Math.max(0, Math.min(dockCount() - 1, dockSel + Integer.signum(e.getWheelRotation())));
                    repaint();
                    return;
                }
                page(e.getWheelRotation() > 0 ? 1 : -1);
            }
        };
        addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusLost(java.awt.event.FocusEvent e) {
                refreshHold.cancel();
                wakeKey = KeyEvent.VK_UNDEFINED;
            }
        });
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
    }

    // ---- animation ----------------------------------------------------------------------

    private void tick() {
        if (sleeping) return;
        if (refreshHold.active()) {
            if (!refreshAvailable()) refreshHold.cancel();
            else if (refreshHold.tick(holdTime())) toggleCopyParty();
        }
        if (layoutEditor != null || embeddedApp != null || youtubeTv != null) return;
        if (migration != null) {
            if (migration.finished()) endMigration(migration, migration.result());
            else {
                migrationSnap = migration.gamepadState();
                repaint();
            }
            return;
        }
        boolean dirty = tickBoot();
        if (boss != null && settings == null) {
            boss.step();
            repaint();
            return;
        }
        if (tickIntro()) return;
        if (nativePlugin != null || xcloudPanel != null) return;
        if (cinema != null && settings == null) {           // no idle play in the cinema; its motion keeps going
            if (!cinema.tick()) {
                cinema = null;
                updateMusic();
                repaint();
            } else if (cinema.animating()) {
                repaint();
            }
            return;
        }
        if (tickIdle()) return;
        if (settings != null) {
            if (!settings.tick()) {
                settings = null;
                repaint();
                return;
            }
            if (settings.covers()) {
                if (settings.needsFrame()) repaint();
                return;
            }
            dirty = true;
        }
        if (guide != null) {
            if (!guide.tick()) {
                guide = null;
                repaint();
                return;
            }
            if (guide.covers()) {
                // the guide hides the menu: nothing below needs frames, and the guide only while it moves
                if (guide.needsFrame()) repaint();
                return;
            }
            dirty = true;
        } else if (guidePending && !introPending && intro == null && !booting && playing == null && isShowing()) {
            guidePending = false;
            guide = new SetupGuide(this, config, () -> { });
            dirty = true;
        }
        long sec = System.currentTimeMillis() / 1000;
        if (sec != lastSecond) {
            lastSecond = sec;
            dirty = true;
        }
        if (toast != null && System.currentTimeMillis() > toastUntil + 400) {
            toast = null;
            dirty = true;
        }
        if (toast != null && System.currentTimeMillis() > toastUntil) dirty = true; // fading out
        if (playing == null && getWidth() > 0) {
            float target = page();
            if (Math.abs(scrollPage - target) > 0.001f) {
                scrollPage += (target - scrollPage) * 0.2f;
                if (Math.abs(scrollPage - target) < 0.002f) scrollPage = target;
                dirty = true;
            }
            Layout L = geom();
            Rectangle2D t = cursorTarget(L);
            if (t != null) {
                float[] goal = {(float) t.getX(), (float) t.getY(), (float) t.getWidth(), (float) t.getHeight()};
                if (!hlInit) {
                    System.arraycopy(goal, 0, hl, 0, 4);
                    hlInit = true;
                    dirty = true;
                }
                for (int i = 0; i < 4; i++) {
                    float d = goal[i] - hl[i];
                    if (Math.abs(d) > 0.3f) {
                        hl[i] += d * 0.32f;
                        dirty = true;
                    } else hl[i] = goal[i];
                }
            }
            if (revealAt > 0) {
                if (System.currentTimeMillis() - revealAt < TILE_IN_DELAY_MS * PER_PAGE + TILE_IN_MS) dirty = true;
                else revealAt = 0;                   // every tile has arrived
            }
            for (int i = 0; i < tiles.size(); i++) {
                Tile tile = tiles.get(i);
                float goal = (!inDock && i == sel && !modal()) ? 1.06f : 1f;
                if (Math.abs(tile.scale - goal) > 0.001f) {
                    tile.scale += (goal - tile.scale) * 0.25f;
                    dirty = true;
                }
            }
        }
        // the visualizer moves while music plays (about 30 frames a second)
        if ((vizFull || vizOn && playing == null && !booting) && (++vizTick & 1) == 0
                && (vizFull || MenuAudio.get().musicAudible() || vizFading())) dirty = true;
        if (mascotShown() && (tickMascot() || mascot.needsFrame())) dirty = true;
        if (dirty) repaint();
    }

    private int vizTick;
    private long vizQuietSince;

    /** True for a second after the music stops, so the bars sink instead of freezing. */
    private boolean vizFading() {
        if (MenuAudio.get().musicAudible()) {
            vizQuietSince = 0;
            return true;
        }
        if (vizQuietSince == 0) vizQuietSince = System.currentTimeMillis();
        return System.currentTimeMillis() - vizQuietSince < 1200;
    }

    /** V: the full-screen visualizer on and off. */
    public void toggleVisualizer() {
        if (nativePlugin != null) { return; }
        if (playing != null || booting) return;
        vizFull = !vizFull;
        if (vizFull) Sfx.select();
        else Sfx.back();
        repaint();
    }

    /** Runs the animations to completion (for offscreen snapshots). */
    public void settle() {
        syncSprites = true;
        booting = false;
        revealed = true;
        revealAt = 0;
        for (int i = 0; i < 200; i++) tick();
    }

    private Rectangle2D cursorTarget(Layout L) {
        if (inDock) {
            Rectangle2D r = dockRect(L, dockSel);
            return new Rectangle2D.Double(r.getX() - 6, r.getY() - 6, r.getWidth() + 12, r.getHeight() + 12);
        }
        if (tiles.isEmpty()) return null;
        Rectangle2D r = tileRect(L, sel, page());
        double grow = 1.06, gw = r.getWidth() * grow, gh = r.getHeight() * grow;
        return new Rectangle2D.Double(r.getCenterX() - gw / 2 - 5, r.getCenterY() - gh / 2 - 5, gw + 10, gh + 10);
    }

    // ---- boot animation -----------------------------------------------------------------

    private double bootSeconds() {
        return bootStart == 0 ? 0 : (System.nanoTime() - bootStart) / 1e9;
    }

    /** Advances the start-up sequence; true while it needs frames. */
    private boolean tickBoot() {
        if (!booting) return false;
        if (bootStart == 0) {
            if (!isShowing() || getWidth() <= 0) return false;
            // start a moment after the window appears (macOS animates into full screen first)
            bootStart = System.nanoTime() + (long) (BOOT_DELAY * 1e9);
        }
        double t = bootSeconds();
        if (!chimed && t >= 0.75) {
            chimed = true;
            Sfx.boot();
        }
        if (!warmed && t >= 1.8) warmMenu();
        if (!revealed && t >= BOOT_REVEAL) reveal();
        if (t >= BOOT_END) {
            booting = false;
            bootBg = bootLogoImg = bootSheenImg = bootTagImg = null;     // free the caches
            bootCacheKey = null;
            setMusicEnabled(musicEnabled);                  // now synthesize the music, off the animation
        }
        return true;
    }

    // tiles rise into place and fade in one after another; drawn 1:1, so it stays cheap
    private static final long TILE_IN_MS = 380, TILE_IN_DELAY_MS = 40;

    /** 0..1: how far tile i has arrived after the boot screen (1 = in place). */
    private float tileAppear(int i) {
        if (!revealed) return 0f;
        if (revealAt == 0) return 1f;
        long since = System.currentTimeMillis() - revealAt - (i % PER_PAGE) * TILE_IN_DELAY_MS;
        return (float) easeOut(since / (double) TILE_IN_MS);
    }

    private boolean warmed;

    /**
     * While the logo shows, get the menu ready: queue the first page's tile pictures for the
     * background renderer and build the top bar and dock, so the first menu frames are cheap.
     */
    private void warmMenu() {
        warmed = true;
        if (getWidth() <= 0) return;
        Layout L = geom();
        int first = page() * PER_PAGE;
        for (int i = first; i < Math.min(tiles.size(), first + PER_PAGE); i++) {
            sprite(tiles.get(i), L, 1f);
            if (i == sel) sprite(tiles.get(i), L, SPRITE_SCALE);
        }
        gc = getGraphicsConfiguration();
        // the background, top bar and dock take a few hundred ms to draw the first time: do it on a
        // worker thread and hand the pictures over, so the spinner keeps turning meanwhile
        int w = getWidth(), h = getHeight();
        Thread t = new Thread(() -> {
            String top = topKeyFor(L), dock = dockKeyFor(L);
            BufferedImage b = renderBackground(w, h), tb = renderTopBar(L), d = renderDock(L);
            SwingUtilities.invokeLater(() -> {
                if (bg == null && getWidth() == w && getHeight() == h) bg = b;
                if (topKey == null && top.equals(topKeyFor(geom()))) {
                    topCache = tb;
                    topKey = top;
                }
                if (dockKey == null && dock.equals(dockKeyFor(geom()))) {
                    dockCache = d;
                    dockKey = dock;
                }
            });
        }, "menu-warmup");
        t.setDaemon(true);
        t.start();
    }

    private void reveal() {
        revealed = true;
        revealAt = System.currentTimeMillis();
        updateMusic();
    }

    /** Any key, click or GamePad button skips ahead to the menu. */
    private boolean skipBoot() {
        if (!booting || revealed || bootStart == 0) return false;     // not on screen yet
        bootStart -= (long) ((BOOT_REVEAL - bootSeconds()) * 1e9);
        chimed = true;                                      // skipping means no chime
        reveal();
        repaint();
        return true;
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static double easeOut(double v) {
        v = clamp01(v);
        return 1 - Math.pow(1 - v, 3);
    }

    /**
     * Everything the boot screen draws is rendered once into images at the window's size, so each
     * frame only blits a few pictures (text outlines and gradients are far too slow to redo 60
     * times a second, especially on a Retina screen).
     */
    private void prepareBoot(Layout L) {
        String key = (int) L.w + "x" + (int) L.h;
        if (key.equals(bootCacheKey)) return;
        int w = (int) L.w + 1, h = (int) L.h + 1;
        GraphicsConfiguration gc = this.gc;
        bootBg = gc != null ? gc.createCompatibleImage(w, h, Transparency.OPAQUE) : new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D b = bootBg.createGraphics();
        b.setPaint(new GradientPaint(0, 0, BOOT_TOP, 0, h, BOOT_BOTTOM));
        b.fillRect(0, 0, w, h);
        b.dispose();

        // the logo: "WII-" in text grey, "UU" in the accent blue; plus a white copy for the sheen
        float size = L.h * 0.12f;
        Font f = font(Font.BOLD, size);
        java.awt.font.FontRenderContext frc = new java.awt.font.FontRenderContext(null, true, true);
        java.awt.font.GlyphVector a = f.createGlyphVector(frc, "WII-"), u = f.createGlyphVector(frc, "UU");
        float splitX = (float) a.getLogicalBounds().getWidth();
        Shape left = a.getOutline(), right = u.getOutline(splitX, 0);
        Rectangle2D bb = left.getBounds2D().createUnion(right.getBounds2D());
        int pad = (int) (size * 0.08f);
        int lw = (int) Math.ceil(bb.getWidth()) + pad * 2, lh = (int) Math.ceil(bb.getHeight()) + pad * 2;
        bootLogoImg = layer(lw, lh);
        bootSheenImg = layer(lw, lh);
        for (BufferedImage img : new BufferedImage[]{bootLogoImg, bootSheenImg}) {
            Graphics2D lg = img.createGraphics();
            quality(lg);
            lg.translate(pad - bb.getX(), pad - bb.getY());
            boolean sheen = img == bootSheenImg;
            lg.setColor(sheen ? Color.WHITE : TEXT);
            lg.fill(left);
            lg.setColor(sheen ? Color.WHITE : ACCENT);
            lg.fill(right);
            lg.dispose();
        }

        Font tf = font(Font.PLAIN, L.h * 0.028f);
        String line = "Your games, the Wii U way";
        FontMetrics fm = getFontMetrics(tf);
        bootTagImg = layer(fm.stringWidth(line) + 4, fm.getHeight() + 4);
        Graphics2D tg = bootTagImg.createGraphics();
        quality(tg);
        tg.setFont(tf);
        tg.setColor(TEXT_DIM);
        tg.drawString(line, 2, 2 + fm.getAscent());
        tg.dispose();
        bootCacheKey = key;
    }

    /**
     * White start screen: a soft ring of light spreads, the WII-UU logo rises into place and a sheen
     * crosses it, a tagline and a spinner appear, then everything fades into the menu.
     */
    private void paintBoot(Graphics2D g0, Layout L) {
        double t = bootSeconds();
        float fade = (float) (1 - easeOut((t - BOOT_REVEAL) / (BOOT_END - BOOT_REVEAL)));
        if (fade <= 0) return;
        prepareBoot(L);
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, fade));
        float w = L.w, h = L.h, cx = w / 2, cy = h * 0.46f;
        if (fade >= 1f) {
            g.drawImage(bootBg, 0, 0, null);
        } else {
            // fading out: a flat fill blends far faster than a full-screen picture
            g.setComposite(AlphaComposite.Src);
            g.setColor(new Color(BOOT_FADE.getRed(), BOOT_FADE.getGreen(), BOOT_FADE.getBlue(), Math.round(fade * 255)));
            g.setComposite(AlphaComposite.SrcOver);
            g.fillRect(0, 0, (int) w + 1, (int) h + 1);
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, fade));
        }

        // a ring of light spreading from the centre
        double ring = clamp01((t - 0.25) / 1.6);
        if (ring > 0 && ring < 1) {
            float rad = (float) (easeOut(ring) * w * 0.42f);
            float ra = (float) ((1 - ring) * 0.35);
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, fade * ra));
            g.setColor(ACCENT);
            g.setStroke(new BasicStroke(h * 0.006f));
            g.draw(new Ellipse2D.Float(cx - rad, cy - rad, rad * 2, rad * 2));
        }

        // the logo rises and settles; while fading out it zooms gently towards the viewer
        double in = easeOut((t - 0.35) / 0.7);
        if (in > 0) {
            int lw = bootLogoImg.getWidth(), lh = bootLogoImg.getHeight();
            double zoom = (0.94 + 0.06 * in) * (1 + 0.06 * (1 - fade));
            java.awt.geom.AffineTransform at = new java.awt.geom.AffineTransform();
            at.translate(cx, cy + (1 - in) * h * 0.03);
            at.scale(zoom, zoom);
            at.translate(-lw / 2.0, -lh / 2.0);
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (fade * in)));
            g.drawImage(bootLogoImg, at, null);
            // a sheen sweeps across the letters: the white copy, shown through a few soft strips
            double sweep = (t - 1.05) / 0.8;
            if (sweep > 0 && sweep < 1) {
                double centre = -lw * 0.2 + sweep * lw * 1.4, band = lw * 0.16;
                Graphics2D sg = (Graphics2D) g.create();
                sg.transform(at);
                Shape base = sg.getClip();
                int strips = 7;
                for (int k = 0; k < strips; k++) {
                    double x0 = centre - band / 2 + k * band / strips;
                    double edge = Math.abs(k - (strips - 1) / 2.0) / ((strips - 1) / 2.0);  // 0 middle .. 1 edge
                    sg.setClip(base);
                    sg.clip(new Rectangle2D.Double(x0, 0, band / strips + 0.5, lh));
                    sg.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (fade * 0.7 * (1 - edge * edge))));
                    sg.drawImage(bootSheenImg, 0, 0, null);
                }
                sg.dispose();
            }
        }

        // tagline
        double tag = clamp01((t - 1.45) / 0.5);
        if (tag > 0) {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (fade * tag)));
            g.drawImage(bootTagImg, Math.round(cx - bootTagImg.getWidth() / 2f),
                    Math.round((float) (cy + h * 0.1f - bootTagImg.getHeight() * 0.75f + (1 - tag) * h * 0.01f)), null);
        }

        // spinner, bottom right: twelve dots, a bright one chasing round
        double spin = clamp01((t - 1.7) / 0.4);
        if (spin > 0) {
            float r = h * 0.028f, sx = w - h * 0.09f, sy = h - h * 0.09f, dot = h * 0.0065f;
            g.setColor(ACCENT);
            for (int i = 0; i < 12; i++) {
                double ang = i * Math.PI / 6 - Math.PI / 2;
                double lead = ((t * 12) % 12 - i + 12) % 12;          // 0 = brightest
                float a = (float) (fade * spin * (0.18 + 0.82 * Math.max(0, 1 - lead / 6)));
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, a));
                g.fill(new Ellipse2D.Double(sx + Math.cos(ang) * r - dot, sy + Math.sin(ang) * r - dot, dot * 2, dot * 2));
            }
        }
        g.dispose();
    }

    // ---- layout -------------------------------------------------------------------------

    private Layout geom() {
        float w = Math.max(getWidth(), 640), h = Math.max(getHeight(), 400);
        float topH = h * 0.1f;
        float dockH = h * 0.17f;
        float dockY = h - dockH;
        float marginX = w * 0.06f;
        float gridX = marginX, gridY = topH + h * 0.035f;
        float gridW = w - 2 * marginX, gridH = dockY - gridY - h * 0.05f;
        float cellW = gridW / COLS, cellH = gridH / ROWS;
        float tileH = cellH * 0.84f;
        float tileW = Math.min(cellW * 0.88f, tileH * 1.25f);
        return new Layout(w, h, topH, gridX, gridY, gridW, gridH, cellW, cellH, tileW, tileH, dockY, dockH);
    }

    private Rectangle2D tileRect(Layout L, int index, float scroll) {
        int page = index / PER_PAGE, local = index % PER_PAGE;
        int r = local / COLS, c = local % COLS;
        float x = L.gridX + (page - scroll) * (L.w) + c * L.cellW + (L.cellW - L.tileW) / 2;
        float y = L.gridY + r * L.cellH + (L.cellH - L.tileH) / 2;
        return new Rectangle2D.Float(x, y, L.tileW, L.tileH);
    }

    private Rectangle2D dockRect(Layout L, int i) {
        int n = dockEnd() - dockStart();
        i -= dockStart();
        float size = Math.min(L.dockH * 0.48f, L.w * 0.86f / (n * 1.9f + 0.9f));
        float gap = size * 1.9f;
        float total = n * size + (n - 1) * (gap - size);
        float x = (L.w - total) / 2 + i * gap;
        float y = L.dockY + L.dockH * 0.14f;
        return new Rectangle2D.Float(x, y, size, size);
    }

    /** The Power menu card: a title, then one full-width button per choice. */
    private Rectangle2D powerCard() {
        float w = Math.max(getWidth(), 640), h = Math.max(getHeight(), 400);
        int n = powerItems().size();
        float bh = h * 0.075f, gap = h * 0.018f;
        float cw = Math.min(w * 0.4f, 520), ch = h * 0.16f + n * (bh + gap) + h * 0.03f;
        return new Rectangle2D.Float((w - cw) / 2, (h - ch) / 2, cw, ch);
    }

    private List<Rectangle2D> powerRects() {
        Rectangle2D card = powerCard();
        float h = Math.max(getHeight(), 400), bh = h * 0.075f, gap = h * 0.018f;
        float x = (float) card.getX() + (float) card.getWidth() * 0.1f, bw = (float) card.getWidth() * 0.8f;
        List<Rectangle2D> out = new ArrayList<>();
        for (int i = 0; i < powerItems().size(); i++) {
            out.add(new Rectangle2D.Float(x, (float) card.getY() + h * 0.16f + i * (bh + gap), bw, bh));
        }
        return out;
    }

    // ---- painting -----------------------------------------------------------------------

    @Override
    protected void paintComponent(Graphics g0) {
        if (sleeping) {
            g0.setColor(Color.BLACK);
            g0.fillRect(0, 0, getWidth(), getHeight());
            return;
        }
        if (embeddedApp != null) return;
        long paintStart = FPS_DEBUG ? System.nanoTime() : 0;
        try {
            paintFrame(g0);
            if (BETA_BUILD) {
                Graphics2D badge = (Graphics2D) g0.create();
                badge.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                badge.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                String label = wiiuu.core.BuildInfo.badge();
                int bw = badge.getFontMetrics().stringWidth(label) + 24, bh = 24, bx = Math.max(4, (getWidth() - bw) / 2);
                badge.setColor(new Color(35, 27, 12, 230));
                badge.fillRoundRect(bx, 6, bw, bh, 12, 12);
                badge.setColor(new Color(255, 205, 100));
                badge.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                badge.drawString(label, bx + 12, 23);
                badge.dispose();
            }
        } finally {
            if (FPS_DEBUG) countFrame(System.nanoTime() - paintStart);
        }
    }

    /**
     * -Dwiiuu.fps=true (wiiuu --fps): frames per second and paint time in the log, every two
     * seconds and whenever the screen changes (start-up, intro, setup guide, menu).
     */
    private static final boolean BETA_BUILD = wiiuu.core.BuildInfo.beta();
    private static final boolean FPS_DEBUG = Boolean.getBoolean("wiiuu.fps");
    private long fpsSince, fpsNanos;
    private int fpsFrames;
    private String fpsPhase;

    private void countFrame(long nanos) {
        long now = System.currentTimeMillis();
        String phase = booting ? "start-up" : intro != null ? "intro" : guide != null ? "setup guide" : "menu";
        if (!phase.equals(fpsPhase) && fpsFrames > 0) printFps(now);
        fpsPhase = phase;
        if (fpsSince == 0) fpsSince = now;
        fpsFrames++;
        fpsNanos += nanos;
        if (now - fpsSince >= 2000) printFps(now);
    }

    private void printFps(long now) {
        System.out.printf(java.util.Locale.ROOT, "[fps] %.1f frames/s, %.1f ms per frame (%s%s)%n",
                fpsFrames * 1000.0 / Math.max(1, now - fpsSince), fpsNanos / 1e6 / fpsFrames, fpsPhase,
                "intro".equals(fpsPhase) && introBuf != null ? ", drawn at " + introBuf.getWidth() + "x" + introBuf.getHeight() : "");
        fpsSince = now;
        fpsFrames = 0;
        fpsNanos = 0;
    }

    /** The intro is drawn this many times smaller, then enlarged pixel by pixel (0: not chosen yet). */
    private int introDiv;
    private BufferedImage introBuf;
    /** recent intro drawing times, in ms (smoothed), and frames since the size last changed */
    private double introMs;
    private int introFrames;

    /**
     * The first-boot intro, drawn small and enlarged: drawing it at full size (4K on a TV) took a
     * Raspberry Pi a third of a second per frame. It starts at no more than 960 pixels wide and
     * gets smaller (not below 640) while frames still take too long. The enlarging is pixel doubling (smooth
     * enlarging costs more than drawing the frame); the fast cuts hide the coarser pixels.
     */
    private void paintIntro(Graphics2D g, int w, int h) {
        if (introDiv == 0) introDiv = Math.max(1, (int) Math.ceil(w / (intro.cinematic() ? 1920.0 : 960.0)));
        int bw = Math.max(1, (w + introDiv - 1) / introDiv), bh = Math.max(1, (h + introDiv - 1) / introDiv);
        if (introBuf == null || introBuf.getWidth() != bw || introBuf.getHeight() != bh) {
            introBuf = gc != null ? gc.createCompatibleImage(bw, bh) : new BufferedImage(bw, bh, BufferedImage.TYPE_INT_RGB);
        }
        long start = System.nanoTime();
        Graphics2D b = introBuf.createGraphics();
        intro.paint(b, bw, bh);
        b.dispose();
        double ms = (System.nanoTime() - start) / 1e6;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, intro.cinematic()
                ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(introBuf, 0, 0, bw * introDiv, bh * introDiv, null);
        // drawing it (not the enlarging, which costs the same at any size) still slow: smaller, down to 640 wide
        introMs = introFrames == 0 ? ms : introMs * 0.8 + ms * 0.2;
        if (++introFrames >= 6 && introMs > 16 && w / (introDiv + 1) >= 640) {
            introDiv++;
            introFrames = 0;
        }
    }

    private void paintFrame(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        Layout L = geom();
        gc = getGraphicsConfiguration();
        if (youtubeTv != null) {
            g.setColor(BG_BOTTOM);
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(TEXT);
            g.setFont(font(Font.BOLD, L.h * 0.06f));
            drawCentered(g, "YouTube TV", L.w / 2, L.h * 0.47f);
            g.setColor(TEXT_DIM);
            g.setFont(font(Font.PLAIN, L.h * 0.028f));
            drawCentered(g, "HOME or F10 to return to WII-UU", L.w / 2, L.h * 0.53f);
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (nativePortPicker != null) {
            paintBackground(g);
            paintTopBarCached(g, L);
            if (tiles.isEmpty()) paintEmpty(g, L); else paintGrid(g, L);
            paintDockCached(g, L);
            paintNativePortPicker(g, L);
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (booting && !revealed) {
            // the boot screen covers the menu completely: don't spend time drawing the menu too
            paintBoot(g, L);
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (intro != null && !booting) {
            paintIntro(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (choccyScreen.showing() && playing != null) {
            paintChoccy(g, getWidth(), getHeight());
            if (showPad) paintPadOverlay(g, L);
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (boss != null && settings == null) {
            boss.paint(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (migration != null) {
            migration.paint(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (xcloudPanel != null) {
            xcloudPanel.paint(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (nativePlugin != null) {
            nativePlugin.paint(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (idleGames != null) {
            paintIdle(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (cinema != null && cinema.covers() && playing == null) {
            cinema.paint(g, getWidth(), getHeight());        // it covers the menu: don't draw that too
            if (settings != null) settings.paint(g, getWidth(), getHeight());
            paintToast(g, L);
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (settings != null && settings.covers()) {
            // the settings cover the whole screen too
            settings.paint(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        if (guide != null && !booting && guide.covers()) {
            // the guide covers the whole screen: don't spend time drawing the menu under it
            guide.paint(g, getWidth(), getHeight());
            g.dispose();
            Toolkit.getDefaultToolkit().sync();
            return;
        }
        paintBackground(g);
        boolean vizStrip = vizOn && playing == null;
        if (vizStrip || vizFull) viz.update();
        if (vizStrip && !vizFull) viz.paintAmbient(g, getWidth(), (float) L.dockY - 8, getHeight() * 0.16f, ACCENT);
        paintTopBarCached(g, L);
        if (tiles.isEmpty()) paintEmpty(g, L);
        else paintGrid(g, L);
        paintDockCached(g, L);
        paintDockCursor(g);
        paintDockTip(g, L);
        paintToast(g, L);
        if (playing != null) paintNowPlaying(g, L);
        else if (showPad) paintPadOverlay(g, L);
        else if (confirmQuit) paintConfirm(g);
        paintMascot(g, L);                                  // (on top: it reacts to those too)
        if (vizFull) {
            boolean mix = ExtendedMix.ID.equals(musicChoice);
            viz.paintFull(g, getWidth(), getHeight(), musicEnabled ? musicTitle : "Music is off",
                    !musicEnabled ? "Turn it on in Settings (F1) > Look & sound" : mix ? "WII-UU Extended Mix" : "Menu music");
        }
        if (guide != null && !booting) guide.paint(g, getWidth(), getHeight());
        if (cinema != null) cinema.paint(g, getWidth(), getHeight());
        if (settings != null) settings.paint(g, getWidth(), getHeight());
        if (booting) paintBoot(g, L);
        g.dispose();
        Toolkit.getDefaultToolkit().sync(); // flush X11 so animation doesn't stutter on Linux
    }

    private static void quality(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    /** Translucent image in the screen's native format, so blitting it is cheap. */
    private BufferedImage layer(int w, int h) {
        w = Math.max(1, w);
        h = Math.max(1, h);
        GraphicsConfiguration gc = this.gc;
        return gc != null ? gc.createCompatibleImage(w, h, Transparency.TRANSLUCENT)
                : new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
    }

    private String topKeyFor(Layout L) {
        return (int) L.w + "x" + (int) L.h + "|" + (screen == Screen.GAMES && openSystem != null ? openSystem.id() : "")
                + "|" + pads + "|" + serverOn + "|" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"));
    }

    private String dockKeyFor(Layout L) {
        return (int) L.w + "x" + (int) L.h + "|" + screen + "|" + inDock + "|" + dockSel + "|" + dockPlugins;
    }

    private BufferedImage renderTopBar(Layout L) {
        BufferedImage img = layer((int) L.w, (int) (L.topH * 1.2f));
        Graphics2D c = img.createGraphics();
        quality(c);
        paintTopBar(c, L);
        c.dispose();
        return img;
    }

    private BufferedImage renderDock(Layout L) {
        int top = (int) L.dockY - 8;
        BufferedImage img = layer((int) L.w, (int) L.h - top);
        Graphics2D c = img.createGraphics();
        quality(c);
        c.translate(0, -top);
        paintDock(c, L);
        c.dispose();
        return img;
    }

    private void paintTopBarCached(Graphics2D g, Layout L) {
        String key = topKeyFor(L);
        if (!key.equals(topKey)) {
            topCache = renderTopBar(L);
            topKey = key;
        }
        g.drawImage(topCache, 0, 0, null);
    }

    private void paintDockCached(Graphics2D g, Layout L) {
        String key = dockKeyFor(L);
        if (!key.equals(dockKey)) {
            dockCache = renderDock(L);
            dockKey = key;
        }
        g.drawImage(dockCache, 0, (int) L.dockY - 8, null);
    }

    private void paintBackground(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        if (bg == null || bg.getWidth() != w || bg.getHeight() != h) bg = renderBackground(w, h);
        g.drawImage(bg, 0, 0, null);
    }

    private static BufferedImage renderBackground(int w, int h) {
        return MenuPainter.background(w, h, Map.of("background-top", BG_TOP, "background-bottom", BG_BOTTOM,
                "stripes", STRIPE, "glow", BLOOM, "accent-glow", BLOOM_ACCENT));
    }

    private void paintTopBar(Graphics2D g, Layout L) {
        float pad = L.w * 0.03f, cy = L.topH * 0.55f, pillH = L.topH * 0.56f;
        // logo pill
        Font logo = font(Font.BOLD, pillH * 0.5f);
        g.setFont(logo);
        FontMetrics fm = g.getFontMetrics();
        String a = "WII-", b = "UU";
        String crumb = screen == Screen.GAMES && openSystem != null ? openSystem.name() : "Home";
        Font crumbFont = font(Font.PLAIN, pillH * 0.4f);
        float crumbW = g.getFontMetrics(crumbFont).stringWidth(crumb);
        float pillW = fm.stringWidth(a + b) + crumbW + pillH * 1.5f;
        RoundRectangle2D pill = new RoundRectangle2D.Float(pad, cy - pillH / 2, pillW, pillH, pillH, pillH);
        shadow(g, pill, 3);
        g.setColor(CARD);
        g.fill(pill);
        float tx = pad + pillH * 0.45f, ty = cy + fm.getAscent() * 0.36f;
        g.setColor(TEXT);
        g.drawString(a, tx, ty);
        g.setColor(ACCENT);
        g.drawString(b, tx + fm.stringWidth(a), ty);
        float sepX = tx + fm.stringWidth(a + b) + pillH * 0.3f;
        g.setColor(DIVIDER);
        g.fill(new Rectangle2D.Float(sepX, cy - pillH * 0.25f, 2, pillH * 0.5f));
        g.setFont(crumbFont);
        g.setColor(TEXT_DIM);
        g.drawString(crumb, sepX + pillH * 0.3f, cy + g.getFontMetrics().getAscent() * 0.36f);

        // clock
        LocalDateTime now = LocalDateTime.now();
        String time = now.format(DateTimeFormatter.ofPattern("HH:mm"));
        String date = now.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()));
        Font tf = font(Font.BOLD, pillH * 0.52f);
        Font df = font(Font.PLAIN, pillH * 0.34f);
        float timeW = g.getFontMetrics(tf).stringWidth(time), dateW = g.getFontMetrics(df).stringWidth(date);
        float clockW = timeW + dateW + pillH * 1.1f;
        float clockX = L.w - pad - clockW;
        RoundRectangle2D clock = new RoundRectangle2D.Float(clockX, cy - pillH / 2, clockW, pillH, pillH, pillH);
        shadow(g, clock, 3);
        g.setColor(CARD);
        g.fill(clock);
        g.setFont(tf);
        g.setColor(TEXT);
        g.drawString(time, clockX + pillH * 0.45f, cy + g.getFontMetrics().getAscent() * 0.36f);
        g.setFont(df);
        g.setColor(TEXT_DIM);
        g.drawString(date, clockX + pillH * 0.65f + timeW, cy + g.getFontMetrics().getAscent() * 0.36f);

        // gamepad status
        String pt = !serverOn ? "GamePad off" : pads == 0 ? "Press + to connect" : pads == 1 ? "1 GamePad" : pads + " GamePads";
        Font pf = font(Font.BOLD, pillH * 0.34f);
        float ptW = g.getFontMetrics(pf).stringWidth(pt);
        float padW = ptW + pillH * 1.6f;
        float padX = clockX - pillH * 0.3f - padW;
        RoundRectangle2D pp = new RoundRectangle2D.Float(padX, cy - pillH / 2, padW, pillH, pillH, pillH);
        shadow(g, pp, 3);
        g.setColor(pads > 0 ? ACCENT : CARD);
        g.fill(pp);
        Color fg = pads > 0 ? Color.WHITE : TEXT_DIM;
        drawGamepadIcon(g, padX + pillH * 0.35f, cy - pillH * 0.2f, pillH * 0.62f, pillH * 0.4f, fg);
        g.setFont(pf);
        g.setColor(fg);
        g.drawString(pt, padX + pillH * 1.15f, cy + g.getFontMetrics().getAscent() * 0.36f);
    }

    private void paintGrid(Graphics2D g, Layout L) {
        Shape oldClip = g.getClip();
        g.clip(new Rectangle2D.Float(0, L.topH, L.w, L.dockY - L.topH));
        int first = Math.max(0, (int) Math.floor(scrollPage) * PER_PAGE);
        int last = Math.min(tiles.size() - 1, ((int) Math.ceil(scrollPage) + 1) * PER_PAGE - 1);
        for (int i = first; i <= last; i++) {
            if (i == sel && !inDock) continue; // selected tile drawn last, on top
            paintTile(g, L, i);
        }
        if (!inDock && sel >= first && sel <= last) paintTile(g, L, sel);
        if (!modal() && hlInit && !inDock) paintCursor(g, 26);
        paintGameAchievementAction(g, L);
        g.setClip(oldClip);
        // warm up the neighbouring pages in the background so paging is instant
        int cur = page();
        for (int i = Math.max(0, (cur - 1) * PER_PAGE); i < Math.min(tiles.size(), (cur + 2) * PER_PAGE); i++) {
            sprite(tiles.get(i), L, 1f);
        }

        // page dots
        int pages = pageCount();
        if (pages > 1) {
            float d = L.h * 0.012f, gap = d * 2.4f;
            float x0 = (L.w - (pages - 1) * gap) / 2, y = L.dockY - L.h * 0.025f;
            for (int p = 0; p < pages; p++) {
                g.setColor(p == page() ? ACCENT : DOT_OFF);
                float s = p == page() ? d * 1.35f : d;
                g.fill(new Ellipse2D.Float(x0 + p * gap - s / 2, y - s / 2, s, s));
            }
        }
    }

    private void paintCursor(Graphics2D g, float radius) {
        RoundRectangle2D r = new RoundRectangle2D.Float(hl[0], hl[1], hl[2], hl[3], radius, radius);
        g.setColor(new Color(ACCENT.getRed(), ACCENT.getGreen(), ACCENT.getBlue(), 60));
        g.setStroke(new BasicStroke(12f));
        g.draw(r);
        g.setColor(ACCENT);
        g.setStroke(new BasicStroke(4.5f));
        g.draw(r);
        g.setStroke(new BasicStroke(1));
    }

    private void paintTile(Graphics2D g, Layout L, int i) {
        Tile t = tiles.get(i);
        Rectangle2D base = tileRect(L, i, scrollPage);
        if (base.getMaxX() < -40 || base.getX() > L.w + 40) return;
        float appear = tileAppear(i);
        if (appear <= 0f) return;
        if (appear < 1f) {
            Graphics2D ag = (Graphics2D) g.create();
            ag.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, appear));
            ag.translate(0, Math.round((1 - appear) * L.h * 0.04f));
            paintTileNow(ag, L, i, t, base);
            ag.dispose();
            return;
        }
        paintTileNow(g, L, i, t, base);
    }

    private void paintTileNow(Graphics2D g, Layout L, int i, Tile t, Rectangle2D base) {
        boolean zoomed = Math.abs(t.scale - 1f) >= 0.002f;
        BufferedImage rest = sprite(t, L, 1f);
        BufferedImage sprite = zoomed ? sprite(t, L, SPRITE_SCALE) : null;
        if (sprite == null) {
            if (rest == null) {
                paintPlaceholder(g, t, base);
                return;
            }
            if (!zoomed) {
                // resting tile: plain 1:1 copy, the cheapest possible draw
                g.drawImage(rest, (int) Math.round(base.getCenterX() - rest.getWidth() / 2.0),
                        (int) Math.round(base.getCenterY() - rest.getHeight() / 2.0), null);
                return;
            }
            sprite = rest; // zoom sprite still rendering: stretch the 1:1 one for a frame
        }
        double f = t.scale / (sprite == rest ? 1f : SPRITE_SCALE);
        double w = sprite.getWidth() * f, h = sprite.getHeight() * f;
        int x = (int) Math.round(base.getCenterX() - w / 2), y = (int) Math.round(base.getCenterY() - h / 2);
        if (Math.abs(f - 1) < 1e-3) g.drawImage(sprite, x, y, null);
        else g.drawImage(sprite, x, y, (int) Math.round(w), (int) Math.round(h), null);
    }

    /** @return the cached sprite, or null after queueing it for background rendering */
    private BufferedImage sprite(Tile t, Layout L, float scale) {
        BufferedImage cover = t.favorite != null ? t.favoriteCover : t.game == null ? null : cover(t.game);
        wiiuu.core.Achievements.Progress ra = t.game == null || achievements == null ? null : achievements.progress(t.game);
        Object key = List.of(t.id(), (int) L.tileW, (int) L.tileH, scale,
                cover == null ? "" : System.identityHashCode(cover), t.count, dark, ra == null ? "" : ra.label());
        synchronized (sprites) {
            BufferedImage img = sprites.get(key);
            if (img != null) return img;
        }
        if (syncSprites) {
            storeSprite(key, renderSprite(t, L, scale));
            return sprite(t, L, scale);
        }
        if (spritePending.add(key)) {
            spriteRenderer.execute(() -> {
                try {
                    storeSprite(key, renderSprite(t, L, scale));
                } finally {
                    spritePending.remove(key);
                }
                repaint();
            });
        }
        return null;
    }

    private void storeSprite(Object key, BufferedImage img) {
        synchronized (sprites) {
            BufferedImage old = sprites.put(key, img);
            if (old != null) spriteBytes -= bytes(old);
            spriteBytes += bytes(img);
            var it = sprites.entrySet().iterator();
            while (spriteBytes > SPRITE_BUDGET_BYTES && it.hasNext()) {
                var e = it.next();
                if (e.getKey().equals(key)) continue;
                spriteBytes -= bytes(e.getValue());
                it.remove();
            }
        }
    }

    private static long bytes(BufferedImage img) {
        return 4L * img.getWidth() * img.getHeight();
    }

    /** Cheap stand-in shown for the frame or two before a tile's sprite is ready. */
    private static void paintPlaceholder(Graphics2D g, Tile t, Rectangle2D r) {
        float rad = (float) Math.min(r.getWidth(), r.getHeight()) * 0.12f;
        g.setColor(new Color(SHADOW_RGB.getRed(), SHADOW_RGB.getGreen(), SHADOW_RGB.getBlue(), 18 * shadowBoost));
        g.fill(new RoundRectangle2D.Double(r.getX(), r.getY() + 3, r.getWidth(), r.getHeight(), rad, rad));
        g.setColor(CARD);
        g.fill(new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), rad, rad));
        g.setColor(t.favorite != null ? new Color(16, 124, 16) : t.game == null ? colorOf(t.system) : vary(colorOf(t.system), t.game.name()));
        g.fill(new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight() * 0.72, rad, rad));
        g.fill(new Rectangle2D.Double(r.getX(), r.getY() + rad, r.getWidth(), r.getHeight() * 0.72 - rad));
    }

    /** Renders a tile (card, art, text and soft shadow) once; re-used every frame until it changes. */
    private BufferedImage renderSprite(Tile t, Layout L, float scale) {
        float w = L.tileW * scale, h = L.tileH * scale;
        int pad = 16;
        BufferedImage img = layer((int) Math.ceil(w) + 2 * pad, (int) Math.ceil(h) + 2 * pad);
        Graphics2D g = img.createGraphics();
        quality(g);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        float rad = Math.min(w, h) * 0.12f;
        RoundRectangle2D card = new RoundRectangle2D.Float(pad, pad, w, h, rad, rad);
        shadow(g, card, 6);
        g.setColor(CARD);
        g.fill(card);
        if (t.favorite != null) {
            float x=pad, y=pad, artH=h*0.72f;
            g.setColor(new Color(16,124,16));
            g.fill(new RoundRectangle2D.Float(x,y,w,artH,rad,rad));
            BufferedImage art=t.favoriteCover;
            if (art != null) {
                float factor=Math.min(w/art.getWidth(),artH/art.getHeight());
                int iw=Math.max(1,Math.round(art.getWidth()*factor)), ih=Math.max(1,Math.round(art.getHeight()*factor));
                g.drawImage(art,Math.round(x+(w-iw)/2),Math.round(y+(artH-ih)/2),iw,ih,null);
            } else {
                g.setColor(Color.WHITE);
                drawFitted(g,"XBOX",Font.BOLD,x+w/2,y+artH*0.6f,w*0.8f,artH*0.35f);
            }
            g.setColor(TEXT);
            g.setFont(font(Font.BOLD,Math.max(9,h*0.09f)));
            drawCentered(g,ellipsize(g,t.favorite.name(),w*0.9f),x+w/2,y+h*0.9f);
        } else if (t.game == null) paintSystemTile(g, t, card);
        else paintGameTile(g, t, card);
        g.setColor(OUTLINE);
        g.setStroke(new BasicStroke(1f));
        g.draw(card);
        g.dispose();
        return img;
    }

    private void paintSystemTile(Graphics2D g, Tile t, RoundRectangle2D card) {
        if (t.system == Systems.OPENBASED) {
            paintCinemaTile(g, t, card);
            return;
        }
        float x = (float) card.getX(), y = (float) card.getY(), w = (float) card.getWidth(), h = (float) card.getHeight();
        float artH = h * 0.7f;
        Shape oldClip = g.getClip();
        g.clip(card);
        Color c = colorOf(t.system);
        g.setPaint(new GradientPaint(x, y, brighter(c, 0.18f), x, y + artH, darker(c, 0.12f)));
        g.fill(new Rectangle2D.Float(x, y, w, artH));
        // glossy sheen
        g.setPaint(new GradientPaint(x, y, new Color(255, 255, 255, 70), x, y + artH * 0.5f, new Color(255, 255, 255, 0)));
        g.fill(new Rectangle2D.Float(x, y, w, artH * 0.5f));
        g.setClip(oldClip);

        g.setColor(new Color(255, 255, 255, 190));
        g.setFont(font(Font.BOLD, h * 0.075f));
        boolean channel = t.system == Systems.OPENBASED || t.system == Systems.REACTIONS;
        g.drawString(t.system == Systems.REACTIONS ? "WII-UU REACTS" : channel ? "MEDIA SERVER" : t.system.maker().toUpperCase(Locale.ROOT),
                x + w * 0.07f, y + h * 0.13f);
        String yr = channel ? "" : Integer.toString(t.system.year());
        g.drawString(yr, x + w * 0.93f - g.getFontMetrics().stringWidth(yr), y + h * 0.13f);

        g.setColor(Color.WHITE);
        drawFitted(g, t.system.shortName(), Font.BOLD, x + w / 2, y + artH * 0.58f, w * 0.8f, artH * 0.42f);

        g.setColor(TEXT);
        g.setFont(font(Font.BOLD, h * 0.085f));
        drawCentered(g, ellipsize(g, t.system.name(), w * 0.9f), x + w / 2, y + artH + h * 0.13f);
        g.setColor(t.count > 0 ? ACCENT : TEXT_DIM);
        g.setFont(font(Font.PLAIN, h * 0.07f));
        String unit = channel ? "video" : "game";
        String label = t.count == 0 ? (t.system == Systems.OPENBASED && wiiuu.core.OpenBased.lastProblem() != null
                ? "Server not reachable" : "No " + unit + "s yet") : t.count == 1 ? "1 " + unit : t.count + " " + unit + "s";
        drawCentered(g, label, x + w / 2, y + artH + h * 0.24f);
    }

    /**
     * OpenBased's tile: a cinema rather than a console. Dark all over, with film-strip edges, a soft
     * spotlight and its name in marquee gold, so it stands apart from the games.
     */
    private void paintCinemaTile(Graphics2D g, Tile t, RoundRectangle2D card) {
        float x = (float) card.getX(), y = (float) card.getY(), w = (float) card.getWidth(), h = (float) card.getHeight();
        Color gold = new Color(0xF2B84B);
        Shape oldClip = g.getClip();
        g.clip(card);
        g.setPaint(new GradientPaint(x, y, new Color(0x1B1922), x, y + h, new Color(0x0A0A0D)));
        g.fill(new Rectangle2D.Float(x, y, w, h));
        // a spotlight from above
        g.setPaint(new java.awt.RadialGradientPaint(new java.awt.geom.Point2D.Float(x + w / 2, y + h * 0.42f), w * 0.62f,
                new float[]{0f, 1f}, new Color[]{new Color(242, 184, 75, 46), new Color(242, 184, 75, 0)}));
        g.fill(new Rectangle2D.Float(x, y, w, h));
        // film strips along the top and bottom
        float strip = h * 0.085f, hole = strip * 0.42f;
        for (float sy : new float[]{y, y + h - strip}) {
            g.setColor(new Color(0, 0, 0, 150));
            g.fill(new Rectangle2D.Float(x, sy, w, strip));
            g.setColor(new Color(255, 255, 255, 38));
            for (float hx = x + hole * 0.9f; hx < x + w; hx += hole * 2.2f) {
                g.fill(new RoundRectangle2D.Float(hx, sy + (strip - hole) / 2, hole, hole, hole * 0.4f, hole * 0.4f));
            }
        }
        g.setClip(oldClip);
        g.setColor(gold);
        drawFitted(g, "OpenBased", Font.BOLD, x + w / 2, y + h * 0.47f, w * 0.78f, h * 0.2f);
        g.setFont(font(Font.BOLD, h * 0.062f));
        g.setColor(new Color(255, 255, 255, 150));
        drawCentered(g, "C  I  N  E  M  A", x + w / 2, y + h * 0.62f);
        g.setFont(font(Font.PLAIN, h * 0.068f));
        g.setColor(t.count > 0 ? new Color(0xD9D4CC) : new Color(255, 255, 255, 110));
        String label = t.count == 0 ? (wiiuu.core.OpenBased.lastProblem() != null ? "Server not reachable" : "Nothing on yet")
                : t.count == 1 ? "1 title" : t.count + " titles";
        drawCentered(g, label, x + w / 2, y + h * 0.79f);
    }

    private void paintGameTile(Graphics2D g, Tile t, RoundRectangle2D card) {
        paintGameTileArt(g, t, card);
        wiiuu.core.Achievements.Progress ra = achievements == null ? null : achievements.progress(t.game);
        if (ra != null) paintAchievementBadge(g, ra, card);
    }

    /** RetroAchievements: a little trophy and "12/40" (gold when you have them all), top right. */
    private static void paintAchievementBadge(Graphics2D g, wiiuu.core.Achievements.Progress ra, RoundRectangle2D card) {
        float h = (float) card.getHeight(), s = h * 0.092f;
        g.setFont(font(Font.BOLD, s));
        FontMetrics fm = g.getFontMetrics();
        String text = ra.label();
        float pw = fm.stringWidth(text) + s * 2.1f, ph = s * 1.55f;
        float px = (float) (card.getMaxX() - pw - h * 0.04f), py = (float) card.getY() + h * 0.04f;
        g.setColor(ra.complete() ? new Color(0xF9A825) : new Color(0, 0, 0, 150));
        g.fill(new RoundRectangle2D.Float(px, py, pw, ph, ph, ph));
        // the trophy
        float tx = px + s * 0.45f, ty = py + ph * 0.22f, tw = s * 0.85f;
        g.setColor(ra.complete() ? Color.WHITE : new Color(0xFFD54F));
        g.fill(new java.awt.geom.Arc2D.Float(tx, ty - tw * 0.5f, tw, tw * 1.1f, 180, 180, java.awt.geom.Arc2D.CHORD));
        g.fill(new Rectangle2D.Float(tx + tw * 0.4f, ty + tw * 0.5f, tw * 0.2f, tw * 0.25f));
        g.fill(new Rectangle2D.Float(tx + tw * 0.2f, ty + tw * 0.72f, tw * 0.6f, tw * 0.15f));
        g.setColor(Color.WHITE);
        g.drawString(text, px + s * 1.55f, py + ph / 2 + fm.getAscent() * 0.36f);
    }

    private void paintGameTileArt(Graphics2D g, Tile t, RoundRectangle2D card) {
        float x = (float) card.getX(), y = (float) card.getY(), w = (float) card.getWidth(), h = (float) card.getHeight();
        BufferedImage cover = cover(t.game);
        Shape oldClip = g.getClip();
        g.clip(card);
        if (cover != null && cover != NO_COVER) {
            double s = Math.max(w / cover.getWidth(), h / cover.getHeight());
            double iw = cover.getWidth() * s, ih = cover.getHeight() * s;
            g.drawImage(cover, (int) (x + (w - iw) / 2), (int) (y + (h - ih) / 2), (int) iw, (int) ih, null);
            g.setPaint(new GradientPaint(x, y + h * 0.55f, new Color(0, 0, 0, 0), x, y + h, new Color(0, 0, 0, 170)));
            g.fill(new Rectangle2D.Float(x, y + h * 0.55f, w, h * 0.45f));
            g.setClip(oldClip);
            g.setColor(Color.WHITE);
            g.setFont(font(Font.BOLD, h * 0.085f));
            drawCentered(g, ellipsize(g, t.game.name(), w * 0.9f), x + w / 2, y + h * 0.92f);
            return;
        }
        Color c = vary(colorOf(t.system), t.game.name());
        float artH = h * 0.72f;
        g.setPaint(new GradientPaint(x, y, brighter(c, 0.3f), x + w, y + artH, c));
        g.fill(new Rectangle2D.Float(x, y, w, artH));
        // decorative rings
        g.setColor(new Color(255, 255, 255, 30));
        g.setStroke(new BasicStroke(h * 0.04f));
        g.draw(new Ellipse2D.Float(x + w * 0.55f, y - h * 0.15f, w * 0.7f, w * 0.7f));
        g.draw(new Ellipse2D.Float(x - w * 0.25f, y + artH * 0.45f, w * 0.5f, w * 0.5f));
        g.setStroke(new BasicStroke(1));
        g.setClip(oldClip);
        g.setColor(Color.WHITE);
        drawFitted(g, initials(t.game.name()), Font.BOLD, x + w / 2, y + artH * 0.52f, w * 0.7f, artH * 0.5f);
        g.setColor(new Color(255, 255, 255, 200));
        g.setFont(font(Font.BOLD, h * 0.065f));
        g.drawString(t.system.shortName(), x + w * 0.07f, y + h * 0.12f);
        g.setColor(TEXT);
        g.setFont(font(Font.BOLD, h * 0.08f));
        List<String> lines = wrap(g, t.game.name(), w * 0.88f, 2);
        float ly = y + artH + h * (lines.size() == 1 ? 0.17f : 0.11f);
        for (String line : lines) {
            drawCentered(g, line, x + w / 2, ly);
            ly += h * 0.1f;
        }
    }

    private void paintEmpty(Graphics2D g, Layout L) {
        float cw = L.w * 0.62f, ch = L.gridH * 0.62f;
        float cx = (L.w - cw) / 2, cy = L.gridY + (L.gridH - ch) / 2;
        RoundRectangle2D card = new RoundRectangle2D.Float(cx, cy, cw, ch, 36, 36);
        shadow(g, card, 6);
        g.setColor(CARD);
        g.fill(card);
        g.setColor(TEXT);
        g.setFont(font(Font.BOLD, ch * 0.1f));
        String title = openSystem == null ? "No systems enabled" : "No " + openSystem.shortName() + " games yet";
        drawCentered(g, title, L.w / 2, cy + ch * 0.22f);
        g.setFont(font(Font.PLAIN, ch * 0.06f));
        g.setColor(TEXT_DIM);
        if (openSystem != null) {
            String exts = String.join(", ", openSystem.markers().isEmpty()
                    ? openSystem.extensions().stream().sorted().map(e -> "." + e).toList()
                    : openSystem.markers().stream().map(m -> m + " (game folders)").toList());
            float ly = cy + ch * 0.38f;
            for (String s : new String[]{"Copy your games (" + exts + ") into:",
                    config.romDir(openSystem).toString(),
                    "",
                    "Emulator: " + openSystem.emulator() + "   \u2014   " + ellipsize(g, config.command(openSystem), cw * 0.5f),
                    "Press F5 / GamePad \u2212 to refresh, B to go back."}) {
                if (s.equals(config.romDir(openSystem).toString())) {
                    g.setColor(ACCENT);
                    g.setFont(font(Font.BOLD, ch * 0.06f));
                } else {
                    g.setColor(TEXT_DIM);
                    g.setFont(font(Font.PLAIN, ch * 0.055f));
                }
                drawCentered(g, ellipsize(g, s, cw * 0.9f), L.w / 2, ly);
                ly += ch * 0.1f;
            }
        }
    }

    private void paintDock(Graphics2D g, Layout L) {
        // translucent dock shelf
        Rectangle2D first = dockRect(L, dockStart()), lastDock = dockRect(L, dockEnd() - 1);
        float shelfX = (float) (first.getX() - first.getWidth() * 0.9f);
        float shelfW = (float) (lastDock.getMaxX() + first.getWidth() * 0.9f) - shelfX;
        RoundRectangle2D shelf = new RoundRectangle2D.Float(shelfX, L.dockY + L.dockH * 0.02f, shelfW,
                L.dockH * 0.9f, L.dockH * 0.5f, L.dockH * 0.5f);
        g.setColor(SHELF);
        g.fill(shelf);
        Dock[] items = Dock.values();
        for (int i = dockStart(); i < dockEnd(); i++) {
            Rectangle2D r = dockRect(L, i);
            Ellipse2D circle = new Ellipse2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight());
            shadow(g, circle, 4);
            g.setColor(CARD);
            g.fill(circle);
            g.setColor(OUTLINE);
            g.draw(circle);
            Color ic = inDock && dockSel == i ? ACCENT : ICON;
            if (i < items.length) drawDockIcon(g, items[i], r, ic);
            else if (dockPlugins.get(i - items.length).tvPlugin()) {
                double x = r.getCenterX(), y = r.getCenterY(), size = r.getWidth() * 0.19;
                Path2D play = new Path2D.Double();
                play.moveTo(x - size * 0.7, y - size);
                play.lineTo(x + size, y);
                play.lineTo(x - size * 0.7, y + size);
                play.closePath();
                g.setColor(ic);
                g.fill(play);
            } else {
                g.setColor(ic);
                g.setFont(font(Font.BOLD, (float) r.getHeight() * 0.52f));
                drawCentered(g, dockLabel(i).substring(0, 1), (float) r.getCenterX(), (float) (r.getCenterY() + r.getHeight() * 0.18f));
            }
            g.setColor(inDock && dockSel == i ? ACCENT : TEXT_DIM);
            g.setFont(font(Font.BOLD, L.dockH * 0.12f));
            drawCentered(g, ellipsize(g, dockLabel(i), (float) r.getWidth() * 1.7f), (float) r.getCenterX(), (float) (r.getMaxY() + L.dockH * 0.2f));
        }
        // more apps than fit: arrows on the shelf's ends
        if (dockCount() > 8) {
            g.setStroke(new BasicStroke(Math.max(2, L.dockH * 0.025f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            float a = L.dockH * 0.06f, ay = (float) first.getCenterY(), inset = (float) first.getWidth() * 0.4f;
            for (int side = -1; side <= 1; side += 2) {
                boolean more = side < 0 ? dockStart() > 0 : dockEnd() < dockCount();
                float ax = side < 0 ? shelfX + inset : shelfX + shelfW - inset;
                g.setColor(more ? ICON : DIVIDER);
                Path2D arrow = new Path2D.Float();
                arrow.moveTo(ax - side * a / 2, ay - a);
                arrow.lineTo(ax + side * a / 2, ay);
                arrow.lineTo(ax - side * a / 2, ay + a);
                g.draw(arrow);
            }
            g.setStroke(new BasicStroke(1));
        }
        // hint line, where the shelf leaves room for it
        String hint = dockHint();
        g.setFont(font(Font.PLAIN, L.dockH * 0.1f));
        g.setColor(TEXT_DIM);
        if (dockHintFits(g, L, hint)) g.drawString(hint, L.w * 0.03f, L.h - L.dockH * 0.12f);
    }

    private boolean dockHintFits(Graphics2D g, Layout L, String hint) {
        Rectangle2D first = dockRect(L, dockStart());
        return L.w * 0.03f + g.getFontMetrics(font(Font.PLAIN, L.dockH * 0.1f)).stringWidth(hint)
                < first.getX() - first.getWidth() * 0.9f - L.w * 0.01f;
    }

    private String dockHint() {
        String hint = screen == Screen.HOME ? "A: Open   B: Back   L/R Page   + GamePad   \u2212 Refresh"
                : "A: Play   B: Back   L/R Page   + GamePad   \u2212 Refresh";
        if (refreshSelected()) {
            String sharing = actions.copyPartyStatus();
            hint = sharing.isEmpty() ? "Tap: Refresh games   Hold 1s: Start copyparty (~/WiiUU)"
                    : sharing + "   |   Hold refresh to stop";
        }
        return hint;
    }

    /** What holding Refresh does, in a bubble over the dock when the hint line has no room for it. */
    private void paintDockTip(Graphics2D g, Layout L) {
        if (!inDock || modal() || !refreshSelected()) return;
        String hint = dockHint();
        if (dockHintFits(g, L, hint)) return;
        g.setFont(font(Font.BOLD, L.dockH * 0.11f));
        FontMetrics fm = g.getFontMetrics();
        hint = ellipsize(g, hint, L.w * 0.9f);
        float h = L.dockH * 0.24f, w = fm.stringWidth(hint) + h * 1.4f;
        float x = Math.max(L.w * 0.02f, Math.min(L.w * 0.98f - w, (float) dockRect(L, dockSel).getCenterX() - w / 2));
        RoundRectangle2D tip = new RoundRectangle2D.Float(x, L.dockY - h * 1.05f, w, h, h, h);
        shadow(g, tip, 4);
        g.setColor(CARD);
        g.fill(tip);
        g.setColor(TEXT);
        drawCentered(g, hint, x + w / 2, L.dockY - h * 0.55f + (fm.getAscent() - fm.getDescent()) / 2f);
    }

    private void paintDockCursor(Graphics2D g) {
        if (!inDock || modal() || !hlInit) return;
        RoundRectangle2D ring = new RoundRectangle2D.Float(hl[0], hl[1], hl[2], hl[3], hl[2], hl[3]);
        g.setColor(ACCENT);
        g.setStroke(new BasicStroke(4f));
        g.draw(ring);
        g.setStroke(new BasicStroke(1));
    }

    private void drawDockIcon(Graphics2D g, Dock d, Rectangle2D r, Color c) {
        MenuPainter.icon(g, MenuPainter.Icon.valueOf(d.name()), r, c);
    }

    private static void drawGamepadIcon(Graphics2D g, float x, float y, float w, float h, Color c) {
        MenuPainter.gamepad(g, x, y, w, h, c);
    }

    private void paintToast(Graphics2D g, Layout L) {
        if (toast == null) return;
        long left = toastUntil - System.currentTimeMillis();
        float alpha = left > 0 ? 1f : Math.max(0, 1f + left / 400f);
        Composite old = g.getComposite();
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
        g.setFont(font(Font.BOLD, L.h * 0.026f));
        FontMetrics fm = g.getFontMetrics();
        float tw = fm.stringWidth(toast) + L.h * 0.07f, th = L.h * 0.06f;
        float tx = (L.w - tw) / 2, ty = L.dockY - th - L.h * 0.05f;
        RoundRectangle2D r = new RoundRectangle2D.Float(tx, ty, tw, th, th, th);
        g.setColor(TOAST);
        g.fill(r);
        g.setColor(Color.WHITE);
        drawCentered(g, toast, L.w / 2, ty + th / 2 + fm.getAscent() * 0.36f);
        g.setComposite(old);
    }

    private void dim(Graphics2D g, Layout L) {
        g.setColor(DIM);
        g.fill(new Rectangle2D.Float(0, 0, L.w, L.h));
    }

    private void paintNowPlaying(Graphics2D g, Layout L) {
        dim(g, L);
        float cw = Math.min(L.w * 0.6f, 900), ch = L.h * 0.5f;
        float cx = (L.w - cw) / 2, cy = (L.h - ch) / 2;
        RoundRectangle2D card = new RoundRectangle2D.Float(cx, cy, cw, ch, 40, 40);
        shadow(g, card, 10);
        g.setColor(CARD);
        g.fill(card);
        Shape old = g.getClip();
        g.clip(card);
        Color c = colorOf(playing.system());
        g.setPaint(new GradientPaint(cx, cy, brighter(c, 0.2f), cx + cw, cy, c));
        g.fill(new Rectangle2D.Float(cx, cy, cw, ch * 0.3f));
        g.setClip(old);
        g.setColor(Color.WHITE);
        g.setFont(font(Font.BOLD, ch * 0.07f));
        g.drawString("NOW PLAYING", cx + cw * 0.06f, cy + ch * 0.12f);
        g.setFont(font(Font.PLAIN, ch * 0.06f));
        g.drawString(playing.system().name() + "  \u00B7  " + playing.system().emulator(), cx + cw * 0.06f, cy + ch * 0.22f);
        g.setColor(TEXT);
        g.setFont(font(Font.BOLD, ch * 0.12f));
        drawCentered(g, ellipsize(g, playing.name(), cw * 0.9f), L.w / 2, cy + ch * 0.52f);
        g.setColor(TEXT_DIM);
        g.setFont(font(Font.PLAIN, ch * 0.055f));
        drawCentered(g, "Your GamePad now sends keys to the emulator window.", L.w / 2, cy + ch * 0.68f);
        drawCentered(g, "Close the game: HOME on the GamePad, or Ctrl+Q here.", L.w / 2, cy + ch * 0.78f);
    }

    private void paintPadOverlay(Graphics2D g, Layout L) {
        dim(g, L);
        float cw = Math.min(L.w * 0.7f, 1000), ch = L.h * 0.66f;
        float cx = (L.w - cw) / 2, cy = (L.h - ch) / 2;
        RoundRectangle2D card = new RoundRectangle2D.Float(cx, cy, cw, ch, 40, 40);
        shadow(g, card, 10);
        g.setColor(CARD);
        g.fill(card);
        QrCode qr = pairingQr();
        String padUrl = pairingUrl();
        pairingQrHit = pairingLinkHit = null;
        float qrSize = ch * 0.64f;
        float qx = cx + ch * 0.12f, qy = cy + (ch - qrSize) / 2;
        if (qr != null) {
            pairingQrHit = new Rectangle2D.Float(qx - 4, qy - 4, qrSize + 8, qrSize + 8);
            float cell = qrSize / (qr.size + 4);
            g.setColor(Color.WHITE);
            g.fill(new Rectangle2D.Float(qx, qy, qrSize, qrSize));
            g.setColor(new Color(0x202225));
            for (int y = 0; y < qr.size; y++)
                for (int x = 0; x < qr.size; x++)
                    if (qr.get(x, y))
                        g.fill(new Rectangle2D.Float(qx + (x + 2) * cell, qy + (y + 2) * cell, cell + 0.5f, cell + 0.5f));
            g.setColor(DIVIDER);
            g.draw(new RoundRectangle2D.Float(qx - 4, qy - 4, qrSize + 8, qrSize + 8, 16, 16));
        }
        float tx = qx + qrSize + ch * 0.1f, tw = cx + cw - tx - ch * 0.08f;
        g.setColor(TEXT);
        fitFont(g, "Use your phone as GamePad", Font.BOLD, ch * 0.07f, tw);
        g.drawString("Use your phone as GamePad", tx, cy + ch * 0.2f);
        g.setFont(font(Font.PLAIN, ch * 0.045f));
        g.setColor(TEXT_DIM);
        float ly = cy + ch * 0.32f;
        if (!serverOn) {
            g.drawString("The GamePad server is turned off in Settings.", tx, ly);
            return;
        }
        if (relayEnabled && relayPairing == null) {
            g.drawString("Connecting to internet relay...", tx, ly);
            ly += ch * 0.075f;
            g.drawString("Waiting for public Cloudflare URL.", tx, ly);
            return;
        }
        boolean usingRelay = relayPairing != null;

        for (String s : new String[]{
            usingRelay
                ? "1. Internet relay active. Connect from anywhere."
                : "1. Join the same Wi-Fi as this computer.",
                "2. Scan the QR code, or open:"
        }) {
            g.drawString(ellipsize(g, s, tw), tx, ly);
            ly += ch * 0.075f;
        }
        g.setColor(ACCENT);
        fitFont(g, padUrl, Font.BOLD, ch * 0.055f, tw);
        g.drawString(padUrl, tx, ly);
        FontMetrics linkMetrics = g.getFontMetrics();
        pairingLinkHit = new Rectangle2D.Float(tx - 4, ly - Math.max(18, linkMetrics.getAscent()),
                linkMetrics.stringWidth(padUrl) + 8, Math.max(28, linkMetrics.getHeight()));
        ly += ch * 0.12f;
        if (padNeedsCode) {
            g.setColor(TEXT_DIM);
            g.setFont(font(Font.PLAIN, ch * 0.045f));
            g.drawString("Pairing code", tx, ly);
            ly += ch * 0.12f;
            g.setColor(TEXT);
            g.setFont(font(Font.BOLD, ch * 0.13f));
            String spaced = String.join(" ", padCode.split(""));
            g.drawString(spaced, tx, ly);
            ly += ch * 0.05f;
        }
        g.setColor(TEXT_DIM);
        g.setFont(font(Font.PLAIN, ch * 0.04f));
        g.drawString("Press B: or Esc to close", tx, cy + ch * 0.92f);
    }

    private int nativePortFirst() {
        return Math.max(0, Math.min(nativePortSel - 3, nativePortPicker.choices().size() - 5));
    }

    private Rectangle2D nativePortCard() {
        double w = getWidth() * 0.72, h = getHeight() * 0.78;
        return new Rectangle2D.Double((getWidth() - w) / 2, (getHeight() - h) / 2, w, h);
    }

    private List<Rectangle2D> nativePortRects() {
        Rectangle2D c = nativePortCard();
        int n = Math.min(5, nativePortPicker.choices().size());
        double step = c.getHeight() * 0.112;
        List<Rectangle2D> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) rows.add(new Rectangle2D.Double(c.getX() + c.getWidth() * 0.07,
                c.getY() + c.getHeight() * 0.27 + step * i, c.getWidth() * 0.86, step * 0.85));
        return rows;
    }

    private void paintNativePortPicker(Graphics2D g, Layout L) {
        dim(g, L);
        Rectangle2D c = nativePortCard();
        RoundRectangle2D card = new RoundRectangle2D.Double(c.getX(), c.getY(), c.getWidth(), c.getHeight(), 36, 36);
        shadow(g, card, 10);
        g.setColor(CARD); g.fill(card);
        g.setColor(TEXT); g.setFont(font(Font.BOLD, L.h * 0.043f));
        boolean mod = nativePortPicker.choices().stream().noneMatch(p -> p.id().equals("emulator"));
        drawCentered(g, mod ? "Choose mod download" : "Choose how to play", (float)c.getCenterX(), (float)(c.getY() + c.getHeight() * 0.095));
        g.setFont(font(Font.PLAIN, L.h * 0.027f));
        drawCentered(g, ellipsize(g, nativePortPicker.game().name(), (float)c.getWidth() * 0.85f),
                (float)c.getCenterX(), (float)(c.getY() + c.getHeight() * 0.16));
        List<Rectangle2D> rows = nativePortRects();
        int first = nativePortFirst();
        for (int i = 0; i < rows.size(); i++) {
            int index = first + i;
            Rectangle2D row = rows.get(i);
            boolean on = index == nativePortSel;
            var option = nativePortPicker.choices().get(index);
            var shape = new RoundRectangle2D.Double(row.getX(), row.getY(), row.getWidth(), row.getHeight(), 22, 22);
            g.setColor(on ? ACCENT : BUTTON); g.fill(shape);
            g.setColor(on ? Color.WHITE : TEXT); g.setFont(font(Font.BOLD, L.h * 0.029f));
            String label = option.label() + (option.id().equals("lighthouse") ? "  •  Default" : "");
            drawCentered(g, ellipsize(g, label, (float)row.getWidth() * 0.90f), (float)row.getCenterX(),
                    (float)(row.getCenterY() + g.getFontMetrics().getAscent() * 0.36));
        }
        g.setColor(TEXT); g.setFont(font(Font.PLAIN, L.h * 0.025f));
        String hint = "D-pad / stick: Move     A: Select     B: Cancel";
        drawCentered(g, hint, (float)c.getCenterX(), (float)(c.getY() + c.getHeight() * 0.90));
        if (nativePortPicker.choices().size() > rows.size())
            drawCentered(g, (nativePortSel + 1) + " / " + nativePortPicker.choices().size(),
                    (float)c.getCenterX(), (float)(c.getY() + c.getHeight() * 0.96));
    }

    private void paintConfirm(Graphics2D g) {
        Layout L = geom();
        dim(g, L);
        Rectangle2D c = powerCard();
        RoundRectangle2D card = new RoundRectangle2D.Double(c.getX(), c.getY(), c.getWidth(), c.getHeight(), 36, 36);
        shadow(g, card, 10);
        g.setColor(CARD);
        g.fill(card);
        g.setColor(TEXT);
        g.setFont(font(Font.BOLD, L.h * 0.045f));
        drawCentered(g, "Power", (float) c.getCenterX(), (float) c.getY() + L.h * 0.095f);
        List<PowerItem> items = powerItems();
        List<Rectangle2D> rs = powerRects();
        for (int i = 0; i < items.size(); i++) {
            Rectangle2D r = rs.get(i);
            boolean on = i == powerSel;
            RoundRectangle2D b = new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), r.getHeight(), r.getHeight());
            g.setColor(on ? ACCENT : BUTTON);
            g.fill(b);
            g.setColor(on ? Color.WHITE : TEXT);
            g.setFont(font(Font.BOLD, L.h * 0.03f));
            drawCentered(g, items.get(i).label(), (float) r.getCenterX(),
                    (float) (r.getCenterY() + g.getFontMetrics().getAscent() * 0.36f));
        }
    }

    // ---- covers -------------------------------------------------------------------------

    private BufferedImage cover(Game game) {
        BufferedImage img = covers.get(game.path());
        if (img != null) return img;
        if (loading.add(game.path())) {
            coverLoader.execute(() -> {
                BufferedImage found = NO_COVER;
                for (Path p : game.covers()) {
                    try {
                        if (!Files.isRegularFile(p)) continue;
                        BufferedImage raw = ImageIO.read(p.toFile());
                        if (raw != null) {
                            found = downscale(raw, 420);
                            break;
                        }
                    } catch (Exception ignored) {
                        // unreadable image: try the next candidate
                    }
                }
                covers.put(game.path(), found);
                loading.remove(game.path());
                repaint();
            });
        }
        return null;
    }

    private static BufferedImage downscale(BufferedImage src, int max) {
        double s = Math.min(1.0, (double) max / Math.max(src.getWidth(), src.getHeight()));
        int w = Math.max(1, (int) (src.getWidth() * s)), h = Math.max(1, (int) (src.getHeight() * s));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src.getScaledInstance(w, h, Image.SCALE_SMOOTH), 0, 0, null);
        g.dispose();
        return out;
    }

    // ---- drawing helpers ----------------------------------------------------------------

    /** Soft drop shadow built from a few growing translucent fills (fills are far cheaper than wide strokes). */
    static void shadow(Graphics2D g, Shape s, int depth) {
        MenuPainter.shadow(g, s, depth, SHADOW_RGB, shadowBoost);
    }

    static Font font(int style, float size) {
        return FONTS.font(style, size);
    }

    private static boolean fontInstalled(String family) {
        return !GraphicsEnvironment.isHeadless() && UiFonts.installed(family);
    }

    private static String pickFont() {
        if (GraphicsEnvironment.isHeadless()) return Font.SANS_SERIF;
        return UiFonts.choose("Nunito", "Rodin NTLG", "Segoe UI", "Helvetica Neue", "SF Pro Display",
                "Noto Sans", "Ubuntu", "Cantarell", "DejaVu Sans");
    }

    /** Sets the largest font up to {@code size} at which {@code s} fits in {@code maxW}. */
    private static void fitFont(Graphics2D g, String s, int style, float size, float maxW) {
        Font f = font(style, size);
        float w = g.getFontMetrics(f).stringWidth(s);
        if (w > maxW) f = font(style, size * maxW / w);
        g.setFont(f);
    }

    private static void drawCentered(Graphics2D g, String s, float cx, float baseline) {
        g.drawString(s, cx - g.getFontMetrics().stringWidth(s) / 2f, baseline);
    }

    /** Draws text as large as fits the box, centred on (cx, cy). */
    private static void drawFitted(Graphics2D g, String s, int style, float cx, float cy, float maxW, float maxH) {
        float size = maxH;
        Font f = font(style, size);
        FontMetrics fm = g.getFontMetrics(f);
        if (fm.stringWidth(s) > maxW) {
            size = size * maxW / fm.stringWidth(s);
            f = font(style, size);
            fm = g.getFontMetrics(f);
        }
        g.setFont(f);
        g.drawString(s, cx - fm.stringWidth(s) / 2f, cy + (fm.getAscent() - fm.getDescent()) / 2f);
    }

    private static String ellipsize(Graphics2D g, String s, float maxW) {
        return UiText.ellipsize(s, g.getFontMetrics(), maxW);
    }

    private static List<String> wrap(Graphics2D g, String s, float maxW, int maxLines) {
        return UiText.wrap(s, g.getFontMetrics(), maxW, maxLines);
    }

    private static String initials(String name) {
        StringBuilder sb = new StringBuilder();
        for (String w : name.split("[\\s:\\-]+")) {
            if (w.isEmpty()) continue;
            char c = w.charAt(0);
            if (Character.isLetterOrDigit(c)) sb.append(Character.toUpperCase(c));
            if (sb.length() == 3) break;
        }
        return sb.isEmpty() ? "?" : sb.toString();
    }

    /** Nudges hue/brightness per title so a shelf of one system isn't a single flat colour. */
    private static Color vary(Color c, String key) {
        float[] hsb = Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
        int hsh = key.hashCode();
        float dh = ((hsh & 0xFF) / 255f - 0.5f) * 0.08f;
        float db = (((hsh >> 8) & 0xFF) / 255f - 0.5f) * 0.18f;
        float sat = hsb[1] < 0.1f ? hsb[1] : Math.min(1f, hsb[1] * 0.95f);
        return Color.getHSBColor((hsb[0] + dh + 1f) % 1f, sat, Math.max(0.15f, Math.min(1f, hsb[2] + db)));
    }

    private static Color brighter(Color c, float amt) {
        return new Color(mix(c.getRed(), 255, amt), mix(c.getGreen(), 255, amt), mix(c.getBlue(), 255, amt));
    }

    private static Color darker(Color c, float amt) {
        return new Color(mix(c.getRed(), 0, amt), mix(c.getGreen(), 0, amt), mix(c.getBlue(), 0, amt));
    }

    private static int mix(int a, int b, float t) {
        return Math.round(a + (b - a) * t);
    }
}
