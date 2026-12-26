package wiiuu.disc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import wiiuu.core.DiscManifest;
import wiiuu.core.Systems;

public final class DiscAuthorTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("disc-author-test");
        Path source = Files.createDirectory(root.resolve("My game"));
        Path cue = Files.writeString(source.resolve("Game.cue"), "FILE \"Track 01.bin\" BINARY\n");
        Path track = Files.write(source.resolve("Track 01.bin"), new byte[]{1, 2, 3});
        Path intro = Files.write(root.resolve("Intro.mp4"), new byte[]{4});
        Path art = Files.write(root.resolve("Cover.png"), new byte[]{5});
        Path audio = Files.write(root.resolve("Theme.flac"), new byte[]{6});
        Path midi = Files.write(root.resolve("Selection.mid"), new byte[]{7});
        var console = Systems.byId("ps1").orElseThrow();
        var game = new DiscAuthor.GameInput(console, "Sample game", cue, true, art, midi);
        var project = new DiscAuthor.Project("Sammlung Ä", "Creator", "First line\nSecond line", intro, audio, art, List.of(game));
        Path export = root.resolve("Disc folder");
        DiscAuthor.export(project, export, false, DiscAuthor.DVD, ignored -> {});
        verify(project, export, track, intro, art, audio, midi);

        try {
            DiscAuthor.export(project, export, false, DiscAuthor.DVD, ignored -> {});
            throw new AssertionError("Export replaced an existing folder");
        } catch (IOException expected) {
            check(expected.getMessage().contains("new destination"), "Non-overwrite error");
        }
        var incomplete = new DiscAuthor.GameInput(console, game.title(), cue, false, art, midi);
        Path incompleteFolder = root.resolve("Incomplete");
        try {
            DiscAuthor.export(new DiscAuthor.Project("Incomplete", "", "", null, null, null, List.of(incomplete)),
                    incompleteFolder, false, DiscAuthor.DVD, ignored -> {});
            throw new AssertionError("Export accepted a game with missing tracks");
        } catch (IOException expected) {
            check(!Files.exists(incompleteFolder) && expected.getMessage().contains("Missing game files"),
                    "Incomplete exports are rejected before publication");
        }
        if (args.length > 0 && args[0].equals("--iso")) {
            Path iso = root.resolve("Disc image.iso");
            DiscAuthor.export(project, iso, true, DiscAuthor.DVD, System.out::println);
            Path extracted = root.resolve("Extracted ISO");
            Process unpack = new ProcessBuilder("xorriso", "-osirrox", "on", "-indev", iso.toString(),
                    "-extract", "/", extracted.toString()).inheritIO().start();
            check(unpack.waitFor() == 0, "ISO filesystem can be read");
            verify(project, extracted, track, intro, art, audio, midi);
        }
        System.out.println("Disc Creator metadata, media, game tracks and safe exports passed");
    }

    private static void verify(DiscAuthor.Project project, Path export, Path track, Path intro,
                               Path art, Path audio, Path midi) throws IOException {
        DiscManifest manifest = DiscManifest.read(export);
        check(manifest != null && manifest.title().equals(project.title()) && manifest.author().equals(project.author())
                && manifest.description().equals(project.description()), "Collection metadata round-trips with Unicode and newlines");
        var row = manifest.games().get(0);
        Path savedGame = DiscManifest.localFile(export, row.file());
        check(row.system().equals("ps1") && row.title().equals("Sample game") && savedGame != null,
                "A console and title are retained for each game");
        check(DiscManifest.tracksPresent(export, savedGame), "CUE and companion files stay together");
        same(savedGame.resolveSibling("Track 01.bin"), track);
        same(DiscManifest.localFile(export, manifest.intro()), intro);
        same(DiscManifest.localFile(export, manifest.theme()), audio);
        same(DiscManifest.localFile(export, manifest.cover()), art);
        same(DiscManifest.localFile(export, row.cover()), art);
        same(DiscManifest.localFile(export, row.theme()), midi);
    }

    private static void same(Path actual, Path expected) throws IOException {
        check(actual != null && Files.mismatch(actual, expected) == -1, "Copy retains " + expected.getFileName());
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
