package wiiuu.ui;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import wiiuu.core.Config;

/** 3.0.0's opening: when it plays, and that each scene draws what it should. */
public final class ReturnIntroTest {
    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory("wiiuu-return-intro-");
        Config config = new Config(home);
        check(ReturnIntro.due("3.0.0", config), "plays on 3.0.0");
        check(ReturnIntro.due("3.0.0-beta.12.1", config), "plays on a 3.0.0 beta");
        check(!ReturnIntro.due("2.2.6", config) && !ReturnIntro.due("3.0.01", config) && !ReturnIntro.due("3.1.0", config),
                "stays with its own version");
        config.set(ReturnIntro.SEEN, "true");
        check(!ReturnIntro.due("3.0.0", config), "plays once");
        config.saveChecked();
        check(Files.readString(home.resolve("config.properties")).contains("the-graphic-revolutuon=true"), "saved under its name");
        check(!ReturnIntro.due("3.0.0", new Config(home)), "stays seen on the next start");

        // each user sees it once, whatever the others have seen
        Config.Users.Profile alice = Config.Users.create(home, "Alice");
        Config.Users.select(home, alice.id());
        Config hers = new Config(home);
        check(ReturnIntro.due("3.0.0", hers), "plays for another user");
        hers.set(ReturnIntro.SEEN, "true");
        hers.saveChecked();
        check(!ReturnIntro.due("3.0.0", new Config(home)), "and once for them too");
        Config.Users.select(home, Config.Users.create(home, "Bob").id());
        check(ReturnIntro.due("3.0.0", new Config(home)), "a new user hasn't seen it");
        Config.Users.select(home, "default");
        check(!ReturnIntro.due("3.0.0", new Config(home)), "the first user still has");

        developerReset(home);

        ReturnIntro intro = new ReturnIntro();
        check(!intro.done(), "starts running");
        int black = lit(frame(intro, 0.65)), mark = lit(frame(intro, 3.0)), between = lit(frame(intro, ReturnIntro.LOGO_IN));
        int logo = lit(frame(intro, 9.0)), gap = lit(frame(intro, ReturnIntro.CARD_IN)), card = lit(frame(intro, 13.5));
        check(mark > 2000 && logo > 2000 && card > 2000, "the mark, the logo and the title card show");
        check(black < 50 && between < 50 && gap < 50, "each scene fades out to black: " + black + " " + between + " " + gap);
        check(new java.awt.Color(frame(intro, 3.0).getRGB(640, 360)).getRed() > 180, "Claude's mark is in the middle");
        short[] score = ReturnIntro.score();
        check(Math.abs(score.length / (double) MenuAudio.RATE - ReturnIntro.LENGTH) < 0.1, "the score is as long as the pictures");
        intro.skip();
        check(intro.done(), "any button ends it");
        if (args.length > 0) for (String s : args[1].split(","))
            javax.imageio.ImageIO.write(frame(intro, Double.parseDouble(s)), "png", Path.of(args[0], "intro-" + s + ".png").toFile());
        System.out.println("ReturnIntroTest passed");
    }

    /** Settings > Developer: the reset makes it play again for the user who is signed in, and nobody else. */
    private static void developerReset(Path home) throws Exception {
        Config.Users.Profile carol = Config.Users.create(home, "Carol");
        Config.Users.select(home, carol.id());
        Config hers = new Config(home);
        hers.set(ReturnIntro.SEEN, "true");
        hers.set("dev.unlocked", "true");
        hers.saveChecked();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            try {
                MenuView view = new MenuView(hers, true);
                view.setSize(1280, 720);
                SettingsScreen settings = new SettingsScreen(view, new SettingsScreen.Services(hers, null, () -> "", () -> { }, () -> { },
                        () -> { }, null, () -> { }, () -> { }, null, () -> { }, null, s -> { }, () -> false, () -> false, () -> null, () -> null));
                var categories = SettingsScreen.class.getDeclaredField("categories");
                var show = SettingsScreen.class.getDeclaredMethod("showCategory", int.class);
                var rows = SettingsScreen.class.getDeclaredField("rows");
                var focus = SettingsScreen.class.getDeclaredField("focus");
                for (var member : new java.lang.reflect.AccessibleObject[]{categories, show, rows, focus}) member.setAccessible(true);
                show.invoke(settings, ((java.util.List<?>) categories.get(settings)).size() - 1);
                settings.navigate(1, 0);
                int steps = 0;
                while (!"Reset the 3.0 intro".equals(label(((java.util.List<?>) rows.get(settings)).get(focus.getInt(settings))))) {
                    check(++steps < 20, "the reset can be reached in the Developer tab");
                    settings.navigate(0, 1);
                }
                settings.activate();
                for (String time : new String[]{"opened", "changed"}) {       // past the opening animation
                    var f = SettingsScreen.class.getDeclaredField(time);
                    f.setAccessible(true);
                    f.setLong(settings, 0);
                }
                BufferedImage img = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = img.createGraphics();
                settings.paint(g, 1280, 720);
                g.dispose();
                Files.createDirectories(Path.of("build"));
                javax.imageio.ImageIO.write(img, "png", Path.of("build", "developer-tab.png").toFile());
            } catch (ReflectiveOperationException | java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
        check(ReturnIntro.due("3.0.0", new Config(home)), "it plays again after the reset");
        Config.Users.select(home, "default");
        check(!ReturnIntro.due("3.0.0", new Config(home)), "other users keep theirs");
    }

    private static String label(Object row) throws ReflectiveOperationException {
        var f = row.getClass().getSuperclass().getDeclaredField("label");
        f.setAccessible(true);
        return (String) f.get(row);
    }

    private static BufferedImage frame(ReturnIntro intro, double t) {
        BufferedImage img = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        intro.paint(g, 1280, 720, t);
        g.dispose();
        return img;
    }

    private static int lit(BufferedImage img) {
        int n = 0;
        for (int y = 0; y < img.getHeight(); y++) for (int x = 0; x < img.getWidth(); x++) {
            int c = img.getRGB(x, y);
            if (Math.max(c >> 16 & 255, Math.max(c >> 8 & 255, c & 255)) > 90) n++;
        }
        return n;
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
