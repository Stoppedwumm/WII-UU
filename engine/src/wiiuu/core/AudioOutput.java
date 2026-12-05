package wiiuu.core;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;

/** Shared local audio output selection. Never changes the operating system's default device. */
public final class AudioOutput {
    public static final String KEY = "audio.output";
    public static final String DEFAULT = "";
    private static volatile String selected = DEFAULT;

    public record Device(String id, String label) {}
    private AudioOutput() {}

    public static void select(String id) { selected = id == null ? DEFAULT : id; }
    public static String selected() { return selected; }

    // Mixer indexes change when USB or Bluetooth devices are plugged in. Persist metadata instead.
    static String id(Mixer.Info info) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                String.join("\u0000", info.getName(), info.getVendor(), info.getDescription(), info.getVersion())
                        .getBytes(StandardCharsets.UTF_8));
    }

    private static boolean supports(Mixer mixer, AudioFormat format) {
        return mixer.isLineSupported(new DataLine.Info(SourceDataLine.class, format));
    }

    public static List<Device> devices() {
        var devices = new LinkedHashMap<String, Device>();
        devices.put(DEFAULT, new Device(DEFAULT, "System default"));
        try {
            for (Mixer.Info info : AudioSystem.getMixerInfo()) {
                try {
                    Mixer mixer = AudioSystem.getMixer(info);
                    if (supports(mixer, new AudioFormat(44100, 16, 2, true, false))
                            || supports(mixer, new AudioFormat(48000, 16, 2, true, false))) {
                        devices.putIfAbsent(id(info), new Device(id(info), info.getName()));
                    }
                } catch (RuntimeException | LinkageError ignored) { }
            }
        } catch (RuntimeException | LinkageError ignored) { }
        return List.copyOf(devices.values());
    }

    public static String label(String id, List<Device> devices) {
        return devices.stream().filter(d -> d.id().equals(id)).map(Device::label)
                .findFirst().orElse("Unavailable (using system default)");
    }

    public static SourceDataLine open(AudioFormat format, int buffer) throws LineUnavailableException {
        return open(selected, format, buffer);
    }

    /** If a saved device is disconnected, busy or incompatible, use the normal default. */
    public static SourceDataLine open(String id, AudioFormat format, int buffer) throws LineUnavailableException {
        if (id != null && !id.isEmpty()) {
            try {
                for (Mixer.Info info : AudioSystem.getMixerInfo()) {
                    if (!id(info).equals(id)) continue;
                    Mixer mixer = AudioSystem.getMixer(info);
                    if (supports(mixer, format)) {
                        return opened((SourceDataLine) mixer.getLine(new DataLine.Info(SourceDataLine.class, format)),
                                format, buffer);
                    }
                }
            } catch (LineUnavailableException | RuntimeException | LinkageError e) {
                System.err.println("[audio] selected output unavailable: " + e.getMessage());
            }
        }
        return opened(AudioSystem.getSourceDataLine(format), format, buffer);
    }

    private static SourceDataLine opened(SourceDataLine line, AudioFormat format, int buffer)
            throws LineUnavailableException {
        try {
            line.open(format, buffer);
            return line;
        } catch (LineUnavailableException | RuntimeException | LinkageError e) {
            line.close();
            throw e;
        }
    }
}
