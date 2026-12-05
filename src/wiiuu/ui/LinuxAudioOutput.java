package wiiuu.ui;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Optional system-level output picker for PulseAudio and PipeWire's PulseAudio server. */
final class LinuxAudioOutput {
    record Sink(String id, String label) {}
    private LinuxAudioOutput() {}

    private static String pactl(String... args) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) return null;
        Process process = null;
        try {
            var command = new ArrayList<String>();
            command.add("pactl");
            command.addAll(List.of(args));
            ProcessBuilder pb = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
            pb.environment().put("LC_ALL", "C");
            process = pb.start();
            // The output may exceed a pipe buffer: read it while the command runs.
            Process running = process;
            var output = new java.io.ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (var in = running.getInputStream()) { in.transferTo(output); }
                catch (java.io.IOException ignored) { }
            }, "audio-device-list");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(1200, TimeUnit.MILLISECONDS)) return null;
            reader.join(300);
            return process.exitValue() == 0 && !reader.isAlive()
                    ? output.toString(StandardCharsets.UTF_8).strip() : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    static List<Sink> sinks() { return parse(pactl("list", "sinks")); }
    static String current() { return pactl("get-default-sink"); }
    static boolean select(String id) { return pactl("set-default-sink", id) != null; }

    static List<Sink> parse(String text) {
        List<Sink> sinks = new ArrayList<>();
        if (text == null) return sinks;
        String id = null, label = null;
        for (String line : text.split("\\R")) {
            String s = line.strip();
            if (s.startsWith("Sink #")) {
                if (id != null) sinks.add(new Sink(id, label == null ? id : label));
                id = label = null;
            } else if (s.startsWith("Name: ")) id = s.substring(6).strip();
            else if (s.startsWith("Description: ")) label = s.substring(13).strip();
        }
        if (id != null) sinks.add(new Sink(id, label == null ? id : label));
        return List.copyOf(sinks);
    }
}
