package wiiuu.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

import wiiuu.core.Config;
import wiiuu.input.InputRouter;

/**
 * Full-window, controller-friendly login gate. No user's library, plugins, credentials or home
 * menu are initialized until a profile is explicitly selected. This screen is NOT a modal dialog.
 */
public final class UserSelectScreen extends JPanel implements InputRouter.MenuActions {
    /** Avatar colours, from the same family as the menu's console tiles. */
    private static final Color[] AVATARS = {new Color(0xE60012), new Color(0x5B4A9E), new Color(0x1E9E3E),
            new Color(0x0096C7), new Color(0xE8862A), new Color(0x7A66C8), new Color(0xC2417C), new Color(0x2F6FBF)};
    private static final int CARDS_PER_PAGE = 4;

    private final List<Config.Users.Profile> users;
    private final Consumer<String> onSelect;
    private final Runnable onQuit;
    private final List<Rectangle> cardBounds = new ArrayList<>();
    private Rectangle quitBounds = new Rectangle();
    private Rectangle previousPageBounds = new Rectangle();
    private Rectangle nextPageBounds = new Rectangle();
    private int selected;
    private boolean quitFocused;
    private boolean completed;

    /** Create an offscreen-testable screen; selection is committed only by its callback. */
    public UserSelectScreen(List<Config.Users.Profile> users, Consumer<String> onSelect, Runnable onQuit) {
        if (users.isEmpty()) throw new IllegalArgumentException("At least one profile is required");
        this.users = List.copyOf(users);
        this.onSelect = onSelect;
        this.onQuit = onQuit;
        setFocusable(true);
        setPreferredSize(new Dimension(1280, 720));

        bind("UP", () -> navigate(0, -1));
        bind("DOWN", () -> navigate(0, 1));
        bind("LEFT", () -> navigate(-1, 0));
        bind("RIGHT", () -> navigate(1, 0));
        bind("ENTER", this::activate);
        bind("SPACE", this::activate);
        bind("ESCAPE", this::back);

        addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (completed) return;
                if (previousPageBounds.contains(event.getPoint())) {
                    changePage(-1);
                    return;
                }
                if (nextPageBounds.contains(event.getPoint())) {
                    changePage(1);
                    return;
                }
                if (quitBounds.contains(event.getPoint())) {
                    quitFocused = true;
                    activate();
                    return;
                }
                int start = (selected / CARDS_PER_PAGE) * CARDS_PER_PAGE;
                for (int i = 0; i < cardBounds.size(); i++) {
                    if (cardBounds.get(i).contains(event.getPoint())) {
                        selected = start + i;
                        quitFocused = false;
                        activate();
                        return;
                    }
                }
            }
        });
        // Mouse and touchpad scrolling must reach users beyond the first four.
        addMouseWheelListener(event -> {
            if (event.getWheelRotation() != 0) changePage(event.getWheelRotation() > 0 ? 1 : -1);
        });
    }

    /**
     * Run the picker before constructing Main. The caller waits outside the Swing event thread.
     * The ordinary menu and first-boot intro cannot appear behind this screen.
     */
    public static String choose(Path home, InputRouter controller, boolean fullscreen)
            throws InterruptedException, InvocationTargetException {
        if (SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("The startup picker must run outside the Swing event thread");
        }
        CountDownLatch resolved = new CountDownLatch(1);
        AtomicReference<String> selectedId = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            MenuView.applyConfiguredTheme(new Config(home));   // the look of whoever played last
            JFrame window = new JFrame("WII-UU · Choose a user");
            Runnable quit = () -> {
                window.dispose();
                resolved.countDown();
            };
            UserSelectScreen picker = new UserSelectScreen(Config.Users.list(home), id -> {
                selectedId.set(id);
                window.dispose();
                resolved.countDown();
            }, quit);
            window.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            window.addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent event) { picker.back(); }
                @Override public void windowActivated(WindowEvent event) { picker.requestFocusInWindow(); }
            });
            window.setContentPane(picker);
            window.setMinimumSize(new Dimension(960, 540));
            window.setUndecorated(fullscreen);
            if (fullscreen) {
                if (window.getGraphicsConfiguration() != null)
                    window.setBounds(window.getGraphicsConfiguration().getBounds());
                window.setExtendedState(JFrame.MAXIMIZED_BOTH);
            } else {
                window.pack();
                window.setLocationRelativeTo(null);
            }
            controller.setMenu(picker);
            window.setVisible(true);
            picker.requestFocusInWindow();
        });
        resolved.await();
        controller.setMenu(null);
        return selectedId.get();
    }

    private void bind(String key, Runnable action) {
        String name = "select." + key;
        getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key), name);
        getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { action.run(); }
        });
    }

    @Override public void navigate(int dx, int dy) {
        if (completed) return;
        if (dy > 0) quitFocused = true;
        else if (dy < 0) quitFocused = false;
        if (dx != 0) {
            if (quitFocused) quitFocused = false;
            else selected = Math.floorMod(selected + Integer.signum(dx), users.size());
        }
        repaint();
    }

    @Override public void activate() {
        if (completed) return;
        completed = true;
        if (quitFocused) onQuit.run();
        else onSelect.accept(users.get(selected).id());
    }

    @Override public void back() {
        if (completed) return;
        completed = true;
        onQuit.run();
    }

    /** Move one full page; keep menu/controller navigation's per-user behavior unchanged. */
    private void changePage(int direction) {
        if (completed || direction == 0) return;
        int current = selected / CARDS_PER_PAGE;
        int target = Math.max(0, Math.min((users.size() - 1) / CARDS_PER_PAGE,
                current + Integer.signum(direction)));
        if (target != current) {
            selected = target * CARDS_PER_PAGE;
            quitFocused = false;
            repaint();
        }
    }

    @Override public void page(int delta) { changePage(delta); }
    @Override public void toggleGamepadInfo() { }
    @Override public void refresh() { }
    @Override public boolean pressed(int player, wiiuu.input.PadButton button, boolean down) {
        if (down && button == wiiuu.input.PadButton.HOME) {
            back();
            return true;
        }
        return false;
    }

    int selectedIndex() { return selected; }
    boolean quitFocused() { return quitFocused; }
    // Bounds reflect actual painted controls so headless UI tests exercise mouse hit-testing.
    Rectangle pageButtonBounds(int direction) {
        return new Rectangle(direction < 0 ? previousPageBounds : nextPageBounds);
    }
    Rectangle profileButtonBounds(int localIndex) {
        return new Rectangle(cardBounds.get(localIndex));
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            int w = getWidth(), h = getHeight();
            float u = Math.max(0.6f, Math.min(w / 1280f, h / 720f));
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            MenuView.paintBackdrop(g, w, h);

            // the menu's logo pill, then the question
            g.setFont(MenuView.font(Font.BOLD, 25 * u));
            FontMetrics logo = g.getFontMetrics();
            float logoW = logo.stringWidth("WII-UU"), pillH = 50 * u, pillW = logoW + 52 * u;
            RoundRectangle2D pill = new RoundRectangle2D.Float((w - pillW) / 2, 58 * u, pillW, pillH, pillH, pillH);
            MenuView.shadow(g, pill, Math.round(4 * u));
            g.setColor(MenuView.CARD);
            g.fill(pill);
            float logoY = 58 * u + pillH / 2 + (logo.getAscent() - logo.getDescent()) / 2f;
            g.setColor(MenuView.TEXT);
            g.drawString("WII-", (w - logoW) / 2, logoY);
            g.setColor(MenuView.ACCENT);
            g.drawString("UU", (w - logoW) / 2 + logo.stringWidth("WII-"), logoY);
            g.setFont(MenuView.font(Font.BOLD, 40 * u));
            center(g, "Who's playing?", w / 2f, 186 * u, MenuView.TEXT);
            g.setFont(MenuView.font(Font.PLAIN, 18 * u));
            center(g, "Choose a user to start WII-UU", w / 2f, 218 * u, MenuView.TEXT_DIM);

            int start = (selected / CARDS_PER_PAGE) * CARDS_PER_PAGE;
            int count = Math.min(CARDS_PER_PAGE, users.size() - start);
            int spacing = Math.round(26 * u), cardWidth = Math.round(216 * u), cardHeight = Math.round(236 * u);
            int startX = (w - count * cardWidth - (count - 1) * spacing) / 2;
            int top = Math.round(270 * u) + Math.round((h - 720 * u) / 2);
            cardBounds.clear();
            for (int i = 0; i < count; i++) {
                Rectangle tile = new Rectangle(startX + i * (cardWidth + spacing), top, cardWidth, cardHeight);
                cardBounds.add(tile);
                paintUser(g, users.get(start + i), tile, !quitFocused && start + i == selected, u);
            }

            previousPageBounds = new Rectangle();
            nextPageBounds = new Rectangle();
            if (users.size() > CARDS_PER_PAGE) {
                int page = selected / CARDS_PER_PAGE;
                int lastPage = (users.size() - 1) / CARDS_PER_PAGE;
                int navWidth = Math.round(120 * u), navHeight = Math.round(40 * u);
                int pageY = top + cardHeight + Math.round(24 * u);
                previousPageBounds = new Rectangle(w / 2 - Math.round(245 * u), pageY, navWidth, navHeight);
                nextPageBounds = new Rectangle(w / 2 + Math.round(125 * u), pageY, navWidth, navHeight);
                paintButton(g, previousPageBounds, "Previous", false, page > 0, u);
                paintButton(g, nextPageBounds, "Next", false, page < lastPage, u);
                g.setFont(MenuView.font(Font.PLAIN, 16 * u));
                center(g, "Page " + (page + 1) + " / " + (lastPage + 1),
                        w / 2f, pageY + navHeight / 2f + 6 * u, MenuView.TEXT_DIM);
            }
            int quitWidth = Math.round(190 * u), quitHeight = Math.round(48 * u);
            quitBounds = new Rectangle((w - quitWidth) / 2, h - Math.round(100 * u), quitWidth, quitHeight);
            paintButton(g, quitBounds, "1".equals(System.getenv("WIIUU_CONSOLE")) ? "Shut Down" : "Quit",
                    quitFocused, true, u);
            g.setFont(MenuView.font(Font.PLAIN, 14 * u));
            center(g, "D-pad / Stick: Move     A: Select     B: Back", w / 2f, h - 20 * u, MenuView.TEXT_DIM);
        } finally {
            g.dispose();
        }
    }

    /** One user, drawn like a tile of the menu: a white card, the menu's cursor around the chosen one. */
    private static void paintUser(Graphics2D g, Config.Users.Profile user, Rectangle r, boolean active, float u) {
        float arc = 26 * u;
        RoundRectangle2D card = new RoundRectangle2D.Float(r.x, r.y, r.width, r.height, arc, arc);
        MenuView.shadow(g, card, Math.round((active ? 9 : 5) * u));
        g.setColor(MenuView.CARD);
        g.fill(card);
        if (active) {
            float gap = 5 * u;
            g.setColor(MenuView.ACCENT);
            g.setStroke(new BasicStroke(4 * u));
            g.draw(new RoundRectangle2D.Float(r.x - gap, r.y - gap, r.width + 2 * gap, r.height + 2 * gap,
                    arc + 2 * gap, arc + 2 * gap));
        }
        float centerX = r.x + r.width / 2f, size = 104 * u, y = r.y + 30 * u;
        Color own = AVATARS[Math.floorMod(user.id().hashCode(), AVATARS.length)];
        g.setPaint(new GradientPaint(0, y, mix(own, Color.WHITE, 0.22f), 0, y + size, own));
        g.fill(new Ellipse2D.Float(centerX - size / 2, y, size, size));
        g.setFont(MenuView.font(Font.BOLD, 46 * u));
        FontMetrics fm = g.getFontMetrics();
        String initial = new String(Character.toChars(user.name().codePointAt(0))).toUpperCase(java.util.Locale.ROOT);
        center(g, initial, centerX, y + size / 2 + (fm.getAscent() - fm.getDescent()) / 2f, Color.WHITE);
        g.setFont(MenuView.font(Font.BOLD, 20 * u));
        center(g, shorten(g, user.name(), Math.round(r.width - 28 * u)), centerX, r.y + 172 * u, MenuView.TEXT);
        if (active) {
            g.setFont(MenuView.font(Font.BOLD, 15 * u));
            center(g, "Press A to start", centerX, r.y + 203 * u, MenuView.ACCENT);
        }
    }

    private static void paintButton(Graphics2D g, Rectangle r, String label, boolean focused, boolean enabled, float u) {
        RoundRectangle2D pill = new RoundRectangle2D.Float(r.x, r.y, r.width, r.height, r.height, r.height);
        if (enabled) MenuView.shadow(g, pill, Math.round(3 * u));
        g.setColor(focused ? MenuView.ACCENT : enabled ? MenuView.CARD : MenuView.button());
        g.fill(pill);
        g.setFont(MenuView.font(Font.BOLD, 17 * u));
        FontMetrics fm = g.getFontMetrics();
        center(g, label, r.x + r.width / 2f, r.y + r.height / 2f + (fm.getAscent() - fm.getDescent()) / 2f,
                focused ? Color.WHITE : enabled ? MenuView.TEXT : MenuView.TEXT_DIM);
    }

    private static Color mix(Color a, Color b, float t) {
        return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private static void center(Graphics2D g, String text, float x, float baseline, Color color) {
        g.setColor(color);
        g.drawString(text, x - g.getFontMetrics().stringWidth(text) / 2f, baseline);
    }

    private static String shorten(Graphics2D g, String text, int width) {
        if (g.getFontMetrics().stringWidth(text) <= width) return text;
        while (!text.isEmpty() && g.getFontMetrics().stringWidth(text + "…") > width)
            text = text.substring(0, text.length() - 1);
        return text + "…";
    }
}
