package wiiuu.android;

/** Controller snapshots repeat held state; touchscreen records are events and must not repeat. */
final class RemoteInputFilter {
    private String lastTouch = "";

    String changedTouches(String snapshot) {
        StringBuilder result = new StringBuilder();
        for (String line : snapshot.split("\n")) {
            if (line.isEmpty()) continue;
            if (line.startsWith("t ")) {
                if (line.equals(lastTouch)) continue;
                lastTouch = line;
            }
            result.append(line).append('\n');
        }
        return result.toString();
    }
}
