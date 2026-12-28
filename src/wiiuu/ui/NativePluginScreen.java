package wiiuu.ui;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.imageio.*;
import javax.imageio.stream.ImageInputStream;
import javax.swing.SwingUtilities;
import javax.swing.JOptionPane;
import wiiuu.core.Config;
import wiiuu.core.NativePluginSession;
import wiiuu.core.PluginStore;

/** Native TV/GamePad panels: all layout, input and painting stays in WII-UU's Java UI. */
final class NativePluginScreen implements AutoCloseable {
    private record Action(int entry, NativePluginSession.Button button) {}
    private record Hit(Rectangle2D rectangle, int focus) {}
    private NativePluginSession session;
    private NativePluginSession.View model;
    private final Runnable repaint, exit;
    private final Consumer<String> builtInAction;
    private final Consumer<String> builtInFocus;
    private final List<Action> actions = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private final Map<String, BufferedImage> images = new LinkedHashMap<>();
    private final Set<String> requested = new HashSet<>();
    private final ExecutorService loader = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "native-plugin-images"); thread.setDaemon(true); return thread;
    });
    private boolean closed;
    private String error;
    private String details = "";
    private int detailPages = 1;
    private long artworkEpoch;
    private int focus, page, columns = 3, perPage = 6;

    NativePluginScreen(String title, Runnable repaint, Runnable exit) {
        this(title, repaint, exit, null, null);
    }

    NativePluginScreen(String title, Runnable repaint, Runnable exit, Consumer<String> builtInAction,
                       Consumer<String> builtInFocus) {
        this.repaint = repaint; this.exit = exit;
        this.builtInAction = builtInAction;
        this.builtInFocus = builtInFocus;
        model = new NativePluginSession.View("v0", title, true, "Loading plugin...", List.of());
        rebuild();
    }
    void start(Config config, PluginStore.Entry entry) {
        session = NativePluginSession.open(config, entry,
                view -> SwingUtilities.invokeLater(() -> { if (!closed) accept(view); }),
                message -> SwingUtilities.invokeLater(() -> { if (!closed) { error = message; repaint.run(); } }),
                () -> SwingUtilities.invokeLater(() -> { if (!closed) exit.run(); }));
    }
    // Package-visible so the UI fixture can render protocol models without starting an external host.
    void accept(NativePluginSession.View view) {
        String selected = focus >= 0 && focus < actions.size() && actions.get(focus).button() != null ? actions.get(focus).button().id() : null;
        boolean newView = !model.id().equals(view.id()) || model.entries().isEmpty() && !view.entries().isEmpty();
        model = view; error = null; details = ""; rebuild();
        if (newView) { page = 0; focus = firstOnPage(); }
        else if (selected != null) for (int i = 0; i < actions.size(); i++)
            if (actions.get(i).button() != null && selected.equals(actions.get(i).button().id())) { focus = i; break; }
        focus = Math.max(0, Math.min(focus, actions.size() - 1));
        page = Math.max(0, Math.min(page, pages() - 1));
        notifyFocus();
        repaint.run();
    }

    void showDetails(String title, String text) {
        accept(new NativePluginSession.View("details", title, true, "", List.of()));
        details = text;
        repaint.run();
    }

    private void notifyFocus() {
        if (builtInFocus == null) return;
        var button = focus >= 0 && focus < actions.size() ? actions.get(focus).button() : null;
        builtInFocus.accept(button == null ? "" : button.id());
    }
    private void rebuild() {
        hits.clear(); actions.clear();
        if (model.closeButton()) actions.add(new Action(-1, null));
        for (int i = 0; i < model.entries().size(); i++) {
            var entry = model.entries().get(i);
            if (entry.textField() != null) actions.add(new Action(i, null));
            for (var button : entry.buttons()) actions.add(new Action(i, button));
        }
    }
    private int pages() { return Math.max(1, (model.entries().size() + perPage - 1) / perPage); }
    private int firstOnPage() {
        for (int i = 0; i < actions.size(); i++) if (actions.get(i).entry() >= page * perPage && actions.get(i).entry() < (page + 1) * perPage) return i;
        return 0;
    }
    void navigate(int dx, int dy) {
        if (!details.isEmpty()) { page(dy != 0 ? dy : dx); return; }
        if (actions.isEmpty()) return;
        if (dx != 0) focus = Math.max(0, Math.min(actions.size() - 1, focus + Integer.signum(dx)));
        else if (dy != 0) {
            Action selected = actions.get(focus);
            if (selected.entry() < 0 && dy < 0) return;
            int target = selected.entry() < 0 ? 0 : selected.entry() + Integer.signum(dy) * columns;
            if (target < 0 && model.closeButton()) focus = 0;
            else {
                for (int entry = target; entry >= 0 && entry < model.entries().size(); entry += Integer.signum(dy)) {
                    boolean found = false;
                    for (int i = 0; i < actions.size(); i++) if (actions.get(i).entry() == entry) { focus = i; found = true; break; }
                    if (found) break;
                }
            }
        }
        if (actions.get(focus).entry() >= 0) page = actions.get(focus).entry() / perPage;
        notifyFocus();
        repaint.run();
    }
    void activate() {
        if (actions.isEmpty()) return;
        Action selected = actions.get(focus);
        if (selected.entry() < 0) exit.run();
        else if (selected.button() == null) {
            var field = model.entries().get(selected.entry()).textField();
            if (field != null) {
                String value = (String) JOptionPane.showInputDialog(null, "Enter " + model.entries().get(selected.entry()).title(),
                        model.entries().get(selected.entry()).title(), JOptionPane.PLAIN_MESSAGE,
                        null, null, field.value());
                if (value != null && value.length() <= 256 && session != null) session.submitText(field.id(), value);
            }
        } else if (!selected.button().busy()) {
            if (builtInAction != null) builtInAction.accept(selected.button().id());
            else if (session != null) session.activate(selected.button().id());
        }
    }
    void page(int delta) {
        page = Math.max(0, Math.min((details.isEmpty() ? pages() : detailPages) - 1, page + Integer.signum(delta)));
        hits.clear();
        focus = firstOnPage();
        notifyFocus();
        repaint.run();
    }
    void click(int x, int y) {
        for (Hit hit : hits) if (hit.rectangle().contains(x, y)) { focus = hit.focus(); notifyFocus(); activate(); return; }
    }
    void paint(Graphics2D g, int width, int height) {
        MenuView.paintBackdrop(g, width, height);
        float unit = Math.max(1, Math.min(width / 1000f, height / 650f));
        float margin = 28 * unit, top = 90 * unit, bottom = 68 * unit, gap = 18 * unit;
        g.setColor(MenuView.TEXT); g.setFont(MenuView.font(Font.BOLD, 28 * unit));
        g.drawString(ellipsize(g, model.title(), width - margin * 2 - 110 * unit), margin, 46 * unit);
        g.setFont(MenuView.font(Font.PLAIN, 13 * unit)); g.setColor(MenuView.TEXT_DIM);
        g.drawString("WII-UU Apps", margin, 69 * unit);
        hits.clear();
        if (model.closeButton()) {
            Rectangle2D close = new Rectangle2D.Float(width - margin - 90 * unit, 22 * unit, 90 * unit, 42 * unit);
            button(g, close, "Close", focus == 0, false, true, unit); hits.add(new Hit(close, 0));
        }
        if (!details.isEmpty()) {
            paintDetails(g, width, height, margin, top, unit);
            return;
        }
        columns = width >= 1000 ? 3 : width >= 650 ? 2 : 1;
        int rows = height >= 650 ? 2 : 1;
        int previousPageSize = perPage;
        perPage = columns * rows;
        if (previousPageSize != perPage && !actions.isEmpty() && actions.get(focus).entry() >= 0) page = actions.get(focus).entry() / perPage;
        page = Math.min(page, pages() - 1);
        float cw = (width - margin * 2 - gap * (columns - 1)) / columns;
        float ch = (height - top - bottom - gap * (rows - 1)) / rows;
        // the picture takes what the fullest card on this page leaves free
        int controlRows = 1;
        for (int i = page * perPage; i < Math.min((page + 1) * perPage, model.entries().size()); i++) {
            var entry = model.entries().get(i);
            controlRows = Math.max(controlRows, entry.textField() != null ? 2 : (entry.buttons().size() + 1) / 2);
        }
        float imageH = Math.max(Math.max(32 * unit, ch * 0.38f), Math.min(ch * 0.6f, ch - 64 * unit - controlRows * 41 * unit));
        for (int local = 0; local < perPage; local++) {
            int index = page * perPage + local; if (index >= model.entries().size()) break;
            var entry = model.entries().get(index);
            float x = margin + local % columns * (cw + gap), y = top + local / columns * (ch + gap);
            RoundRectangle2D card = new RoundRectangle2D.Float(x, y, cw, ch, 20 * unit, 20 * unit);
            MenuView.shadow(g, card, Math.round(5 * unit));
            g.setColor(MenuView.CARD); g.fill(card);
            if (!actions.isEmpty() && actions.get(focus).entry() == index) {
                g.setColor(MenuView.ACCENT); g.setStroke(new BasicStroke(3.5f * unit));
                g.draw(new RoundRectangle2D.Float(x - 4 * unit, y - 4 * unit, cw + 8 * unit, ch + 8 * unit, 27 * unit, 27 * unit));
            }
            BufferedImage image = image(entry.imageURL());
            if (image != null) {
                float scale = Math.min((cw - 24 * unit) / image.getWidth(), imageH / image.getHeight());
                int iw = (int) (image.getWidth() * scale), ih = (int) (image.getHeight() * scale);
                g.drawImage(image, (int) (x + (cw - iw) / 2), (int) (y + 10 * unit + (imageH - ih) / 2), iw, ih, null);
            } else {
                g.setColor(MenuView.button());
                g.fill(new RoundRectangle2D.Float(x + 12 * unit, y + 12 * unit, cw - 24 * unit, imageH - 4 * unit, 14 * unit, 14 * unit));
                g.setColor(MenuView.ACCENT); g.setFont(MenuView.font(Font.BOLD, 34 * unit));
                String initial = entry.title().isEmpty() ? "?" : entry.title().substring(0, 1);
                centered(g, initial, x + cw / 2, y + 10 * unit + imageH / 2 + g.getFontMetrics().getAscent() * 0.36f);
            }
            g.setColor(MenuView.TEXT); g.setFont(MenuView.font(Font.BOLD, 17 * unit));
            centered(g, ellipsize(g, entry.title(), cw - 24 * unit), x + cw / 2, y + imageH + 35 * unit);
            if (entry.textField() != null) {
                var input = entry.textField();
                Rectangle2D fieldRect = new Rectangle2D.Float(x + 12 * unit, y + imageH + 53 * unit,
                        cw - 24 * unit, Math.min(42 * unit, Math.max(24 * unit, ch - imageH - 65 * unit)));
                int inputFocus = -1;
                for (int a = 0; a < actions.size(); a++)
                    if (actions.get(a).entry() == index && actions.get(a).button() == null) { inputFocus = a; break; }
                g.setColor(focus == inputFocus ? MenuView.ACCENT : MenuView.TEXT_DIM);
                g.setStroke(new BasicStroke(2 * unit));
                g.draw(new RoundRectangle2D.Double(fieldRect.getX(), fieldRect.getY(), fieldRect.getWidth(), fieldRect.getHeight(),
                        10 * unit, 10 * unit));
                g.setFont(MenuView.font(Font.PLAIN, 14 * unit));
                g.setColor(MenuView.TEXT);
                String shown = input.value().isEmpty() ? input.placeholder() : input.value();
                g.drawString(ellipsize(g, shown + "  [Edit]", (float) fieldRect.getWidth() - 16 * unit),
                        (float) fieldRect.getX() + 8 * unit, (float) fieldRect.getCenterY() + 5 * unit);
                hits.add(new Hit(fieldRect, inputFocus));
            }
            int actionRows = (entry.buttons().size() + 1) / 2;
            float bh = Math.min(36 * unit, Math.max(14 * unit, (ch - imageH - 56 * unit) / Math.max(1, actionRows) - 5 * unit));
            for (int b = 0; b < entry.buttons().size(); b++) {
                var action = entry.buttons().get(b);
                int actionColumns = entry.buttons().size() == 1 ? 1 : 2;
                float bw = (cw - 24 * unit - (actionColumns - 1) * 6 * unit) / actionColumns;
                Rectangle2D rect = new Rectangle2D.Float(x + 12 * unit + b % actionColumns * (bw + 6 * unit),
                        y + imageH + 48 * unit + b / actionColumns * (bh + 5 * unit), bw, bh);
                int actionFocus = -1;
                for (int a = 0; a < actions.size(); a++) if (actions.get(a).entry() == index && actions.get(a).button() != null && actions.get(a).button().id().equals(action.id())) { actionFocus = a; break; }
                button(g, rect, action.busy() ? action.label() + "..." : action.label(), focus == actionFocus, action.busy(), false, unit);
                hits.add(new Hit(rect, actionFocus));
            }
        }
        if (model.entries().isEmpty()) {
            g.setColor(MenuView.TEXT_DIM); g.setFont(MenuView.font(Font.PLAIN, 20 * unit));
            centered(g, error == null ? "Waiting for plugin entries..." : "The plugin could not load.", width / 2f, height / 2f);
        }
        g.setColor(error == null ? MenuView.TEXT_DIM : new Color(200, 65, 65));
        g.setFont(MenuView.font(Font.PLAIN, 14 * unit));
        g.drawString(ellipsize(g, error == null ? model.status() : error, width - margin * 2), margin, height - 38 * unit);
        g.setColor(MenuView.TEXT_DIM); g.setFont(MenuView.font(Font.PLAIN, 12 * unit));
        g.drawString("A: Select/Edit   B: Close   Left/Right: controls   Up/Down: panels   L/R or scroll: page " + (page + 1) + "/" + pages(), margin, height - 15 * unit);
    }

    private void paintDetails(Graphics2D g, int width, int height, float margin, float top, float unit) {
        RoundRectangle2D card = new RoundRectangle2D.Float(margin, top, width - 2 * margin, height - top - 55 * unit, 20 * unit, 20 * unit);
        MenuView.shadow(g, card, Math.round(5 * unit));
        g.setColor(MenuView.CARD);
        g.fill(card);
        g.setColor(MenuView.TEXT);
        g.setFont(MenuView.font(Font.PLAIN, 18 * unit));
        int lineHeight = g.getFontMetrics().getHeight() + 4;
        int perPage = Math.max(1, (int) (height - top - 100 * unit) / lineHeight);
        List<String> lines = new ArrayList<>();
        for (String paragraph : details.split("\\R", -1)) {
            if (paragraph.isBlank()) lines.add("");
            else lines.addAll(UiText.wrap(paragraph, g.getFontMetrics(), width - 2 * margin - 48 * unit, 200));
        }
        detailPages = Math.max(1, (lines.size() + perPage - 1) / perPage);
        page = Math.min(page, detailPages - 1);
        int first = page * perPage;
        for (int i = first; i < Math.min(first + perPage, lines.size()); i++)
            g.drawString(lines.get(i), margin + 24 * unit, top + 32 * unit + (i - first) * lineHeight);
        g.setColor(MenuView.TEXT_DIM);
        g.setFont(MenuView.font(Font.PLAIN, 13 * unit));
        g.drawString("B: Back   Up/Down or scroll: page " + (page + 1) + "/" + detailPages, margin, height - 22 * unit);
    }
    private static String ellipsize(Graphics2D g, String value, float width) { return UiText.ellipsize(value, g.getFontMetrics(), width); }
    private static void centered(Graphics2D g, String text, float x, float baseline) {
        g.drawString(text, x - g.getFontMetrics().stringWidth(text) / 2f, baseline);
    }
    private static void button(Graphics2D g, Rectangle2D r, String label, boolean selected, boolean busy,
                               boolean floating, float unit) {
        RoundRectangle2D pill = new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), r.getHeight(), r.getHeight());
        if (floating) MenuView.shadow(g, pill, Math.round(3 * unit));
        g.setColor(selected ? MenuView.ACCENT : floating ? MenuView.CARD : MenuView.button());
        g.fill(pill);
        g.setColor(selected ? Color.WHITE : MenuView.TEXT); if (busy) g.setColor(MenuView.TEXT_DIM);
        g.setFont(MenuView.font(Font.BOLD, Math.min(13 * unit, (float) r.getHeight() * 0.5f)));
        centered(g, ellipsize(g, label, (float) r.getWidth() - 10 * unit), (float) r.getCenterX(), (float) r.getCenterY() + g.getFontMetrics().getAscent() * 0.35f);
    }
    private BufferedImage image(String url) {
        if (url.isEmpty()) return null;
        BufferedImage cached = images.get(url); if (cached != null) return cached;
        if (closed || !requested.add(url)) return null;
        long epoch = artworkEpoch;
        loader.submit(() -> {
            BufferedImage loaded = null;
            try {
                URI uri = URI.create(url);
                if (builtInAction != null && "file".equals(uri.getScheme())) {
                    try (var input = Files.newInputStream(Path.of(uri))) {
                        loaded = decodeImage(input.readNBytes(16 * 1024 * 1024 + 1), 16 * 1024 * 1024);
                    }
                } else loaded = loadImage(uri);
            } catch (Exception ignored) { }
            BufferedImage result = loaded;
            SwingUtilities.invokeLater(() -> {
                if (closed || epoch != artworkEpoch) return;
                if (result != null) {
                    if (images.size() >= 64) { String oldest = images.keySet().iterator().next(); images.remove(oldest); requested.remove(oldest); }
                    images.put(url, result);
                }
                repaint.run();
            });
        });
        return null;
    }

    void clearArtwork() {
        artworkEpoch++;
        images.clear();
        requested.clear();
    }
    private static BufferedImage loadImage(URI uri) throws IOException {
        for (int redirects = 0; redirects < 6; redirects++) {
            if (!List.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null) throw new IOException("Invalid image URL");
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setConnectTimeout(5000); connection.setReadTimeout(5000); connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "WII-UU-Native-Plugins");
            try {
                int status = connection.getResponseCode();
                if (List.of(301, 302, 303, 307, 308).contains(status)) {
                    String location = connection.getHeaderField("Location"); if (location == null) return null;
                    uri = uri.resolve(location); continue;
                }
                if (status != 200 || connection.getContentLengthLong() > 2 * 1024 * 1024) return null;
                byte[] bytes;
                try (InputStream input = connection.getInputStream(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    byte[] chunk = new byte[8192];
                    while (buffer.size() <= 2 * 1024 * 1024) {
                        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                        if (remaining <= 0 || Thread.currentThread().isInterrupted()) throw new IOException("Image request cancelled or timed out");
                        connection.setReadTimeout((int) Math.max(1, Math.min(2000, remaining)));
                        int count = input.read(chunk); if (count < 0) break;
                        buffer.write(chunk, 0, count);
                    }
                    bytes = buffer.toByteArray();
                }
                return decodeImage(bytes, 2 * 1024 * 1024);
            } finally { connection.disconnect(); }
        }
        return null;
    }

    private static BufferedImage decodeImage(byte[] bytes, int limit) throws IOException {
        if (bytes.length > limit) return null;
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w <= 0 || h <= 0 || w > 8192 || h > 8192) return null;
                var params = reader.getDefaultReadParam();
                int sub = Math.max(1, Math.max(w / 400, h / 240));
                params.setSourceSubsampling(sub, sub, 0, 0);
                return reader.read(0, params);
            } finally { reader.dispose(); }
        }
    }
    @Override public void close() { closed = true; loader.shutdownNow(); if (session != null) session.close(); images.clear(); }
}
