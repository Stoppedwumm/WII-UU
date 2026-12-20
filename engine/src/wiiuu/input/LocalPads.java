package wiiuu.input;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import wiiuu.core.Joysticks;

/**
 * Real controllers (USB / Bluetooth pads) in WII-UU's own menu, on Linux: Java has no gamepad API,
 * so each controller's input devices are read directly. Buttons come from its event device
 * (/dev/input/eventN), where every button has a standard code by position (BTN_SOUTH, BTN_EAST,
 * ...); the sticks from its joystick device (/dev/input/jsN), which the kernel scales to
 * ±32767 whatever the pad. Both are readable by the logged-in user (udev's "uaccess").
 *
 * <p>They drive the menu through WII-UU's InputRouter like a phone does, as players -1, -2, ...,
 * which the router ignores while a game runs (the emulator reads the controller itself). The
 * phones' own virtual controllers are skipped: the phones already drive the menu.
 *
 * <p>The bottom button confirms and the right one goes back, as on most controllers;
 * input.padConfirm=east swaps them (Nintendo style). Shoulders and triggers change the page,
 * Start shows the GamePad info, Select refreshes. The top and left buttons are X and Y (as on the
 * GamePad), which only the setup guide's controller test shows.
 */
public final class LocalPads {
    private static final int EV_KEY = 1, EV_ABS = 3;
    private static final int BTN_SOUTH = 0x130, BTN_EAST = 0x131, BTN_NORTH = 0x133, BTN_WEST = 0x134, BTN_TL = 0x136, BTN_TR = 0x137;
    private static final int BTN_TL2 = 0x138, BTN_TR2 = 0x139, BTN_SELECT = 0x13a, BTN_START = 0x13b, BTN_MODE = 0x13c;
    private static final int BTN_DPAD_UP = 0x220, BTN_DPAD_DOWN = 0x221, BTN_DPAD_LEFT = 0x222, BTN_DPAD_RIGHT = 0x223;
    private static final int ABS_HAT0X = 0x10, ABS_HAT0Y = 0x11;
    /** struct input_event: two longs of time, then u16 type, u16 code, s32 value */
    private static final int EVENT_SIZE = System.getProperty("os.arch", "").contains("64") ? 24 : 16;

    private final PadSink router;
    private volatile boolean confirmEast;
    /** device nodes being read now (event5, js0, ...) */
    private final Set<String> open = ConcurrentHashMap.newKeySet();
    /** players handed out per controller (by its event node), -1, -2, ... */
    private final ConcurrentHashMap<String, Integer> players = new ConcurrentHashMap<>();

    /** controller names by player (-1, -2, ...), for the setup guide's controller test */
    private static final ConcurrentHashMap<Integer, String> NAMES = new ConcurrentHashMap<>();

    /** Controllers WII-UU took over as players of their own (WII-UU's GamePad server knows them): player to name. */
    private static volatile java.util.function.Supplier<java.util.Map<Integer, String>> taken = java.util.Map::of;

    public static void setTaken(java.util.function.Supplier<java.util.Map<Integer, String>> controllers) {
        taken = controllers;
    }

    /** The name of the real controller playing as {@code player} (below 0 here, above for one taken over), or null. */
    public static String name(int player) {
        return player < 0 ? NAMES.get(player) : taken.get().get(player);
    }

    /** The names of the real controllers connected now. */
    public static java.util.List<String> names() {
        java.util.List<String> all = new java.util.ArrayList<>(NAMES.values());
        all.addAll(taken.get().values());
        return all.stream().sorted().toList();
    }

    public LocalPads(PadSink router, boolean confirmEast) {
        this.router = router;
        this.confirmEast = confirmEast;
    }

    /** Keep a single live evdev reader while applying the newly signed-in user's button preference. */
    public void setConfirmEast(boolean confirmEast) {
        this.confirmEast = confirmEast;
    }

    /** Watches for controllers (also ones plugged in later). Linux only; elsewhere does nothing. */
    public void start() {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) return;
        Thread t = new Thread(() -> {
            java.util.Set<String> seen = new java.util.HashSet<>();
            while (true) {
                java.util.Set<String> now = new java.util.HashSet<>();
                for (Joysticks.Device d : Joysticks.list()) {
                    if (d.ours() || d.event() == null) continue;
                    now.add(d.event());
                    // only once it was there a scan ago: WII-UU's controller helper (which checks twice a
                    // second) takes new ones over first, rather than both reading it at once
                    if (!seen.contains(d.event()) || Joysticks.claimed(d.event())) continue;
                    int player = players.computeIfAbsent(d.event(), k -> -(players.size() + 1));
                    if (open.add(d.event())) start("event-" + d.event(), () -> readEvents(d, player));
                    if (open.add(d.js())) start("js-" + d.js(), () -> readSticks(d, player));
                }
                seen = now;
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "local-pads");
        t.setDaemon(true);
        t.start();
    }

    private void start(String name, Runnable reader) {
        Thread t = new Thread(reader, "pad-" + name);
        t.setDaemon(true);
        t.start();
    }

    /** Buttons and the d-pad, from the event device. */
    private void readEvents(Joysticks.Device d, int player) {
        Path node = Path.of("/dev/input", d.event());
        try (InputStream in = Files.newInputStream(node)) {
            System.out.println("[input] " + d.name() + " controls the menu");
            NAMES.put(player, d.name());
            pumpEvents(in, player, EVENT_SIZE);
        } catch (IOException e) {
            if (Files.exists(node)) System.err.println("[input] can't read " + d.name() + " (" + node + "): " + e.getMessage());
        } finally {
            router.releaseAll(player);
            NAMES.remove(player);
            open.remove(d.event());
        }
    }

    /** Reads input_events ({@code size} bytes each) until the stream ends. */
    void pumpEvents(InputStream in, int player, int size) throws IOException {
        final int EVENT_SIZE = size;
        {
            byte[] buf = new byte[EVENT_SIZE];
            ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
            int hatX = 0, hatY = 0;
            while (in.readNBytes(buf, 0, EVENT_SIZE) == EVENT_SIZE) {
                int type = bb.getShort(EVENT_SIZE - 8) & 0xffff, code = bb.getShort(EVENT_SIZE - 6) & 0xffff;
                int value = bb.getInt(EVENT_SIZE - 4);
                if (type == EV_KEY && value != 2) {                    // 2 = auto-repeat; the router repeats itself
                    PadButton b = button(code);
                    if (b != null) router.button(player, b, value != 0);
                } else if (type == EV_ABS && code == ABS_HAT0X) {
                    hatX = hat(player, hatX, Integer.signum(value), PadButton.LEFT, PadButton.RIGHT);
                } else if (type == EV_ABS && code == ABS_HAT0Y) {
                    hatY = hat(player, hatY, Integer.signum(value), PadButton.UP, PadButton.DOWN);
                }
            }
        }
    }

    /** Sticks from the joystick device, with values already scaled to ±32767. */
    private void readSticks(Joysticks.Device d, int player) {
        Path node = Path.of("/dev/input", d.js());
        int[] right = {-1, -1};
        try {
            right = rightStickAxes(Files.readString(Path.of("/sys/class/input", d.js(), "device/capabilities/abs")));
        } catch (IOException | NumberFormatException ignored) {
            // The left stick is still usable if the kernel's axis bitmap is unavailable.
        }
        try (InputStream in = Files.newInputStream(node)) {
            pumpSticks(in, player, right);
        } catch (IOException e) {
            // unplugged, or no permission (the event device says so)
        } finally {
            open.remove(d.js());
        }
    }

    /** Reads js_events (8 bytes each) until the stream ends. */
    static int[] rightStickAxes(String capabilities) {
        String low = capabilities.strip().replaceFirst("^.*\\s", "");
        int bits = Integer.parseInt(low.substring(Math.max(0, low.length() - 2)), 16);
        // joydev numbers supported EV_ABS codes in ascending order. Some pads use Z/RZ.
        int x = (bits & 0x18) == 0x18 ? 3 : 2;
        int y = x == 3 ? 4 : 5;
        int xy = (1 << x) | (1 << y);
        if ((bits & xy) != xy) return new int[]{-1, -1};
        return new int[]{Integer.bitCount(bits & ((1 << x) - 1)), Integer.bitCount(bits & ((1 << y) - 1))};
    }

    void pumpSticks(InputStream in, int player, int[] right) throws IOException {
        byte[] buf = new byte[8];
        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        float[] x = new float[2], y = new float[2];
        while (in.readNBytes(buf, 0, 8) == 8) {
            int type = buf[6] & 0x7f, number = buf[7] & 0xff;   // 0x80: initial state
            if (type != 2) continue;
            int stick = number == right[0] || number == right[1] ? 1 : 0;
            if (stick == 0 && number > 1) continue;
            float value = Math.max(-1f, bb.getShort(4) / 32767f);
            if (number == (stick == 0 ? 0 : right[0])) x[stick] = value;
            else y[stick] = value;
            router.stick(player, stick, x[stick], y[stick]);
        }
    }

    private int hat(int player, int was, int now, PadButton minus, PadButton plus) {
        if (now == was) return was;
        if (was < 0) router.button(player, minus, false);
        if (was > 0) router.button(player, plus, false);
        if (now < 0) router.button(player, minus, true);
        if (now > 0) router.button(player, plus, true);
        return now;
    }

    /** A controller button as the phone's button it stands for in the menu, or null. */
    private PadButton button(int code) {
        return switch (code) {
            case BTN_SOUTH -> confirmEast ? PadButton.B : PadButton.A;
            case BTN_EAST -> confirmEast ? PadButton.A : PadButton.B;
            case BTN_NORTH -> PadButton.X;      // by position, as on the GamePad; nothing in the menu, the guide shows them
            case BTN_WEST -> PadButton.Y;
            case BTN_TL, BTN_TL2 -> PadButton.L;
            case BTN_TR, BTN_TR2 -> PadButton.R;
            case BTN_START -> PadButton.PLUS;
            case BTN_SELECT -> PadButton.MINUS;
            case BTN_MODE -> PadButton.HOME;
            case BTN_DPAD_UP -> PadButton.UP;
            case BTN_DPAD_DOWN -> PadButton.DOWN;
            case BTN_DPAD_LEFT -> PadButton.LEFT;
            case BTN_DPAD_RIGHT -> PadButton.RIGHT;
            default -> null;
        };
    }
}
