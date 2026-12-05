package wiiuu.core;
import java.nio.file.*;
import java.io.IOException;
public final class CopyPartyTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("copyparty-test");
        Path secret = Files.createDirectories(root.resolve(".wiiuu"));
        Path roms = Files.createDirectories(root.resolve("WII-UU"));
        if (!CopyParty.checkedFolder(roms, secret).equals(roms.toRealPath())) throw new AssertionError("ROM root");
        String pw = CopyParty.newPassword();
        if (!pw.matches("[0-9a-f]{16}") || pw.equals(CopyParty.newPassword())) throw new AssertionError("session password");
        String cfg = CopyParty.configText(roms, pw);
        if (!cfg.contains("rwmd: wiiuu") || cfg.contains("rwmd: *") || !cfg.contains(roms.toString()) || cfg.contains(secret.toString()))
            throw new AssertionError("authenticated ROM-only share");
        rejects(root, secret);
        rejects(secret, secret);
        try (CopyParty party = new CopyParty(secret, roms)) {
            if (party.active() || !party.status().isEmpty()) throw new AssertionError("off by default");
        }
    }
    private static void rejects(Path folder, Path secret) throws Exception {
        try { CopyParty.checkedFolder(folder, secret); }
        catch (IOException expected) { return; }
        throw new AssertionError("private home exposed");
    }
}
