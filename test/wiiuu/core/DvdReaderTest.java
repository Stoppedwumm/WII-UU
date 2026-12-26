package wiiuu.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class DvdReaderTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("wiiuu-disc-");
        Path data = Files.createDirectory(root.resolve("Games and Video"));
        Path roms = Files.createDirectory(data.resolve("RoMs"));
        Path nes = Files.write(roms.resolve("A_game.nes"), new byte[] { 1 });
        Path ps2 = Files.createDirectory(roms.resolve("PS2"));
        Path ps2File = Files.write(ps2.resolve("A game.chd"), new byte[] { 2 });
        Path videos = Files.createDirectory(data.resolve("Videos"));
        Path video = Files.write(videos.resolve("Clip.mp4"), new byte[] { 3 });
        Path wii = roms.resolve("Wii.iso");
        Files.write(wii, ByteBuffer.allocate(32).putInt(0x18, 0x5d1c9ea3).array());
        Path ps2Iso = data.resolve("PlayStation 2.iso");
        writeSonyIso(ps2Iso);
        Files.write(roms.resolve("Unrecognized.iso"), new byte[32]);
        Path ps1 = Files.createDirectory(roms.resolve("ps1"));
        Files.write(ps1.resolve("Track one.bin"), new byte[] { 4 });
        Path cue = Files.writeString(ps1.resolve("Playable.cue"), "FILE \"Track one.bin\" BINARY\n  TRACK 01 MODE2/2352\n");
        Path outside = Files.write(root.resolve("outside.bin"), new byte[] { 5 });
        Files.writeString(ps1.resolve("Outside.cue"), "FILE \"" + outside + "\" BINARY\n");
        Files.writeString(ps1.resolve("Remote.m3u"), "https://example.com/game.chd\n");
        Files.writeString(ps1.resolve("Cycle.m3u"), "Cycle.m3u\n");
        Path entriesLink = ps1.resolve("Linked.chd");
        try {
            Files.createSymbolicLink(entriesLink, outside);
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
            // Some Windows environments disallow creating symlinks.
        }
        List<DvdReader.Entry> entries = DvdReader.readDisc(new DvdReader.Drive(data, "/dev/sr0"), true);
        check(entries.size() == 6, "Exactly six supported files: " + entries);
        checkEntry(entries, nes, DvdReader.Kind.ROM, "nes");
        checkEntry(entries, ps2File, DvdReader.Kind.ROM, "ps2");
        checkEntry(entries, ps2Iso, DvdReader.Kind.ROM, "ps2");
        checkEntry(entries, wii, DvdReader.Kind.ROM, "wii");
        checkEntry(entries, cue, DvdReader.Kind.ROM, "ps1");
        checkEntry(entries, video, DvdReader.Kind.VIDEO_FILE, "dvd-video");

        Path dvd = Files.createDirectory(root.resolve("Movie"));
        Path videoTs = Files.createDirectory(dvd.resolve("video_ts"));
        Files.write(videoTs.resolve("video_ts.ifo"), new byte[] { 1 });
        Files.write(videoTs.resolve("VTS_01_1.VOB"), new byte[] { 1 });
        List<DvdReader.Entry> dvdEntries = DvdReader.readDisc(new DvdReader.Drive(dvd, "/dev/sr1"), true);
        check(dvdEntries.size() == 1, "DVD-Video is one title, not separate VOB files");
        checkEntry(dvdEntries, dvd, DvdReader.Kind.DVD_VIDEO, "dvd-video");
        check(Launcher.isVideo(dvdEntries.get(0).game()), "DVD playback uses video controls");

        Path gameDisc = Files.createDirectory(root.resolve("Game Disc"));
        Files.writeString(gameDisc.resolve("system.cnf"), "BOOT2 = cdrom0:\\SLUS_123.45;1\r\nVER = 1.00\r\n");
        List<DvdReader.Entry> games = DvdReader.readDisc(new DvdReader.Drive(gameDisc, "D:"), true);
        checkEntry(games, gameDisc, DvdReader.Kind.GAME_DISC, "ps2");
        check(DvdReader.readDisc(new DvdReader.Drive(gameDisc, "/dev/disk2"), false).isEmpty(),
                "Physical PCSX2 option is absent on systems without device support");
        check(Launcher.physicalDiscCommand("pcsx2 -fullscreen -batch -- {rom}", games.get(0))
                .equals(List.of("pcsx2", "-fullscreen", "-batch", "-disc", "D:\\")), "PCSX2 receives the Windows root drive");
        DvdReader.Entry linux = new DvdReader.Entry(games.get(0).game(), DvdReader.Kind.GAME_DISC, "/dev/sr0");
        check(Launcher.physicalDiscCommand("pcsx2 -batch -- {rom}", linux)
                .equals(List.of("pcsx2", "-batch", "-disc", "/dev/sr0")), "PCSX2 receives the Linux optical device");

        Config config = new Config(root.resolve("wiiuu"));
        var plugin = PluginStore.catalog().stream().filter(PluginStore.Entry::discPlugin).findFirst().orElseThrow();
        PluginStore.setEnabled(config, plugin, true);
        check(PluginStore.active(config).contains(plugin) && plugin.script().isEmpty(), "DVD Reader is a built-in dock plugin");
        check(!Files.exists(config.home().resolve("plugin-runtime")), "DVD Reader needs no Node runtime");
        Path authored = Files.createDirectory(root.resolve("Curated disc"));
        Files.createDirectories(authored.resolve("ROMs/nes/1"));
        Path curatedFile = Files.write(authored.resolve("ROMs/nes/1/game.nes"), new byte[]{1});
        Files.createDirectory(authored.resolve(DiscManifest.MEDIA));
        Path intro = Files.write(authored.resolve("WIIUU-MEDIA/intro.mp4"), new byte[]{2});
        Path theme = Files.write(authored.resolve("WIIUU-MEDIA/theme.mid"), new byte[]{3});
        Files.write(authored.resolve("WIIUU-MEDIA/cover.png"), new byte[]{4});
        new DiscManifest("Favorites", "Creator", "Collection notes", "WIIUU-MEDIA/intro.mp4",
                "WIIUU-MEDIA/theme.mid", "../../outside.png",
                List.of(new DiscManifest.Title("nes", "ROMs/nes/1/game.nes", "Game title",
                        "WIIUU-MEDIA/cover.png", "https://example.com/audio.mp3"))).write(authored);
        var collection = DvdReader.readCollection(authored);
        check(collection.title().equals("Favorites") && collection.description().equals("Collection notes"),
                "Authored disc metadata is readable");
        check(collection.intro().game().path().equals(intro) && collection.theme().equals(theme), "Intro and MIDI are found");
        check(collection.cover() == null && collection.games().get(0).theme() == null, "External assets are ignored");
        var curated = collection.games().get(0);
        check(curated.entry().game().path().equals(curatedFile) && curated.entry().game().name().equals("Game title")
                && curated.cover().endsWith("cover.png"), "Curated game title and cover override the raw filename");
        System.out.println("DVD Reader format detection, track boundaries, optical commands and plugin activation passed");
    }

    private static void writeSonyIso(Path file) throws IOException {
        int sector = 2048;
        ByteBuffer iso = ByteBuffer.allocate(22 * sector).order(ByteOrder.LITTLE_ENDIAN);
        int descriptor = 16 * sector;
        iso.put(descriptor, (byte) 1);
        iso.put(descriptor + 1, "CD001".getBytes(StandardCharsets.US_ASCII));
        iso.putInt(descriptor + 158, 20).putInt(descriptor + 166, sector);
        int record = 20 * sector;
        byte[] name = "SYSTEM.CNF;1".getBytes(StandardCharsets.US_ASCII);
        byte[] config = "BOOT2 = cdrom0:\\SLUS_123.45;1\r\n".getBytes(StandardCharsets.US_ASCII);
        iso.put(record, (byte) (33 + name.length + 1)).putInt(record + 2, 21).putInt(record + 10, config.length);
        iso.put(record + 32, (byte) name.length).put(record + 33, name);
        iso.put(21 * sector, config);
        Files.write(file, iso.array());
    }

    private static void checkEntry(List<DvdReader.Entry> entries, Path path, DvdReader.Kind kind, String system) {
        check(entries.stream().anyMatch(entry -> entry.game().path().equals(path) && entry.kind() == kind
                && entry.game().system().id().equals(system)), "Missing " + kind + " " + path);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
