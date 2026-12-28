package wiiuu.ui;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.Random;

import wiiuu.core.Config;

/**
 * The opening of WII-UU 3.0.0, played once after installing it or updating to it. Like the start of
 * a film: Claude's mark fades in on black and out again, the WII-UU logo drifts together out of the
 * dark while a light passes over it, and a title card closes it. Any button skips it.
 *
 * <p>The glow and the flare are small pictures made once and stretched, so a frame is a black
 * rectangle, two pictures and a few outlines.
 */
final class ReturnIntro implements Intro {
    /** The version whose installation plays it. */
    static final String RELEASE = "3.0.0";
    static final String SEEN = Config.GRAPHIC_REVOLUTION;
    static final String SUBTITLE = "claude is back";

    // the scenes, in seconds
    static final double MARK_IN = 0.7, MARK_OUT = 3.9, LOGO_IN = 5.0, HIT = 7.4, LOGO_OUT = 9.6, CARD_IN = 10.6,
            CARD_OUT = 14.6, LENGTH = 15.4;

    private static final Color CLAY = new Color(0xD97757), PAPER = new Color(0xF5F4EE);

    /** Claude's mark, as an SVG path in a 24 x 24 box (from Simple Icons, CC0). */
    private static final String MARK = "m4.7144 15.9555 4.7174-2.6471.079-.2307-.079-.1275h-.2307l-.7893-.0486-2.6956-.0729"
            + "-2.3375-.0971-2.2646-.1214-.5707-.1215-.5343-.7042.0546-.3522.4797-.3218.686.0608 1.5179.1032 2.2767"
            + ".1578 1.6514.0972 2.4468.255h.3886l.0546-.1579-.1336-.0971-.1032-.0972L6.973 9.8356l-2.55-1.6879-1.3"
            + "356-.9714-.7225-.4918-.3643-.4614-.1578-1.0078.6557-.7225.8803.0607.2246.0607.8925.686 1.9064 1.4754"
            + " 2.4893 1.8336.3643.3035.1457-.1032.0182-.0728-.164-.2733-1.3539-2.4467-1.445-2.4893-.6435-1.032-.17"
            + "-.6194c-.0607-.255-.1032-.4674-.1032-.7285L6.287.1335 6.6997 0l.9957.1336.419.3642.6192 1.4147 1.001"
            + "8 2.2282 1.5543 3.0296.4553.8985.2429.8318.091.255h.1579v-.1457l.1275-1.706.2368-2.0947.2307-2.6957."
            + "0789-.7589.3764-.9107.7468-.4918.5828.2793.4797.686-.0668.4433-.2853 1.8517-.5586 2.9021-.3643 1.942"
            + "9h.2125l.2429-.2429.9835-1.3053 1.6514-2.0643.7286-.8196.85-.9046.5464-.4311h1.0321l.759 1.1293-.34 "
            + "1.1657-1.0625 1.3478-.8804 1.1414-1.2628 1.7-.7893 1.36.0729.1093.1882-.0183 2.8535-.607 1.5421-.279"
            + "4 1.8396-.3157.8318.3886.091.3946-.3278.8075-1.967.4857-2.3072.4614-3.4364.8136-.0425.0304.0486.0607"
            + " 1.5482.1457.6618.0364h1.621l3.0175.2247.7892.522.4736.6376-.079.4857-1.2142.6193-1.6393-.3886-3.825"
            + "-.9107-1.3113-.3279h-.1822v.1093l1.0929 1.0686 2.0035 1.8092 2.5075 2.3314.1275.5768-.3218.4554-.34-"
            + ".0486-2.2039-1.6575-.85-.7468-1.9246-1.621h-.1275v.17l.4432.6496 2.3436 3.5214.1214 1.0807-.17.3521-"
            + ".6071.2125-.6679-.1214-1.3721-1.9246L14.38 17.959l-1.1414-1.9428-.1397.079-.674 7.2552-.3156.3703-.7"
            + "286.2793-.6071-.4614-.3218-.7468.3218-1.4753.3886-1.9246.3157-1.53.2853-1.9004.17-.6314-.0121-.0425-"
            + ".1397.0182-1.4328 1.9672-2.1796 2.9446-1.7243 1.8456-.4128.164-.7164-.3704.0667-.6618.4008-.5889 2.3"
            + "86-3.0357 1.4389-1.882.929-1.0868-.0062-.1579h-.0546l-6.3385 4.1164-1.1293.1457-.4857-.4554.0608-.74"
            + "67.2307-.2429 1.9064-1.3114Z";
    private static final Shape MARK_SHAPE = svg(MARK);

    private final long started = System.nanoTime();
    private final BufferedImage warm = glow(CLAY), cool = glow(MenuView.ACCENT), flare = flare(MenuView.ACCENT);
    private BufferedImage lit;
    private boolean skipped;

    /** Whether this start should open with it: 3.0.0 (or one of its betas), and not seen before. */
    static boolean due(String version, Config config) {
        return (version.equals(RELEASE) || version.startsWith(RELEASE + "-") || version.startsWith(RELEASE + "+")) && !config.getBool(SEEN, false);
    }

    @Override
    public boolean done() {
        return skipped || seconds() >= LENGTH;
    }

    @Override
    public void skip() {
        skipped = true;
    }

    @Override
    public boolean cinematic() {
        return true;
    }

    private double seconds() {
        return (System.nanoTime() - started) / 1e9;
    }

    // ---- painting ---------------------------------------------------------------------------------

    @Override
    public void paint(Graphics2D g, int w, int h) {
        paint(g, w, h, seconds());
    }

    /** The frame at {@code t} seconds. */
    void paint(Graphics2D g0, int w, int h, double t) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, w, h);
        if (t < LOGO_IN) paintMark(g, w, h, t);
        else if (t < CARD_IN) paintLogo(g, w, h, t);
        else paintCard(g, w, h, t);
        g.setComposite(AlphaComposite.SrcOver);
        g.setColor(Color.BLACK);
        int bar = (int) Math.round(h * 0.1);
        g.fillRect(0, 0, w, bar);
        g.fillRect(0, h - bar, w, bar);
        // out of the menu's own background at the start, and back into it at the end
        double menu = Math.max(1 - ramp(t, 0, 0.6), ramp(t, CARD_OUT, LENGTH));
        if (menu > 0) {
            alpha(g, menu);
            MenuView.paintBackdrop(g, w, h);
        }
        g.dispose();
    }

    private void paintMark(Graphics2D g, int w, int h, double t) {
        double show = ramp(t, MARK_IN, MARK_IN + 1.5) * (1 - ramp(t, MARK_OUT, LOGO_IN - 0.1));
        if (show <= 0) return;
        double into = t - MARK_IN;
        light(g, w, h, warm, w / 2.0, h / 2.0, h * (1.25 + 0.05 * into), show * 0.5);
        double size = h * (0.25 + 0.008 * into);
        AffineTransform at = AffineTransform.getTranslateInstance(w / 2.0, h / 2.0);
        at.rotate(Math.toRadians(-14 + 14 * easeOut(into / 3.4)));
        at.scale(size / 24, size / 24);
        at.translate(-12, -12);
        alpha(g, show);
        g.setColor(CLAY);
        g.fill(at.createTransformedShape(MARK_SHAPE));
    }

    private void paintLogo(Graphics2D g, int w, int h, double t) {
        double into = t - LOGO_IN, leave = 1 - ramp(t, LOGO_OUT, CARD_IN - 0.2);
        double hit = t < HIT ? 0 : Math.exp(-(t - HIT) * 1.7);
        double cy = h * 0.5;
        light(g, w, h, cool, w / 2.0, cy, h * (1.5 + 0.06 * into), leave * Math.min(1, 0.4 * ramp(t, LOGO_IN, HIT) + 0.6 * hit));
        dust(g, w, h, into, leave * ramp(t, LOGO_IN, LOGO_IN + 1.5));

        // the letters drift together and meet on the hit, then the whole logo keeps coming closer
        double size = h * 0.24 * (1 + 0.012 * into + 0.05 * hit);
        double spread = size * (0.03 + 0.34 * (1 - easeOut(into / (HIT - LOGO_IN))));
        double sweep = -0.25 + 1.5 * ramp(t, LOGO_IN + 0.5, HIT + 0.9);
        letters(g, "WII-UU", 4, w / 2.0, cy, size, spread, i -> leave * ramp(t, LOGO_IN + 0.15 * i, LOGO_IN + 1.3 + 0.15 * i), sweep, w);

        // the light passing by, brightest on the hit
        double streak = leave * Math.min(1, 0.35 * ramp(t, LOGO_IN + 0.5, HIT) + hit);
        if (streak > 0) {
            alpha(g, streak);
            double fw = w * (0.8 + 0.5 * hit), fh = h * 0.05 * (0.6 + hit);
            draw(g, flare, sweep * w - fw / 2, cy - fh / 2, fw, fh);
        }
        if (hit > 0.02) {
            alpha(g, hit * 0.55);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
        }
    }

    private void paintCard(Graphics2D g, int w, int h, double t) {
        double into = t - CARD_IN, show = ramp(t, CARD_IN, CARD_IN + 0.9);
        light(g, w, h, warm, w / 2.0, h * 0.56, h * 1.3, 0.3 * ramp(t, CARD_IN + 0.9, CARD_IN + 2.4));
        letters(g, "WII-UU 3.0", 4, w / 2.0, h * 0.46, h * 0.15 * (1 + 0.006 * into), h * 0.006, i -> show, -1, w);
        double line = easeOut((into - 0.6) / 1.1), lw = w * 0.2 * line;
        if (line > 0) {
            alpha(g, 0.8);
            g.setColor(CLAY);
            g.fill(new Rectangle2D.Double(w / 2.0 - lw / 2, h * 0.565, lw, Math.max(1, h / 540.0)));
        }
        double sub = ramp(t, CARD_IN + 1.1, CARD_IN + 2.2);
        letters(g, SUBTITLE, -1, w / 2.0, h * 0.63, h * 0.05, h * (0.012 + 0.006 * (1 - sub)), i -> sub, -1, w);
    }

    private interface Fade { double at(int letter); }

    /**
     * Spaced letters around ({@code cx}, {@code cy}), as outlines so they move smoothly; from letter
     * {@code blue} two are in the accent colour (-1: none). A band of light lies at {@code sweep} of the width.
     */
    private static void letters(Graphics2D g, String text, int blue, double cx, double cy, double size, double spacing,
                                Fade fade, double sweep, int w) {
        Font font = MenuView.font(blue < 0 ? Font.PLAIN : Font.BOLD, 100);
        GlyphVector v = font.createGlyphVector(g.getFontRenderContext(), text);
        double k = size / 100, advance = v.getGlyphPosition(text.length()).getX() * k + spacing * (text.length() - 1);
        double cap = font.createGlyphVector(g.getFontRenderContext(), blue < 0 ? "x" : "U").getVisualBounds().getHeight() * k;
        for (int i = 0; i < text.length(); i++) {
            double a = fade.at(i);
            if (a <= 0) continue;
            AffineTransform at = AffineTransform.getTranslateInstance(cx - advance / 2 + spacing * i, cy + cap / 2);
            at.scale(k, k);
            Color c = blue >= 0 && i >= blue && i < blue + 2 ? MenuView.ACCENT : PAPER;
            alpha(g, a);
            if (sweep > -0.2 && sweep < 1.2) {
                float x = (float) (sweep * w), band = w * 0.11f;
                Color edge = mix(c, Color.BLACK, 0.3);
                g.setPaint(new LinearGradientPaint(x - band, 0, x + band, band * 0.5f, new float[]{0, 0.5f, 1},
                        new Color[]{c, Color.WHITE, edge}));
            } else {
                g.setColor(c);
            }
            g.fill(at.createTransformedShape(v.getGlyphOutline(i)));
        }
    }

    /** Specks of dust drifting through the light. */
    private static void dust(Graphics2D g, int w, int h, double t, double show) {
        Random r = new Random(5);
        g.setColor(PAPER);
        for (int i = 0; i < 46; i++) {
            double depth = r.nextDouble(), x = r.nextDouble() + t * (0.004 + 0.02 * depth), y = r.nextDouble() - t * 0.012 * depth;
            double d = h * (0.0015 + 0.0035 * depth), twinkle = 0.5 + 0.5 * Math.sin(t * (0.8 + depth) + i);
            double a = show * twinkle * (0.12 + 0.3 * depth);
            if (a < 0.01) continue;
            alpha(g, a);
            g.fill(new Ellipse2D.Double((x % 1) * w, ((y % 1) + 1) % 1 * h, d, d));
        }
    }

    /** The black behind a scene with a soft light on it: drawn at a quarter of the size, which a glow doesn't show. */
    private void light(Graphics2D g, int width, int height, BufferedImage img, double cx, double cy, double size, double a) {
        if (a <= 0) return;
        int w = (width + 3) / 4, h = (height + 3) / 4;
        if (lit == null || lit.getWidth() != w || lit.getHeight() != h) lit = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D b = lit.createGraphics();
        b.setColor(Color.BLACK);
        b.fillRect(0, 0, w, h);
        b.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        alpha(b, a);
        draw(b, img, (cx - size * 0.8) / 4, (cy - size / 2) / 4, size * 1.6 / 4, size / 4);
        b.dispose();
        g.setComposite(AlphaComposite.SrcOver);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(lit, 0, 0, w * 4, h * 4, null);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    }

    private static void draw(Graphics2D g, BufferedImage img, double x, double y, double w, double h) {
        AffineTransform at = AffineTransform.getTranslateInstance(x, y);
        at.scale(w / img.getWidth(), h / img.getHeight());
        g.drawImage(img, at, null);
    }

    private static BufferedImage glow(Color c) {
        int n = 256;
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setPaint(new RadialGradientPaint(n / 2f, n / 2f, n / 2f, new float[]{0, 0.35f, 0.7f, 1},
                new Color[]{clear(c, 150), clear(c, 62), clear(c, 14), clear(c, 0)}));
        g.fillRect(0, 0, n, n);
        g.dispose();
        return img;
    }

    /** A thin horizontal streak: white in the middle, fading into the colour. */
    private static BufferedImage flare(Color c) {
        int w = 512, h = 33;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double dx = Math.abs(x - w / 2.0) / (w / 2.0), dy = Math.abs(y - h / 2) / (h / 2.0);
                double a = Math.pow(1 - dx, 2.2) * Math.exp(-dy * dy * (14 + 60 * dx)) * (1 - dy);
                Color m = mix(c, Color.WHITE, Math.max(0, 1 - dx * 2.5));
                img.setRGB(x, y, clear(m, (int) Math.round(255 * Math.max(0, Math.min(1, a)))).getRGB());
            }
        }
        return img;
    }

    private static Color clear(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha);
    }

    private static Color mix(Color a, Color b, double k) {
        return new Color((int) (a.getRed() + (b.getRed() - a.getRed()) * k), (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * k),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * k));
    }

    private static void alpha(Graphics2D g, double a) {
        g.setComposite(AlphaComposite.SrcOver.derive((float) Math.max(0, Math.min(1, a))));
    }

    /** 0 before {@code from}, 1 after {@code to}, and a soft start and stop in between. */
    private static double ramp(double t, double from, double to) {
        double p = Math.max(0, Math.min(1, (t - from) / (to - from)));
        return p * p * (3 - 2 * p);
    }

    private static double easeOut(double p) {
        return 1 - Math.pow(1 - Math.max(0, Math.min(1, p)), 3);
    }

    /** The one path Claude's mark needs: m, l, h, v, c and z, relative or absolute. */
    private static Shape svg(String d) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[a-zA-Z]|-?(?:\\d+\\.?\\d*|\\.\\d+)").matcher(d);
        java.util.List<String> parts = new java.util.ArrayList<>();
        while (m.find()) parts.add(m.group());
        Path2D.Double path = new Path2D.Double();
        double x = 0, y = 0;
        char op = 'm';
        for (int i = 0; i < parts.size(); ) {
            if (Character.isLetter(parts.get(i).charAt(0))) op = parts.get(i++).charAt(0);
            boolean rel = Character.isLowerCase(op);
            double ox = rel ? x : 0, oy = rel ? y : 0;
            switch (Character.toLowerCase(op)) {
                case 'm', 'l' -> {
                    x = ox + Double.parseDouble(parts.get(i++));
                    y = oy + Double.parseDouble(parts.get(i++));
                    if (Character.toLowerCase(op) == 'm') path.moveTo(x, y);
                    else path.lineTo(x, y);
                    if (op == 'm') op = 'l';                       // more points after a move are lines
                    if (op == 'M') op = 'L';
                }
                case 'h' -> path.lineTo(x = ox + Double.parseDouble(parts.get(i++)), y);
                case 'v' -> path.lineTo(x, y = oy + Double.parseDouble(parts.get(i++)));
                case 'c' -> {
                    double[] p = new double[6];
                    for (int k = 0; k < 6; k++) p[k] = (k % 2 == 0 ? ox : oy) + Double.parseDouble(parts.get(i++));
                    path.curveTo(p[0], p[1], p[2], p[3], x = p[4], y = p[5]);
                }
                case 'z' -> {
                    path.closePath();
                    x = path.getCurrentPoint().getX();
                    y = path.getCurrentPoint().getY();
                }
                default -> throw new IllegalArgumentException("path command " + op);
            }
        }
        return path;
    }

    // ---- the score --------------------------------------------------------------------------------

    /**
     * Its music: soft bells and a warm chord for Claude's mark, a rising drone into a deep hit when
     * the letters meet, and a last open chord under the title card.
     */
    static short[] score() {
        float rate = MenuAudio.RATE;
        float[] mix = new float[(int) (rate * LENGTH)];
        double[] chord = {146.83, 220.00, 293.66, 369.99};                              // D major
        for (double f : chord) pad(mix, MARK_IN, LOGO_IN - MARK_IN + 0.4, f, 0.045, 1.4, 1.6);
        double[] bells = {587.33, 739.99, 880.00, 1174.66};
        for (int i = 0; i < bells.length; i++) bell(mix, MARK_IN + 0.5 + 0.32 * i, bells[i], 0.07);
        for (double f : new double[]{73.42, 110.00, 146.83, 174.61}) pad(mix, LOGO_IN, HIT - LOGO_IN + 0.1, f, 0.06, HIT - LOGO_IN - 0.2, 0.1);
        // air rushing in towards the hit
        Random noise = new Random(9);
        double low = 0;
        for (int n = (int) (LOGO_IN * rate); n < HIT * rate; n++) {
            double p = (n / rate - LOGO_IN) / (HIT - LOGO_IN);
            low += (noise.nextDouble() * 2 - 1 - low) * (0.02 + 0.3 * p * p);
            mix[n] += (float) (low * 0.16 * p * p * p);
        }
        // the hit: a falling thump with a long tail
        double phase = 0;
        for (int n = (int) (HIT * rate); n < mix.length; n++) {
            double t = n / rate - HIT;
            phase += 2 * Math.PI * (36 + 60 * Math.exp(-t * 14)) / rate;
            mix[n] += (float) (Math.sin(phase) * 0.6 * Math.exp(-t * 1.6) * Math.min(1, t / 0.003));
        }
        for (double f : new double[]{98.00, 146.83, 246.94, 293.66}) pad(mix, HIT, CARD_IN - HIT, f, 0.06, 0.03, 2.4);
        for (double f : chord) pad(mix, CARD_IN, LENGTH - CARD_IN, f, 0.05, 0.8, 2.4);
        double[] last = {880.00, 739.99, 1174.66};
        for (int i = 0; i < last.length; i++) bell(mix, CARD_IN + 1.1 + 0.36 * i, last[i], 0.08);
        short[] pcm = new short[mix.length];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (Math.tanh(mix[i]) * 0.9 * Short.MAX_VALUE);
        return pcm;
    }

    private static void pad(float[] mix, double at, double length, double f, double volume, double in, double out) {
        float rate = MenuAudio.RATE;
        int start = (int) (at * rate);
        for (int n = 0; n < length * rate && start + n < mix.length; n++) {
            double t = n / rate, env = ramp(t, 0, in) * (1 - ramp(t, length - out, length));
            double s = Math.sin(2 * Math.PI * f * t + 0.5 * Math.sin(2 * Math.PI * 0.7 * t)) + 0.6 * Math.sin(2 * Math.PI * f * 1.003 * t)
                    + 0.25 * Math.sin(2 * Math.PI * 2 * f * t);
            mix[start + n] += (float) (s * env * volume);
        }
    }

    private static void bell(float[] mix, double at, double f, double volume) {
        float rate = MenuAudio.RATE;
        int start = (int) (at * rate);
        for (int n = 0; start + n < mix.length; n++) {
            double t = n / rate, env = Math.min(1, t / 0.005) * Math.exp(-t * 1.9);
            if (t > 4) break;
            mix[start + n] += (float) ((Math.sin(2 * Math.PI * f * t) + 0.3 * Math.exp(-t * 6) * Math.sin(2 * Math.PI * f * 2.76 * t)) * env * volume);
        }
    }
}
