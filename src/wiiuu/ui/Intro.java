package wiiuu.ui;

import java.awt.Graphics2D;

/** A full-screen opening between the start-up animation and the menu. Any button skips it. */
interface Intro {
    void paint(Graphics2D g, int w, int h);

    boolean done();

    void skip();

    /** Slow and full of fine edges: draw it sharp and enlarge it softly, rather than small and fast. */
    default boolean cinematic() {
        return false;
    }
}
