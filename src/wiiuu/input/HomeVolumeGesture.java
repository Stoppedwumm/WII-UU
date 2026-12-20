package wiiuu.input;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** A held HOME is a modifier until its release. The right stick acts as a rotary knob. */
final class HomeVolumeGesture {
    private static final double STEP = Math.PI / 15; // 30 two-percent steps per turn
    private static final double ENGAGE = 0.62, CENTER = 0.45;

    private static final class Hold {
        final Object context;
        double angle = Double.NaN, travel;
        boolean used;

        Hold(Object context) { this.context = context; }
    }

    private final Map<Integer, Hold> held = new HashMap<>();
    private final Set<Integer> recenter = new HashSet<>();

    synchronized boolean press(int player, Object context) {
        if (held.containsKey(player)) return false;
        held.put(player, new Hold(context));
        return true;
    }

    synchronized boolean release(int player, Object context) {
        Hold hold = held.remove(player);
        if (hold == null) return false;
        if (hold.used && Double.isFinite(hold.angle)) recenter.add(player);
        return !hold.used && hold.context == context;
    }

    synchronized void cancel(int player) {
        held.remove(player);
        recenter.remove(player);
    }

    synchronized boolean tracking(int player) {
        return held.containsKey(player) || recenter.contains(player);
    }

    /** Null passes the stick through. Zero still captures it while HOME is the modifier. */
    synchronized Integer rotate(int player, Object context, float x, float y) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return null;
        double radius = Math.hypot(x, y);
        if (radius < CENTER) recenter.remove(player);
        Hold hold = held.get(player);
        if (hold == null || hold.context == null || hold.context != context)
            return recenter.contains(player) ? 0 : null;

        if (radius < CENTER) {
            hold.angle = Double.NaN;
            hold.travel = 0;
            return 0;
        }
        double angle = Math.atan2(y, x); // positive angles turn clockwise, since +y is down
        if (!Double.isFinite(hold.angle)) {
            if (radius >= ENGAGE) hold.angle = angle;
            return 0;
        }
        double delta = Math.IEEEremainder(angle - hold.angle, 2 * Math.PI);
        hold.angle = angle;
        // A jump across the stick is a reposition, not a spin.
        if (Math.abs(delta) > 2 * Math.PI / 3) {
            hold.travel = 0;
            return 0;
        }
        hold.travel += delta;
        int steps = (int) (hold.travel / STEP + Math.copySign(1e-9, hold.travel));
        hold.travel -= steps * STEP;
        if (steps != 0) hold.used = true;
        return steps * 2;
    }
}
