package wiiuu.ui;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;

import javax.swing.JComponent;
import javax.swing.JWindow;
import javax.swing.Timer;

/** A non-focusable TV volume display, also visible while the launcher is minimized. */
public final class VolumeOverlay {
    private static final long VISIBLE_MS = 1400, FADE_MS = 220;
    private JWindow window;
    private GraphicsConfiguration display;
    private Card card;
    private long shownAt;
    private Integer volume;
    private final Timer timer = new Timer(25, event -> tick());

    public void show(Window tv, Integer percent) {
        if (tv == null || !tv.isDisplayable()) return;
        GraphicsConfiguration target = tv.getGraphicsConfiguration();
        if (window == null || target != display) {
            if (window != null) window.dispose();
            display = target;
            window = new JWindow(display); // independent of the launcher window's visibility
            window.setFocusableWindowState(false);
            window.setAutoRequestFocus(false);
            window.setAlwaysOnTop(true);
            boolean translucent = display.getDevice().isWindowTranslucencySupported(
                    GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
            window.setBackground(translucent ? new Color(0, 0, 0, 0) : new Color(24, 28, 36));
            card = new Card(translucent);
            window.setContentPane(card);
            window.pack();
        }
        Rectangle bounds = display.getBounds();
        int margin = Math.max(16, bounds.height / 26);
        window.setLocation(bounds.x + bounds.width - window.getWidth() - margin, bounds.y + margin);
        volume = percent;
        shownAt = System.currentTimeMillis();
        card.repaint();
        window.setVisible(true);
        timer.restart();
    }

    private void tick() {
        if (System.currentTimeMillis() - shownAt >= VISIBLE_MS + FADE_MS) {
            timer.stop();
            window.setVisible(false);
        } else card.repaint();
    }

    private final class Card extends JComponent {
        private final boolean translucent;

        Card(boolean translucent) {
            this.translucent = translucent;
            setPreferredSize(new Dimension(292, 70));
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (translucent) {
                long fadingFor = Math.max(0, System.currentTimeMillis() - shownAt - VISIBLE_MS);
                float alpha = Math.max(0, 1f - (float) fadingFor / FADE_MS);
                g.setComposite(java.awt.AlphaComposite.SrcOver.derive(alpha));
            }
            g.setColor(new Color(24, 28, 36));
            if (translucent) g.fillRoundRect(0, 0, getWidth(), getHeight(), 20, 20);
            else g.fillRect(0, 0, getWidth(), getHeight());
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.setColor(Color.WHITE);
            if (volume == null) {
                g.drawString("System volume unavailable", 18, 41);
            } else {
                g.drawString("Volume", 18, 29);
                String value = volume + "%";
                g.drawString(value, getWidth() - 18 - g.getFontMetrics().stringWidth(value), 29);
                int track = getWidth() - 36;
                g.setColor(new Color(79, 87, 100));
                g.fillRoundRect(18, 43, track, 9, 9, 9);
                g.setColor(new Color(95, 205, 248));
                g.fillRoundRect(18, 43, Math.round(track * volume / 100f), 9, 9, 9);
            }
            g.dispose();
        }
    }
}
