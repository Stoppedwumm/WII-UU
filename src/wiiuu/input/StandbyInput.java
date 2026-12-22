package wiiuu.input;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

/** Consumes the controls that wake the menu until they are released or centered. */
final class StandbyInput {
    private final Map<Integer, EnumSet<PadButton>> buttons = new HashMap<>();
    private final Map<Integer, Integer> sticks = new HashMap<>();
    private boolean sleeping;
    private Runnable wake;

    synchronized void set(Runnable wake) {
        this.wake = wake;
        sleeping = wake != null;
    }

    synchronized boolean button(int player, PadButton button, boolean down) {
        EnumSet<PadButton> held = buttons.get(player);
        if (held != null && held.contains(button)) {
            if (!down) {
                held.remove(button);
                if (held.isEmpty()) buttons.remove(player);
            }
            return true;
        }
        if (!sleeping) return false;
        // A release can belong to a button pressed before Sleep, such as the confirm button.
        if (!down) return button == PadButton.HOME;
        buttons.computeIfAbsent(player, ignored -> EnumSet.noneOf(PadButton.class)).add(button);
        requestWake();
        return true;
    }

    synchronized boolean stick(int player, int stick, double radius) {
        if (stick != 0 && stick != 1) return sleeping;
        int mask = sticks.getOrDefault(player, 0), bit = 1 << stick;
        if ((mask & bit) != 0) {
            if (radius < .35) {
                if (mask == bit) sticks.remove(player);
                else sticks.put(player, mask & ~bit);
            }
            return true;
        }
        if (!sleeping) return false;
        if (radius >= .55) {
            sticks.put(player, mask | bit);
            requestWake();
        }
        return true;
    }

    synchronized void release(int player) {
        buttons.remove(player);
        sticks.remove(player);
    }

    private void requestWake() {
        Runnable task = wake;
        wake = null;
        if (task != null) task.run();
    }
}
