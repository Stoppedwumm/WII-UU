package wiiuu.ui;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import javax.swing.SwingUtilities;
import wiiuu.core.*;

public final class NativePortPickerTest {
    public static void main(String[] args) throws Exception {
        Config config = new Config(Files.createTempDirectory("native-picker"));
        Game game = new Game(Systems.byId("n64").orElseThrow(), "Banjo-Kazooie",
                config.home().resolve("banjo.z64"), List.of());
        List<RecompManager.Port> choices = List.of(new RecompManager.Port("lighthouse", "Lighthouse"),
                new RecompManager.Port("banjo-kazooie", "Banjo: Recompiled"),
                new RecompManager.Port("emulator", "Regular emulator"));
        MenuView menu = new MenuView(config, true);
        Sfx.setEnabled(false);
        SwingUtilities.invokeAndWait(() -> menu.setSize(1280, 720));

        var defaultChoice = menu.chooseNativePort(game, choices);
        SwingUtilities.invokeAndWait(menu::activate);
        check("lighthouse".equals(defaultChoice.get(2, TimeUnit.SECONDS)), "default is first choice");

        var other = menu.chooseNativePort(game, choices);
        SwingUtilities.invokeAndWait(() -> { menu.navigate(0, 1); menu.activate(); });
        check("banjo-kazooie".equals(other.get(2, TimeUnit.SECONDS)), "direction selects alternate port");

        var emulator = menu.chooseNativePort(game, choices);
        SwingUtilities.invokeAndWait(() -> { menu.page(1); menu.page(1); menu.activate(); });
        check("emulator".equals(emulator.get(2, TimeUnit.SECONDS)), "shoulders navigate to emulator");

        var cancel = menu.chooseNativePort(game, choices);
        SwingUtilities.invokeAndWait(menu::back);
        check(cancel.get(2, TimeUnit.SECONDS) == null, "back cancels");

        var stale = menu.chooseNativePort(game, choices);
        stale.complete(null);
        var fresh = menu.chooseNativePort(game, choices);
        SwingUtilities.invokeAndWait(menu::activate);
        check("lighthouse".equals(fresh.get(2, TimeUnit.SECONDS)), "stale cancellation cannot dismiss newer picker");
        System.out.println("Native port picker tests passed");
    }
    private static void check(boolean ok, String label) { if (!ok) throw new AssertionError(label); }
}
