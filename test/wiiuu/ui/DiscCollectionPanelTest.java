package wiiuu.ui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import wiiuu.core.DvdReader;
import wiiuu.core.Game;
import wiiuu.core.Systems;

public final class DiscCollectionPanelTest {
    public static void main(String[] args) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var intro = new Game(DvdReader.VIDEO, "Collection intro", Path.of("intro.mp4"), List.of());
            var game = new Game(Systems.byId("nes").orElseThrow(), "A game", Path.of("game.nes"), List.of());
            var selected = new DvdReader.CuratedGame(new DvdReader.Entry(game, DvdReader.Kind.ROM, null), null, null);
            var collection = new DvdReader.Collection("Collection", "Creator", "These are the notes.", null, null,
                    new DvdReader.Entry(intro, DvdReader.Kind.VIDEO_FILE, null), List.of(selected));
            List<Game> launches = new ArrayList<>();
            AtomicInteger exits = new AtomicInteger();
            try (var panel = new DvdReaderPanel(() -> {}, exits::incrementAndGet, entry -> {
                launches.add(entry.game());
                return null;
            }, () -> {})) {
                panel.showScan(new DvdReader.Scan(List.of(), List.of(collection), "One collection"));
                check(launches.equals(List.of(intro)) && panel.playingFromCollection(intro), "Opening a collection starts its intro");
                panel.playbackEnded(intro);
                panel.screen().navigate(1, 0);
                panel.screen().navigate(1, 0);
                panel.screen().activate();
                check(launches.equals(List.of(intro, game)) && panel.playingFromCollection(game), "The game launches after the intro");
                panel.playbackEnded(game);
                check(exits.get() == 0, "Game exit returns to the collection");
                panel.back();
                panel.back();
                check(exits.get() == 1 && launches.size() == 2, "Return to the disc list and close");
            }
        });
        System.out.println("Collection intro, game launch and return passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
