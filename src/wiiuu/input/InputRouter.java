package wiiuu.input;

import java.awt.AWTException;
import java.awt.GraphicsEnvironment;
import java.awt.Robot;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

/**
 * Routes gamepad input either to the menu (navigation) or, while an emulator runs,
 * into the OS as keyboard events via {@link Robot} so any emulator can consume it.
 */
public final class InputRouter implements PadSink {

    /** What the phone can do to the launcher menu. Called on the Swing thread. */
    public interface MenuActions {
        void navigate(int dx, int dy);

        void activate();

        void back();

        void page(int delta);

        void toggleGamepadInfo();

        void refresh();

        /**
         * Every menu button press and release, before it does anything; true keeps it from doing its
         * usual thing (the setup guide's controller test). Players below 0 are real controllers
         * ({@link LocalPads#name}), the others phones.
         */
        default boolean pressed(int player, PadButton b, boolean down) {
            return false;
        }
    }

    private static final float STICK_ON = 0.5f;
    private static final float STICK_OFF = 0.35f;

    private final KeyMap keyMap;
    private final BooleanSupplier gameRunning;
    private final Robot robot;
    private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "input-router");
        t.setDaemon(true);
        return t;
    });
    private volatile MenuActions menu;
    /** false while a game whose emulator reads the phone through DSU instead of the keyboard runs */
    private volatile BooleanSupplier keysEnabled = () -> true;

    // all state below is only touched on the exec thread
    private final Map<Integer, Set<PadButton>> held = new HashMap<>();
    private final Map<Integer, Integer> keyRefs = new HashMap<>();
    private final Map<Integer, ScheduledFuture<?>> repeats = new HashMap<>();
    private final Map<Integer, PadButton> repeatButton = new HashMap<>();
    private final Map<String, Boolean> stickState = new ConcurrentHashMap<>();
    private boolean lastModeGame;

    public InputRouter(KeyMap keyMap, BooleanSupplier gameRunning) {
        this.keyMap = keyMap;
        this.gameRunning = gameRunning;
        Robot r = null;
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                r = new Robot();
                r.setAutoDelay(0);
            } catch (AWTException | SecurityException e) {
                System.err.println("[input] keyboard injection unavailable: " + e.getMessage());
            }
        }
        this.robot = r;
    }

    /** Which emulator's keyboard layout to use right now (see {@link KeyMap#profileFor}). */
    private volatile java.util.function.Supplier<String> keyProfile = () -> null;

    public void setKeyProfile(java.util.function.Supplier<String> profile) {
        this.keyProfile = profile;
    }

    public void setKeysEnabled(BooleanSupplier keysEnabled) {
        this.keysEnabled = keysEnabled;
    }

    private volatile long menuInputEpoch;
    private volatile boolean menuSuspended;

    /** Invalidate queued menu actions and clear held state on the router thread. */
    public void setMenuSuspended(boolean suspended) {
        menuSuspended = suspended;
        menuInputEpoch++;
        exec.execute(() -> {
            releaseInjectedKeys();
            repeats.values().forEach(f -> f.cancel(false));
            repeats.clear();
            repeatButton.clear();
            held.clear();
            stickState.clear();
        });
    }

    public void setMenu(MenuActions menu) {
        this.menu = menu;
    }

    /** Whether typed keys reach other apps (macOS: only with the Accessibility permission). */
    private volatile BooleanSupplier keysPermitted = () -> true;

    public void setKeysPermitted(BooleanSupplier permitted) {
        this.keysPermitted = permitted;
    }

    public boolean canInjectKeys() {
        return robot != null && keysPermitted.getAsBoolean();
    }

    /** Takes pad input before the menu or typed keys do (Choccy Milk, while it plays); true: taken. */
    public interface PadSink {
        boolean button(int player, PadButton b, boolean down);

        boolean stick(int player, int stick, float x, float y);
    }

    private volatile PadSink sink;
    private final StandbyInput standby = new StandbyInput();
    private final HomeVolumeGesture home = new HomeVolumeGesture();
    private final Map<Integer, Consumer<Boolean>> homePulses = new HashMap<>();
    private volatile Supplier<Object> volumeContext = () -> null;
    private volatile IntConsumer adjustVolume = amount -> {};

    public void setVolumeGesture(Supplier<Object> context, IntConsumer adjust) {
        volumeContext = context;
        adjustVolume = adjust;
    }

    /** A null wake callback resumes normal menu input. */
    public void setStandby(Runnable wake) {
        if (wake != null) setMenuSuspended(true);
        standby.set(wake == null ? null : () -> SwingUtilities.invokeLater(wake));
        if (wake == null) setMenuSuspended(false);
    }

    public void setPadSink(PadSink sink) {
        this.sink = sink;
    }

    public void button(int player, PadButton b, boolean down) {
        button(player, b, down, true, null);
    }

    /** Routes a paired pad, optionally mirroring button edges to the emulator's controller. */
    public boolean button(int player, PadButton b, boolean down, boolean local, Consumer<Boolean> mirror) {
        if (standby.button(player, b, down)) {
            if (b == PadButton.HOME && !down) {
                home.cancel(player);
                finishHomePulse(player);
            }
            return false;
        }
        if (b != PadButton.HOME) {
            if (local) routeButton(player, b, down);
            if (mirror != null) mirror.accept(down);
            return false;
        }
        if (down) {
            Object context = volumeContext.get();
            if (home.press(player, context) && context != null && local)
                routeStick(player, 1, 0, 0);
            return false;
        }
        if (!home.release(player, volumeContext.get())) return false;
        if (mirror != null) pulseHome(player, mirror);
        if (local) {
            routeButton(player, b, true);
            exec.schedule(() -> routeButton(player, b, false), 120, TimeUnit.MILLISECONDS);
        }
        return true;
    }

    private synchronized void pulseHome(int player, Consumer<Boolean> mirror) {
        finishHomePulse(player);
        homePulses.put(player, mirror);
        mirror.accept(true);
        exec.schedule(() -> {
            synchronized (this) {
                if (homePulses.get(player) == mirror) finishHomePulse(player);
            }
        }, 120, TimeUnit.MILLISECONDS);
    }

    private synchronized void finishHomePulse(int player) {
        Consumer<Boolean> mirror = homePulses.remove(player);
        if (mirror != null) mirror.accept(false);
    }

    public void cancelHome(int player) {
        standby.button(player, PadButton.HOME, false);
        home.cancel(player);
        finishHomePulse(player);
    }

    private void routeButton(int player, PadButton b, boolean down) {
        PadSink s = sink;
        if (s != null && s.button(player, b, down)) return;
        long epoch = menuInputEpoch;
        exec.execute(() -> { if (!menuSuspended && epoch == menuInputEpoch) handle(player, b, down); });
    }

    /** Analog stick update; stick 0 = left, 1 = right. Values in [-1, 1], +y is down. */
    public void stick(int player, int stick, float x, float y) {
        stick(player, stick, x, y, true, null);
    }

    @FunctionalInterface
    public interface StickOutput {
        void send(float x, float y);
    }

    public void stick(int player, int stick, float x, float y, boolean local, StickOutput mirror) {
        if (standby.stick(player, stick, Math.hypot(x, y))) {
            if (mirror != null) mirror.send(0, 0);
            return;
        }
        if (stick == 1 && home.tracking(player)) {
            Integer change = home.rotate(player, volumeContext.get(), x, y);
            if (change != null) {
                if (change != 0) adjustVolume.accept(change);
                x = y = 0;
            }
        }
        if (local) routeStick(player, stick, x, y);
        if (mirror != null) mirror.send(x, y);
    }

    private void routeStick(int player, int stick, float x, float y) {
        PadSink s = sink;
        if (s != null && s.stick(player, stick, x, y)) return;
        long epoch = menuInputEpoch;
        exec.execute(() -> {
            if (menuSuspended || epoch != menuInputEpoch) return;
            PadButton up = stick == 0 ? PadButton.LS_UP : PadButton.RS_UP;
            PadButton dn = stick == 0 ? PadButton.LS_DOWN : PadButton.RS_DOWN;
            PadButton lf = stick == 0 ? PadButton.LS_LEFT : PadButton.RS_LEFT;
            PadButton rt = stick == 0 ? PadButton.LS_RIGHT : PadButton.RS_RIGHT;
            axis(player, lf, x < 0 ? -x : 0);
            axis(player, rt, x > 0 ? x : 0);
            axis(player, up, y < 0 ? -y : 0);
            axis(player, dn, y > 0 ? y : 0);
        });
    }

    private void axis(int player, PadButton b, float v) {
        String k = player + ":" + b;
        boolean was = stickState.getOrDefault(k, false);
        boolean now = was ? v > STICK_OFF : v > STICK_ON;
        if (now != was) {
            stickState.put(k, now);
            handle(player, b, now);
        }
    }

    /** Lets go of everything a player holds (phone disconnected, game ended, ...). */
    public void releaseAll(int player) {
        standby.release(player);
        cancelHome(player);
        exec.execute(() -> {
            Set<PadButton> s = held.get(player);
            if (s != null) for (PadButton b : java.util.List.copyOf(s)) handle(player, b, false);
            stickState.keySet().removeIf(k -> k.startsWith(player + ":"));
            stopRepeat(player);
        });
    }

    private void handle(int player, PadButton b, boolean down) {
        boolean game = gameRunning.getAsBoolean();
        if (game != lastModeGame) {
            // mode switched: drop whatever was held in the old mode
            releaseInjectedKeys();
            repeats.values().forEach(f -> f.cancel(false));
            repeats.clear();
            repeatButton.clear();
            held.clear();
            lastModeGame = game;
        }
        // real controllers (LocalPads, negative players) only steer the menu: in a game the emulator reads them
        if (game && player < 0) return;
        Set<PadButton> set = held.computeIfAbsent(player, p -> EnumSet.noneOf(PadButton.class));
        if (down == set.contains(b)) return; // duplicate edge
        if (down) set.add(b);
        else set.remove(b);

        if (game) injectKey(player, b, down);
        else menuInput(player, b, down);
    }

    // ---- game mode ----------------------------------------------------------------------

    private void injectKey(int player, PadButton b, boolean down) {
        if (robot == null || (down && !keysEnabled.getAsBoolean())) return;
        int code = keyMap.keyCode(player, b, keyProfile.get());
        if (code < 0) return;
        int refs = keyRefs.getOrDefault(code, 0);
        try {
            if (down) {
                if (refs == 0) robot.keyPress(code);
                keyRefs.put(code, refs + 1);
            } else if (refs > 0) {
                if (refs == 1) {
                    robot.keyRelease(code);
                    keyRefs.remove(code);
                } else {
                    keyRefs.put(code, refs - 1);
                }
            }
        } catch (IllegalArgumentException e) {
            System.err.println("[input] key " + KeyMap.nameOf(code) + " cannot be typed on this system");
        }
    }

    private void releaseInjectedKeys() {
        if (robot != null) {
            for (int code : keyRefs.keySet()) {
                try {
                    robot.keyRelease(code);
                } catch (IllegalArgumentException ignored) {
                    // key never pressed successfully
                }
            }
        }
        keyRefs.clear();
    }

    // ---- menu mode ----------------------------------------------------------------------

    private void menuInput(int player, PadButton b, boolean down) {
        MenuActions m = menu;
        if (m == null || menuSuspended) return;
        long epoch = menuInputEpoch;
        if (b.isDirection()) {
            SwingUtilities.invokeLater(() -> { if (!menuSuspended && epoch == menuInputEpoch) m.pressed(player, b, down); });
            if (down) {
                fireDirection(m, b, epoch);
                stopRepeat(player);
                repeatButton.put(player, b);
                repeats.put(player, exec.scheduleAtFixedRate(() -> fireDirection(m, b, epoch), 380, 110, TimeUnit.MILLISECONDS));
            } else if (repeatButton.get(player) == b) {
                stopRepeat(player);
            }
            return;
        }
        SwingUtilities.invokeLater(() -> {
            if (menuSuspended || epoch != menuInputEpoch || m.pressed(player, b, down) || !down) return;
            switch (b) {
                case A, BUZZ_RED -> m.activate();           // a buzzer can still pick a game
                case B, BUZZ_YELLOW -> m.back();
                case L, ZL -> m.page(-1);
                case R, ZR -> m.page(1);
                case PLUS -> m.toggleGamepadInfo();
                case MINUS -> m.refresh();
                default -> { }
            }
        });
    }

    private void stopRepeat(int player) {
        ScheduledFuture<?> f = repeats.remove(player);
        if (f != null) f.cancel(false);
        repeatButton.remove(player);
    }

    private void fireDirection(MenuActions m, PadButton b, long epoch) {
        int dx = 0, dy = 0;
        switch (b) {
            case UP, LS_UP -> dy = -1;
            case DOWN, LS_DOWN -> dy = 1;
            case LEFT, LS_LEFT -> dx = -1;
            case RIGHT, LS_RIGHT -> dx = 1;
            default -> { return; }
        }
        int fx = dx, fy = dy;
        SwingUtilities.invokeLater(() -> { if (!menuSuspended && epoch == menuInputEpoch) m.navigate(fx, fy); });
    }
}
