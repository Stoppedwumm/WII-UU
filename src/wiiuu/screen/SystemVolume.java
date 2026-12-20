package wiiuu.screen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Adjusts the host's default audio output without doing OS I/O on the input thread. */
public final class SystemVolume {
    private static final String OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    private static final Pattern PULSE_PERCENT = Pattern.compile("(\\d+)%");
    private static final Pattern PIPEWIRE_VOLUME = Pattern.compile("Volume:\\s+(\\d+(?:\\.\\d+)?)");
    private final Consumer<Integer> notify;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "system-volume");
        thread.setDaemon(true);
        return thread;
    });
    private int pending;
    private boolean scheduled;

    public SystemVolume(Consumer<Integer> notify) { this.notify = notify; }

    public synchronized void turn(int points) {
        pending = Math.max(-100, Math.min(100, pending + points));
        if (!scheduled) {
            scheduled = true;
            worker.schedule(this::apply, 45, TimeUnit.MILLISECONDS);
        }
    }

    private void apply() {
        int points;
        synchronized (this) {
            points = pending;
            pending = 0;
        }
        try {
            if (points != 0) notify.accept(adjust(points));
        } finally {
            synchronized (this) {
                if (pending == 0) scheduled = false;
                else worker.schedule(this::apply, 45, TimeUnit.MILLISECONDS);
            }
        }
    }

    private static int percent(int value) { return Math.max(0, Math.min(100, value)); }

    private static Integer adjust(int points) {
        if (OS.contains("linux")) return linux(points);
        if (OS.contains("mac")) return integer(run("/usr/bin/osascript",
                "-e", "set v to (output volume of (get volume settings)) + (" + points + ")",
                "-e", "if v > 100 then set v to 100", "-e", "if v < 0 then set v to 0",
                "-e", "set volume output volume v", "-e", "return output volume of (get volume settings)"));
        if (OS.contains("win")) {
            List<String> lines = WinScript.run("system-volume", WINDOWS_CORE_AUDIO,
                    "[VolumeEndpoint]::Adjust([int]$args[0])\n", 8, Integer.toString(points));
            for (String line : lines) {
                Integer value = integer(line);
                if (value != null) return value;
            }
        }
        return null;
    }

    private static Integer linux(int points) {
        String sink = "@DEFAULT_SINK@";
        Integer volume = pulseVolume(run("pactl", "get-sink-volume", sink));
        if (volume != null) {
            int delta = percent(volume + points) - volume;
            if (delta == 0) return percent(volume);
            // A relative change preserves the current left/right balance.
            if (run("pactl", "set-sink-volume", sink, (delta > 0 ? "+" : "") + delta + "%") != null)
                return pulseVolume(run("pactl", "get-sink-volume", sink));
        }
        sink = "@DEFAULT_AUDIO_SINK@";
        if (run("wpctl", "set-volume", "-l", "1.0", sink, Math.abs(points) + "%" + (points > 0 ? "+" : "-")) == null)
            return null;
        String output = run("wpctl", "get-volume", sink);
        var matcher = PIPEWIRE_VOLUME.matcher(output == null ? "" : output);
        return matcher.find() ? percent((int) Math.round(100 * Double.parseDouble(matcher.group(1)))) : null;
    }

    static Integer pulseVolume(String output) {
        if (output == null) return null;
        var matcher = PULSE_PERCENT.matcher(output);
        Integer max = null;
        while (matcher.find()) {
            int value = Integer.parseInt(matcher.group(1));
            max = max == null ? value : Math.max(max, value);
        }
        return max;
    }

    private static Integer integer(String output) {
        if (output == null || !output.strip().matches("\\d{1,3}")) return null;
        return percent(Integer.parseInt(output.strip()));
    }

    private static String run(String... command) {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("LC_ALL", "C");
            process = builder.start();
            if (!process.waitFor(1500, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return null;
            try (var input = process.getInputStream()) {
                return new String(input.readNBytes(4096), StandardCharsets.UTF_8).strip();
            }
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    // Core Audio's endpoint interface, in COM vtable order.
    private static final String WINDOWS_CORE_AUDIO = """
            using System;
            using System.Runtime.InteropServices;
            public static class VolumeEndpoint {
                [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
                private class DeviceEnumerator {}
                [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"),
                 InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
                private interface IDeviceEnumerator {
                    void EnumAudioEndpoints(int flow, int mask, out IntPtr devices);
                    void GetDefaultAudioEndpoint(int flow, int role, out IDevice device);
                }
                [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"),
                 InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
                private interface IDevice {
                    void Activate(ref Guid iid, int context, IntPtr activation,
                        [MarshalAs(UnmanagedType.IUnknown)] out object result);
                }
                [ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"),
                 InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
                private interface IVolume {
                    void RegisterControlChangeNotify(IntPtr notify);
                    void UnregisterControlChangeNotify(IntPtr notify);
                    void GetChannelCount(out uint channels);
                    void SetMasterVolumeLevel(float decibels, ref Guid context);
                    void SetMasterVolumeLevelScalar(float value, ref Guid context);
                    void GetMasterVolumeLevel(out float decibels);
                    void GetMasterVolumeLevelScalar(out float value);
                }
                public static int Adjust(int delta) {
                    var enumerator = (IDeviceEnumerator)new DeviceEnumerator();
                    IDevice device;
                    enumerator.GetDefaultAudioEndpoint(0, 1, out device);
                    Guid iid = typeof(IVolume).GUID;
                    object endpoint;
                    device.Activate(ref iid, 23, IntPtr.Zero, out endpoint);
                    var volume = (IVolume)endpoint;
                    float current;
                    volume.GetMasterVolumeLevelScalar(out current);
                    float target = Math.Max(0, Math.Min(1, current + delta / 100f));
                    Guid context = Guid.Empty;
                    volume.SetMasterVolumeLevelScalar(target, ref context);
                    volume.GetMasterVolumeLevelScalar(out current);
                    return (int)Math.Round(current * 100);
                }
            }
            """;
}
