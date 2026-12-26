package wiiuu.disc;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;

import wiiuu.core.DiscManifest;
import wiiuu.core.GameSystem;
import wiiuu.core.Systems;

/** Standalone Java 17 editor for Wii-UU game collection DVDs. */
public final class DiscTool {
    private final JFrame window = new JFrame("WII-UU Disc Creator");
    private final JTextField title = new JTextField(25), author = new JTextField(25);
    private final JTextArea notes = new JTextArea(4, 26);
    private final FileField intro = new FileField("Video files", DiscManifest.VIDEO);
    private final FileField theme = new FileField("Audio and MIDI files", DiscManifest.AUDIO);
    private final FileField cover = new FileField("Cover images", DiscManifest.ART);
    private final DefaultListModel<DiscAuthor.GameInput> games = new DefaultListModel<>();
    private final JList<DiscAuthor.GameInput> gameList = new JList<>(games);
    private final JComboBox<String> capacity = new JComboBox<>(new String[]{"DVD (4.7 GB)", "Dual-layer DVD (8.5 GB)"});
    private final JLabel status = new JLabel("Add games and choose Export folder or Create ISO.");
    private final List<JButton> tasks = new ArrayList<>();
    private boolean busy;
    private Path lastIso;

    public static void main(String[] args) {
        if (args.length > 0 || GraphicsEnvironment.isHeadless()) {
            System.out.println("WII-UU Disc Creator\nRun java -jar WII-UU-Disc-Creator.jar on a desktop to open the editor.");
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (ReflectiveOperationException | UnsupportedLookAndFeelException ignored) {
                // Swing's default theme is usable too.
            }
            new DiscTool().show();
        });
    }

    private void show() {
        var body = new JPanel(new BorderLayout(18, 14));
        body.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));
        var collection = new Form();
        collection.setBorder(BorderFactory.createTitledBorder("Collection"));
        notes.setLineWrap(true);
        notes.setWrapStyleWord(true);
        collection.addRow("Title", title);
        collection.addRow("Creator", author);
        collection.addRow("Collection notes", new JScrollPane(notes));
        collection.addRow("Cover art", cover);
        collection.addRow("Intro video", intro);
        collection.addRow("Default theme", theme);
        collection.addRow("Capacity", capacity);
        body.add(collection, BorderLayout.WEST);

        var library = new JPanel(new BorderLayout(0, 8));
        library.setBorder(BorderFactory.createTitledBorder("Games"));
        library.add(new JScrollPane(gameList), BorderLayout.CENTER);
        gameList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        gameList.setCellRenderer((list, game, index, selected, focused) ->
                new DefaultListCellRenderer().getListCellRendererComponent(list,
                        game.title() + "  ·  " + game.system().shortName(), index, selected, focused));
        var edits = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 0));
        button(edits, "Add game…", () -> editGame(-1));
        button(edits, "Edit…", () -> { if (gameList.getSelectedIndex() >= 0) editGame(gameList.getSelectedIndex()); });
        button(edits, "Remove", () -> { if (gameList.getSelectedIndex() >= 0) games.remove(gameList.getSelectedIndex()); });
        library.add(edits, BorderLayout.SOUTH);
        body.add(library, BorderLayout.CENTER);

        var footer = new JPanel(new BorderLayout(0, 5));
        var commands = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        button(commands, "Export folder…", () -> export(false));
        button(commands, "Create ISO…", () -> export(true));
        button(commands, "Burn ISO…", this::burn);
        footer.add(commands, BorderLayout.NORTH);
        footer.add(status, BorderLayout.SOUTH);
        body.add(footer, BorderLayout.SOUTH);
        window.setContentPane(body);
        window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                if (busy) JOptionPane.showMessageDialog(window, "Wait for the disc operation to finish.");
                else window.dispose();
            }
        });
        window.setMinimumSize(new Dimension(850, 505));
        window.pack();
        window.setLocationRelativeTo(null);
        window.setVisible(true);
    }

    private void button(JPanel container, String label, Runnable action) {
        JButton button = new JButton(label);
        button.addActionListener(event -> action.run());
        container.add(button);
        tasks.add(button);
    }

    private void editGame(int index) {
        DiscAuthor.GameInput prior = index < 0 ? null : games.get(index);
        JTextField name = new JTextField(prior == null ? "" : prior.title(), 22);
        JComboBox<GameSystem> system = new JComboBox<>(Systems.ALL.toArray(GameSystem[]::new));
        system.setRenderer((list, value, row, selected, focused) ->
                new DefaultListCellRenderer().getListCellRendererComponent(list,
                        value == null ? "" : value.name(), row, selected, focused));
        FileField rom = new FileField("ROM file", Set.of());
        FileField gameCover = new FileField("Cover images", DiscManifest.ART);
        FileField gameTheme = new FileField("Audio and MIDI files", DiscManifest.AUDIO);
        JCheckBox include = new JCheckBox("Include the game's containing folder");
        include.setToolTipText("Use a folder containing only this game and its required tracks or files.");
        rom.onChoose = () -> {
            if (rom.path == null) return;
            String filename = rom.path.getFileName().toString();
            if (name.getText().isBlank()) {
                int dot = filename.lastIndexOf('.');
                name.setText(dot > 0 ? filename.substring(0, dot) : filename);
            }
            var matches = Systems.ALL.stream().filter(s -> s.matches(filename)).toList();
            if (matches.size() == 1) system.setSelectedItem(matches.get(0));
            include.setSelected(Set.of("cue", "ccd", "m3u", "gdi", "rpx").contains(DiscManifest.extension(rom.path))
                    || filename.equalsIgnoreCase("eboot.bin"));
        };
        if (prior != null) {
            rom.set(prior.rom());
            system.setSelectedItem(prior.system());
            gameCover.set(prior.cover());
            gameTheme.set(prior.theme());
            include.setSelected(prior.includeFolder());
        }
        Form form = new Form();
        form.addRow("Game file", rom);
        form.addRow("System", system);
        form.addRow("Title", name);
        form.addRow("Cover art", gameCover);
        form.addRow("Theme on selection", gameTheme);
        form.addRow("", include);
        while (JOptionPane.showConfirmDialog(window, form, prior == null ? "Add game" : "Edit game",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            GameSystem console = (GameSystem) system.getSelectedItem();
            if (rom.path == null || console == null || !console.matches(rom.path.getFileName().toString())
                    || name.getText().isBlank()) {
                JOptionPane.showMessageDialog(window, "Choose a supported game file, its system, and a title.",
                        "Game details", JOptionPane.WARNING_MESSAGE);
                continue;
            }
            var game = new DiscAuthor.GameInput(console, name.getText().strip(), rom.path, include.isSelected(),
                    gameCover.path, gameTheme.path);
            if (prior == null) {
                games.addElement(game);
                gameList.setSelectedIndex(games.size() - 1);
            } else games.set(index, game);
            return;
        }
    }

    private void export(boolean iso) {
        if (title.getText().isBlank() || games.isEmpty()) {
            JOptionPane.showMessageDialog(window, "Enter a collection title and add at least one game.");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(iso ? "Save DVD image" : "Export to a new folder");
        chooser.setSelectedFile(new java.io.File(iso ? "WII-UU-Collection.iso" : "WII-UU-Collection"));
        if (chooser.showSaveDialog(window) != JFileChooser.APPROVE_OPTION) return;
        Path destination = chooser.getSelectedFile().toPath();
        if (iso && !DiscManifest.extension(destination).equals("iso"))
            destination = destination.resolveSibling(destination.getFileName() + ".iso");
        Path target = destination;
        List<DiscAuthor.GameInput> rows = new ArrayList<>();
        for (int i = 0; i < games.size(); i++) rows.add(games.get(i));
        var project = new DiscAuthor.Project(title.getText().strip(), author.getText().strip(), notes.getText().strip(),
                intro.path, theme.path, cover.path, List.copyOf(rows));
        long limit = capacity.getSelectedIndex() == 0 ? DiscAuthor.DVD : DiscAuthor.DVD_DL;
        run(progress -> DiscAuthor.export(project, target, iso, limit, progress), () -> {
            if (iso) lastIso = target;
            return (iso ? "Created " : "Exported ") + target.getFileName();
        });
    }

    private void burn() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Disc image", "iso"));
        if (lastIso != null) chooser.setSelectedFile(lastIso.toFile());
        if (chooser.showOpenDialog(window) != JFileChooser.APPROVE_OPTION) return;
        Path image = chooser.getSelectedFile().toPath();
        String drive = "";
        if (DiscAuthor.LINUX) {
            try {
                List<String> devices = DiscAuthor.linuxDrives();
                if (devices.isEmpty()) throw new java.io.IOException("Connect an optical writer and insert a blank DVD.");
                drive = (String) JOptionPane.showInputDialog(window, "Select the DVD writer with a blank disc.",
                        "Optical writer", JOptionPane.PLAIN_MESSAGE, null, devices.toArray(), devices.get(0));
                if (drive == null) return;
            } catch (java.io.IOException e) {
                JOptionPane.showMessageDialog(window, e.getMessage(), "DVD writer", JOptionPane.ERROR_MESSAGE);
                return;
            }
        }
        if (!DiscAuthor.WINDOWS && JOptionPane.showConfirmDialog(window,
                "Write " + image.getFileName() + " to the DVD" + (drive.isEmpty() ? "?" : " in " + drive + "?"),
                "Burn DVD", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        String device = drive;
        run(progress -> DiscAuthor.burn(image, device, progress), () -> DiscAuthor.WINDOWS
                ? "Confirm the burn in Windows Disc Image Burner." : "Finished burning " + image.getFileName());
    }

    @FunctionalInterface
    private interface Task { void run(java.util.function.Consumer<String> progress) throws Exception; }

    private void run(Task task, java.util.function.Supplier<String> success) {
        busy = true;
        tasks.forEach(button -> button.setEnabled(false));
        status.setText("Preparing…");
        new SwingWorker<Void, String>() {
            @Override protected Void doInBackground() throws Exception {
                task.run(this::publish);
                return null;
            }
            @Override protected void process(List<String> chunks) {
                String last = chunks.get(chunks.size() - 1);
                status.setText(last.length() > 105 ? last.substring(0, 102) + "…" : last);
            }
            @Override protected void done() {
                busy = false;
                tasks.forEach(button -> button.setEnabled(true));
                try {
                    get();
                    status.setText(success.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.setText("Disc operation was interrupted.");
                } catch (ExecutionException e) {
                    status.setText("Disc operation failed.");
                    JTextArea problem = new JTextArea(String.valueOf(e.getCause().getMessage()), 4, 45);
                    problem.setEditable(false);
                    problem.setLineWrap(true);
                    problem.setWrapStyleWord(true);
                    JOptionPane.showMessageDialog(window, new JScrollPane(problem), "Disc operation failed", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private static final class Form extends JPanel {
        private int row;
        Form() { super(new GridBagLayout()); }
        void addRow(String name, JComponent field) {
            var c = new GridBagConstraints();
            c.gridy = row++;
            c.anchor = GridBagConstraints.NORTHWEST;
            c.insets = new Insets(4, 5, 4, 5);
            JLabel label = new JLabel(name);
            label.setLabelFor(field);
            add(label, c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            add(field, c);
        }
    }

    private static final class FileField extends JPanel {
        final JTextField text = new JTextField(17);
        Path path;
        Runnable onChoose = () -> {};

        FileField(String label, Set<String> types) {
            super(new BorderLayout(4, 0));
            text.setEditable(false);
            add(text, BorderLayout.CENTER);
            var choices = new JPanel(new FlowLayout(FlowLayout.TRAILING, 3, 0));
            JButton choose = new JButton("Browse…"), clear = new JButton("Clear");
            choose.addActionListener(event -> {
                JFileChooser chooser = new JFileChooser();
                if (!types.isEmpty()) chooser.setFileFilter(new FileNameExtensionFilter(label, types.toArray(String[]::new)));
                if (path != null) chooser.setSelectedFile(path.toFile());
                if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                    set(chooser.getSelectedFile().toPath());
                    onChoose.run();
                }
            });
            clear.addActionListener(event -> set(null));
            choices.add(choose);
            choices.add(clear);
            add(choices, BorderLayout.EAST);
        }

        void set(Path value) {
            path = value;
            text.setText(path == null ? "" : path.getFileName().toString());
            text.setToolTipText(path == null ? null : path.toString());
        }
    }
}
