package wiiuu.android;

/** Run without Android so CI exercises the same filter the native socket writer uses. */
public final class RemoteInputFilterTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        RemoteInputFilter filter = new RemoteInputFilter();
        check(filter.changedTouches("b A 0\ns 0 0 0\n").equals("b A 0\ns 0 0 0\n"),
                "Connecting must not synthesize a touch or move the host cursor");
        String down = "t second 0.3 0.4 1";
        check(filter.changedTouches("b A 0\n" + down).contains(down), "Touch down is delivered");
        check(filter.changedTouches("b A 1\n" + down).equals("b A 1\n"), "Button presses must not replay touch down");
        check(filter.changedTouches("s 0 0.5 -0.5\n" + down).equals("s 0 0.5 -0.5\n"), "Stick motion must not replay touch down");
        String move = "t second 0.6 0.7 2", up = "t second 0.6 0.7 0";
        check(filter.changedTouches(move).contains(move), "Touch move is delivered");
        check(filter.changedTouches(up).contains(up), "Touch up is delivered");
        check(filter.changedTouches("b A 0\n" + up).equals("b A 0\n"), "Button release must not replay touch up");
        check(filter.changedTouches("").isEmpty(), "Heartbeat cannot move cursor");
        check(filter.changedTouches(down).contains(down), "Another tap at the same position is delivered");
        check(filter.changedTouches(up).contains(up), "Short tap release is preserved");
        check(filter.changedTouches("t tv 0.6 0.7 0").contains("t tv"), "Screen mode is part of the touch event");
        check(new RemoteInputFilter().changedTouches(down).contains(down), "New connection has independent touch state");
        System.out.println("RemoteInputFilterTest passed");
    }
}
