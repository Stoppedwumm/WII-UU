package wiiuu.ui;

/** One gesture, one action. All calls are on the Swing event thread. */
final class RefreshHold {
    static final long HOLD_MS = 1000;
    private String source;
    private long started;
    private boolean fired;
    boolean begin(String source, long now) {
        if (this.source != null) return false;
        this.source = source;
        started = now;
        fired = false;
        return true;
    }
    boolean is(String source) { return source.equals(this.source); }
    boolean active() { return source != null; }
    boolean tick(long now) {
        if (source == null || fired || now - started < HOLD_MS) return false;
        fired = true;
        return true;
    }
    boolean release(String source) {
        if (!is(source)) return false;
        boolean shortPress = !fired;
        cancel();
        return shortPress;
    }
    void cancel() { source = null; fired = false; }
}
