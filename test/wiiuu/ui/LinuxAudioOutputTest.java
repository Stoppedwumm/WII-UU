package wiiuu.ui;

public final class LinuxAudioOutputTest {
    public static void main(String[] args) {
        var sinks = LinuxAudioOutput.parse("Sink #1\n\tName: hdmi\n\tDescription: HDMI output\n"
                + "Sink #2\n\tName: usb\n\tDescription: USB headset\nSink #3\n\tName: fallback\n");
        if (sinks.size() != 3 || !sinks.get(0).id().equals("hdmi")
                || !sinks.get(1).label().equals("USB headset") || !sinks.get(2).label().equals("fallback")
                || !LinuxAudioOutput.parse(null).isEmpty()) throw new AssertionError("sink parsing");
    }
}
