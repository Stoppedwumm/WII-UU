package wiiuu.input;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import wiiuu.core.Config;

public final class HomeVolumeTest {
    public static void main(String[] args) throws Exception {
        HomeVolumeGesture gesture = new HomeVolumeGesture();
        Object game = new Object();
        gesture.press(1, game);
        check(turn(gesture, game, 1, 150, 360) == 60, "Clockwise turn crosses the angle seam");
        check(!gesture.release(1, game), "Rotation consumes HOME");
        check(gesture.rotate(1, game, 1, 0) == 0, "Held stick remains captured until it centers");
        check(gesture.rotate(1, game, 0, 0) == null, "Center restores the right stick");
        gesture.press(1, game);
        check(turn(gesture, game, 1, -150, -360) == -60, "Counterclockwise turn lowers volume");
        check(gesture.rotate(2, game, 1, 0) == null, "Another player's stick is untouched");
        check(!gesture.release(1, game), "Counterclockwise also consumes HOME");

        gesture.press(1, game);
        check(gesture.rotate(1, game, .1f, -.1f) == 0, "Small movement is filtered");
        check(gesture.release(1, game), "Center jitter still counts as a plain HOME");
        gesture.press(1, game);
        check(!gesture.release(1, new Object()), "Release cannot trigger HOME in a new game");
        gesture.press(1, game);
        gesture.cancel(1);
        check(!gesture.release(1, game), "Disconnect is not a tap");
        gesture.press(1, null);
        check(gesture.rotate(1, null, 1, 0) == null, "Idle menu keeps ordinary stick input");
        check(gesture.release(1, null), "Plain HOME is still available in the menu");

        check(Arrays.equals(LocalPads.rightStickAxes("0 3003f"), new int[]{3, 4}), "Xbox axis order");
        check(Arrays.equals(LocalPads.rightStickAxes("27"), new int[]{2, 3}), "Z/RZ fallback axis order");
        checkRouter(game);
        System.out.println("HOME release, rotary direction, player isolation and mirrored controls passed");
    }

    private static int turn(HomeVolumeGesture gesture, Object game, int player, int start, int degrees) {
        int volume = 0;
        int count = 36;
        for (int i = 0; i <= count; i++) {
            double angle = Math.toRadians(start + degrees * (double) i / count);
            volume += gesture.rotate(player, game, (float) Math.cos(angle), (float) Math.sin(angle));
        }
        return volume;
    }

    private static void checkRouter(Object game) throws Exception {
        var config = new Config(Files.createTempDirectory("wiiuu-home-volume-"));
        var router = new InputRouter(new KeyMap(config), () -> true);
        AtomicInteger volume = new AtomicInteger();
        router.setVolumeGesture(() -> game, volume::addAndGet);
        List<Boolean> mirrored = java.util.Collections.synchronizedList(new ArrayList<>());
        CountDownLatch released = new CountDownLatch(1);
        java.util.function.Consumer<Boolean> mirror = down -> {
            mirrored.add(down);
            if (!down) released.countDown();
        };
        check(!router.button(1, PadButton.HOME, true, false, mirror), "Press is pending");
        check(mirrored.isEmpty(), "HOME must not reach a running game on press");
        router.stick(1, 1, 1, 0, false, (x, y) -> check(x == 0 && y == 0, "No stick leak"));
        router.stick(1, 1, 0, 1, false, (x, y) -> check(x == 0 && y == 0, "No stick leak"));
        check(volume.get() > 0, "Right stick reaches the volume backend");
        check(!router.button(1, PadButton.HOME, false, false, mirror), "Gesture has no tap response");
        check(mirrored.isEmpty(), "Gesture sends no mirrored HOME");
        router.stick(1, 1, 0, 0);
        router.button(1, PadButton.HOME, true, false, mirror);
        check(router.button(1, PadButton.HOME, false, false, mirror), "Plain release signals a tap");
        check(released.await(2, TimeUnit.SECONDS) && mirrored.equals(List.of(true, false)),
                "Emulator sees one complete HOME pulse after release");
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
