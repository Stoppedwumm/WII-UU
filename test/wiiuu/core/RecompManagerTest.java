package wiiuu.core;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class RecompManagerTest {
    public static void main(String[] args) throws Exception {
        byte[] z64 = {(byte)0x80, 0x37, 0x12, 0x40, 1, 2, 3, 4};
        byte[] v64 = {0x37, (byte)0x80, 0x40, 0x12, 2, 1, 4, 3};
        byte[] n64 = {0x40, 0x12, 0x37, (byte)0x80, 4, 3, 2, 1};
        check(Arrays.equals(z64, RecompManager.normalize(v64)), "v64 byte order");
        check(Arrays.equals(z64, RecompManager.normalize(n64)), "n64 byte order");
        check(Arrays.equals(z64, RecompManager.normalize(z64.clone())), "z64 byte order");
        String sha1 = RecompManager.digest(z64, "SHA-1");
        String sha256 = RecompManager.digest(z64, "SHA-256");
        check(RecompManager.matchesRom(Map.of("romSha256", sha256.toUpperCase(Locale.ROOT)), sha1, sha256), "SHA-256 case-insensitive match");
        check(RecompManager.matchesRom(Map.of("romSha1", sha1), sha1, sha256), "SHA-1 match");
        check(!RecompManager.matchesRom(Map.of("romSha1", "wrong", "romSha256", sha256), sha1, sha256), "incompatible canonical revision");
        check(!RecompManager.matchesRom(Map.of(), sha1, sha256), "missing hashes");
        String pal = "bb359a75941df74bf7290212c89fbc6e2c5601fe";
        Map<String,Object> banjo = Map.of("id", "banjo", "system", "n64",
                "romSha1", sha1, "setup", "n64recomp-portable", "builds", Map.of("windows-x64", Map.of("url", "example")));
        Map<String,Object> lighthouse = Map.of("id", "lighthouse", "system", "n64",
                "roms", List.of(Map.of("sha1", sha1, "region", "US"), Map.of("sha1", pal, "region", "PAL")),
                "setup", "lighthouse", "builds", Map.of("windows-x64", Map.of("url", "example")));
        var index = Map.<String,Object>of("games", List.of(banjo, lighthouse));
        check(RecompManager.compatibleRecipes(index, "n64", sha1, sha256, "windows-x64").equals(List.of(lighthouse, banjo)), "US has both ports with Lighthouse first");
        check(RecompManager.compatibleRecipes(index, "n64", pal, sha256, "windows-x64").equals(List.of(lighthouse)), "PAL selects Lighthouse only");
        check(RecompManager.compatibleRecipes(index, "n64", pal, sha256, "linux-arm64").isEmpty(), "unsupported host falls back");
        check(RecompManager.compatibleRecipes(index, "n64", "wrong", "wrong", "windows-x64").isEmpty(), "unknown ROM falls back");
        check(RecompManager.platform("Linux", "aarch64").equals("linux-arm64"), "ARM Linux");
        check(RecompManager.platform("Windows 11", "amd64").equals("windows-x64"), "Windows");
        check(RecompManager.platform("Mac OS X", "aarch64").equals("macos-arm64"), "Apple Silicon");
        Path root = Files.createTempDirectory("recomp-test");
        Path archive = root.resolve("mod.zip");
        Path dest = Files.createDirectory(root.resolve("out"));
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                zip.putNextEntry(new ZipEntry("nested/test.nrm"));
                zip.write(new byte[]{1, 2, 3}); zip.closeEntry();
                zip.putNextEntry(new ZipEntry("native/bk_mouse_input.dll"));
                zip.write(new byte[]{4, 5, 6}); zip.closeEntry();
                zip.putNextEntry(new ZipEntry("manifest.json"));
                zip.write(new byte[]{1}); zip.closeEntry();
            }
            check(!RecompManager.hasRequiredFiles(dest, List.of("bk_mouse_input.dll")), "missing DLL requires repair");
            RecompManager.extractZip(archive, dest, List.of("nrm", "dll"));
            check(RecompManager.hasRequiredFiles(dest, List.of("test.nrm", "bk_mouse_input.dll")), "native DLL extracted alongside NRM");
            check(Files.isRegularFile(dest.resolve("test.nrm")), "mod payload extracted");
            check(!Files.exists(dest.resolve("manifest.json")), "metadata ignored");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                zip.putNextEntry(new ZipEntry("../outside.nrm")); zip.write(1); zip.closeEntry();
            }
            try {
                RecompManager.extractZip(archive, dest, List.of("nrm"));
                throw new AssertionError("ZIP traversal accepted");
            } catch (IOException expected) {}
            check(!Files.exists(root.resolve("outside.nrm")), "no traversal output");
        } finally {
            try (var files = Files.walk(root)) {
                for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
        System.out.println("Recomp manager tests passed");
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
