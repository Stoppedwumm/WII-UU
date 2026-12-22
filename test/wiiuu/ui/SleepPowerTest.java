package wiiuu.ui;

import java.awt.Color;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;

import wiiuu.core.Config;
import wiiuu.core.Game;
import wiiuu.input.InputRouter;
import wiiuu.input.KeyMap;
import wiiuu.input.PadButton;

public final class SleepPowerTest {
    public static void main(String[] args) throws Exception {
        Config config = new Config(Files.createTempDirectory("wiiuu-sleep-power-"));
        config.set("ui.bootAnimation", "false");
        config.set("ui.music", "false");
        config.set("ui.sounds", "false");
        testSleep(config);
        System.out.println("SleepPowerTest passed");
    }

    private static void testSleep(Config config) throws Exception {
        InputRouter router = new InputRouter(new KeyMap(config), () -> false);
        AtomicInteger sleeps = new AtomicInteger();
        AtomicInteger wakes = new AtomicInteger();
        List<Boolean> mirrored = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            MenuView menu = new MenuView(config, true, new MenuView.Actions() {
                @Override public void launch(Game game) { throw new AssertionError("Unexpected launch"); }
                @Override public void openSettings() {}
                @Override public void quit() { throw new AssertionError("Sleep must keep the menu running"); }
                @Override public void refresh() {}
                @Override public void closeGame() {}
                @Override public void power(String action) { throw new AssertionError("Unexpected power action: " + action); }
                @Override public void standbyChanged(Runnable wake) {
                    if (wake == null) wakes.incrementAndGet();
                    else sleeps.incrementAndGet();
                    router.setStandby(wake);
                }
            });
            menu.setSize(960, 540);
            router.setMenu(menu);

            sleep(menu);
            check(sleeps.get() == 1, "The Power menu enters standby");
            BufferedImage screenshot = new BufferedImage(960, 540, BufferedImage.TYPE_INT_RGB);
            var canvas = screenshot.createGraphics();
            canvas.setColor(Color.WHITE);
            canvas.fillRect(0, 0, 960, 540);
            menu.paint(canvas);
            canvas.dispose();
            check(screenshot.getRGB(480, 270) == Color.BLACK.getRGB(), "Standby draws a black screen");

            check(menu.standbyKey(key(menu, KeyEvent.KEY_PRESSED)), "Keyboard wakes the menu");
            check(menu.standbyKey(key(menu, KeyEvent.KEY_PRESSED)), "Auto-repeat is consumed");
            check(menu.standbyKey(key(menu, KeyEvent.KEY_RELEASED)), "Wake key release is consumed");
            check(!menu.standbyKey(key(menu, KeyEvent.KEY_PRESSED)), "A new press is available to the menu");
            check(wakes.get() == 1, "One keyboard press causes one wake");

            router.button(1, PadButton.A, true, false, mirrored::add);
            sleep(menu);
            router.button(1, PadButton.A, false, false, mirrored::add);
            check(mirrored.equals(List.of(true, false)), "A held button from before sleep can be released");
            check(wakes.get() == 1, "A release alone does not wake the menu");
            router.button(1, PadButton.A, true, false, mirrored::add);
            router.button(1, PadButton.A, true, false, mirrored::add);
            router.stick(2, 0, 0.9f, 0, false, (x, y) -> check(x == 0 && y == 0, "Wake stick mirrors neutral"));
        });
        SwingUtilities.invokeAndWait(() -> {
            check(wakes.get() == 2, "Paired GamePad wakes the menu once");
            router.button(1, PadButton.A, true, false, mirrored::add);
            router.button(1, PadButton.A, false, false, mirrored::add);
            check(mirrored.equals(List.of(true, false)), "Wake press and release do not reach the game");
            router.button(1, PadButton.A, true, false, mirrored::add);
            check(mirrored.equals(List.of(true, false, true)), "The next press is delivered normally");
            router.stick(2, 0, 0.8f, 0, false, (x, y) -> check(x == 0 && y == 0, "Held wake stick stays neutral"));
            router.stick(2, 0, 0, 0, false, null);
            router.stick(2, 0, 0.8f, 0, false, (x, y) -> check(x == 0.8f, "Centered stick is usable again"));
        });
    }

    private static KeyEvent key(MenuView menu, int code) {
        return new KeyEvent(menu, code, 0, 0, KeyEvent.VK_ENTER, '\n');
    }

    private static void sleep(MenuView menu) {
        try {
            chooseSleep(menu);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void chooseSleep(MenuView menu) throws ReflectiveOperationException {
        Method powerItems = MenuView.class.getDeclaredMethod("powerItems");
        powerItems.setAccessible(true);
        List<?> items = (List<?>) powerItems.invoke(null);
        Method action = items.get(0).getClass().getDeclaredMethod("action");
        action.setAccessible(true);
        for (int i = 0; i < items.size(); i++) {
            if (!"sleep".equals(action.invoke(items.get(i)))) continue;
            Method choose = MenuView.class.getDeclaredMethod("choosePower", int.class);
            choose.setAccessible(true);
            choose.invoke(menu, i);
            return;
        }
        throw new AssertionError("Sleep is missing from Power");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
