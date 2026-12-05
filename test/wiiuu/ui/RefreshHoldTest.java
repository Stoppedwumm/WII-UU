package wiiuu.ui;
public final class RefreshHoldTest {
    public static void main(String[] args) {
        RefreshHold h = new RefreshHold();
        check(h.begin("mouse", 0));
        check(!h.tick(999));
        check(h.release("mouse"));
        check(h.begin("pad", 1000));
        check(!h.begin("pad", 1200));
        check(h.tick(2000));
        check(!h.tick(3000));
        check(!h.release("pad"));
        check(h.begin("key", 4000));
        check(!h.release("mouse"));
        h.cancel();
        check(!h.tick(6000));
        check(!h.release("key"));
    }
    private static void check(boolean ok) { if (!ok) throw new AssertionError("refresh hold"); }
}
