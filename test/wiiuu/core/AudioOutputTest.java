package wiiuu.core;

import java.nio.file.Files;
import java.util.List;
import javax.sound.sampled.Mixer;

public final class AudioOutputTest {
    private static Mixer.Info info(String name) {
        return new Mixer.Info(name, "vendor", "description", "1") {};
    }
    public static void main(String[] args) throws Exception {
        String id = AudioOutput.id(info("USB audio"));
        check(id.equals(AudioOutput.id(info("USB audio"))), "stable device id");
        check(!id.equals(AudioOutput.id(info("HDMI audio"))), "distinct device");
        check(AudioOutput.devices().get(0).id().isEmpty(), "default always offered");
        check(AudioOutput.label("missing", List.of()).contains("Unavailable"), "missing device visible");
        var home = Files.createTempDirectory("audio-output-test");
        Config config = new Config(home);
        config.set(AudioOutput.KEY, id);
        config.save();
        Config restored = new Config(home);
        check(id.equals(restored.get(AudioOutput.KEY, "")), "persisted");
        check(id.equals(new Cores(restored).choccyOptions("nes").get("wiiuu.audioOutput")), "game receives device");
        AudioOutput.select(id);
        check(id.equals(AudioOutput.selected()), "live selection");
        AudioOutput.select(null);
        check(AudioOutput.selected().isEmpty(), "reset default");
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
