package wiiuu.screen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Powers down displays without changing their layout or suspending the host. */
public final class DisplaySleep implements AutoCloseable {
    private static final String WINDOWS_POWER = """
            using System;
            using System.Runtime.InteropServices;
            public static class WiiuuDisplayPower {
                [DllImport("user32.dll")]
                private static extern bool PostMessage(IntPtr window, uint message, UIntPtr command, IntPtr state);
                [DllImport("kernel32.dll")]
                private static extern uint SetThreadExecutionState(uint flags);
                public static void SetPower(int state) {
                    if (state == -1) SetThreadExecutionState(2); // ES_DISPLAY_REQUIRED
                    PostMessage(new IntPtr(0xffff), 0x0112, new UIntPtr(0xf170u), new IntPtr(state));
                }
            }
            """;

    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "display-power");
        thread.setDaemon(true);
        return thread;
    });
    private ScheduledFuture<?> pending;
    private Runnable restore;  // worker thread only

    public synchronized void setSleeping(boolean sleeping) {
        if (worker.isShutdown()) return;
        if (pending != null) pending.cancel(false);
        pending = null;
        if (sleeping) {
            // Give Swing time to paint black and the activating click or key time to settle.
            pending = worker.schedule(this::powerOff, 250, TimeUnit.MILLISECONDS);
        } else {
            worker.execute(this::powerOn);
        }
    }

    private void powerOff() {
        if (restore != null) return;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            restore = () -> windowsPower(-1);
            windowsPower(2);
        } else if (os.contains("mac")) {
            restore = () -> command("/usr/bin/caffeinate", "-u", "-t", "2");
            command("/usr/bin/pmset", "displaysleepnow");
        } else if (os.contains("linux")) {
            if (System.getenv("WAYLAND_DISPLAY") != null && !"x11".equalsIgnoreCase(System.getenv("XDG_SESSION_TYPE"))) {
                sleepWayland();
            } else if (System.getenv("DISPLAY") != null) {
                sleepX11();
            }
        }
    }

    private static void windowsPower(int state) {
        WinScript.run("display-power", WINDOWS_POWER, """
                param([int]$state)
                [WiiuuDisplayPower]::SetPower($state)
                """, 5, Integer.toString(state));
    }

    private void sleepX11() {
        String status = command("xset", "q");
        if (status == null) return;
        boolean wasDisabled = status.contains("DPMS is Disabled");
        if (!wasDisabled && !status.contains("DPMS is Enabled")) return;
        restore = () -> {
            command("xset", "dpms", "force", "on");
            // The console session normally disables DPMS. Restore that setting on wake.
            if (wasDisabled) command("xset", "-dpms");
        };
        if (!wasDisabled || command("xset", "+dpms") != null) command("xset", "dpms", "force", "off");
    }

    private void sleepWayland() {
        String status = command("wlopm");
        if (status == null) return;
        List<String> outputs = status.lines().map(String::strip)
                .filter(line -> line.endsWith(" on"))
                .map(line -> line.substring(0, line.length() - 3)).toList();
        if (outputs.isEmpty()) return;
        restore = () -> waylandPower("--on", outputs);
        waylandPower("--off", outputs);
    }

    private static void waylandPower(String mode, List<String> outputs) {
        List<String> args = new ArrayList<>();
        args.add("wlopm");
        for (String output : outputs) {
            args.add(mode);
            args.add(output);
        }
        command(args.toArray(String[]::new));
    }

    private void powerOn() {
        Runnable task = restore;
        restore = null;
        if (task != null) task.run();
    }

    /** A null result leaves the launcher on its black-screen fallback. */
    private static String command(String... args) {
        ProcessBuilder builder = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("LC_ALL", "C");
        try {
            Process process = builder.start();
            try (var stdout = process.getInputStream()) {
                if (process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0) {
                    return new String(stdout.readNBytes(8192), StandardCharsets.UTF_8);
                }
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        } catch (IOException ignored) {
            // The display server or optional helper may be unavailable.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    @Override public void close() {
        synchronized (this) {
            setSleeping(false);
            worker.shutdown();
        }
        try {
            worker.awaitTermination(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
