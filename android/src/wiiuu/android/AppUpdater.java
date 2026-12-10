package wiiuu.android;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Arrays;

/** Explicit APK updates from the Android release channel, verified before Android's installer opens. */
final class AppUpdater {
    private static final String RELEASE = "https://wiiuu.stoppedwumm.net/android/";
    private final Activity activity;
    private File pending;
    private volatile boolean busy;
    AppUpdater(Activity activity) { this.activity=activity; }
    static String version(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "unknown"; }
    }
    void check() {
        if (busy) return; busy=true;
        final String channel = Store.prefs(activity).getString("update.channel", "beta");
        final String release = RELEASE + ("stable".equals(channel) ? "stable/" : "beta/");
        new Thread(() -> {
            try {
                JSONObject feed;
                try (InputStream in=open(release+"android-update.json")) {
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream(); copy(in,bytes,65536);
                    feed=new JSONObject(new String(bytes.toByteArray(), "UTF-8"));
                }
                long current=code(activity.getPackageManager().getPackageInfo(activity.getPackageName(),0));
                if (feed.getLong("versionCode")<=current) { show("Updates", "No newer Android version is available on the selected channel."); return; }
                final long expected=feed.getLong("versionCode");
                final String hash=feed.getString("sha256");
                if (!hash.matches("[0-9a-f]{64}")) throw new IOException("Invalid update checksum");
                activity.runOnUiThread(() -> new AlertDialog.Builder(activity).setTitle("WII-UU update")
                        .setMessage("Download version " + feed.optString("versionName") + "? Android will ask you to confirm installation.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Download",(d,w)->download(release,expected,hash)).show());
            } catch (Exception e) { show("Update check failed",e.getMessage()); }
            finally { busy=false; }
        },"android-update-check").start();
    }
    private void download(String release, long expected, String hash) {
        if (busy) return; busy=true;
        android.widget.Toast.makeText(activity,"Downloading update…",android.widget.Toast.LENGTH_LONG).show();
        new Thread(() -> {
            File apk=new File(activity.getCacheDir(),"wiiuu-update.apk");
            try {
                try (InputStream in=open(release+"WII-UU-Android.apk"); OutputStream out=new FileOutputStream(apk)) {
                    copy(in,out,200L*1024*1024);
                }
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                try (InputStream in=new FileInputStream(apk)) {
                    byte[] buf=new byte[65536]; for (int n;(n=in.read(buf))!=-1;) digest.update(buf,0,n);
                }
                StringBuilder hex=new StringBuilder(); for (byte b:digest.digest()) hex.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
                if (!hash.equals(hex.toString())) throw new IOException("Checksum mismatch; retry the update check");
                PackageManager pm=activity.getPackageManager();
                PackageInfo installed=pm.getPackageInfo(activity.getPackageName(),PackageManager.GET_SIGNATURES);
                PackageInfo archive=pm.getPackageArchiveInfo(apk.getPath(),PackageManager.GET_SIGNATURES);
                if (archive==null || !activity.getPackageName().equals(archive.packageName) || code(archive)!=expected
                        || code(archive)<=code(installed) || installed.signatures==null || installed.signatures.length==0
                        || !Arrays.equals(installed.signatures,archive.signatures)) {
                    throw new IOException("APK version, package or signature mismatch. If it was built with a different signing key, back up your data and reinstall from the website; Android cannot install it as an update.");
                }
                activity.runOnUiThread(() -> { if (!activity.isFinishing() && !activity.isDestroyed()) { pending=apk; install(); } });
            } catch (Exception e) { apk.delete(); show("Update failed",e.getMessage()); }
            finally { busy=false; }
        },"android-update-download").start();
    }
    void resume() { if (pending!=null && activity.getPackageManager().canRequestPackageInstalls()) install(); }
    private void install() {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity).setTitle("Allow WII-UU updates")
                    .setMessage("Allow installation from WII-UU in Android Settings, then return to finish the update.")
                    .setNegativeButton("Cancel",(d,w)->pending=null)
                    .setPositiveButton("Open Settings",(d,w)-> activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:"+activity.getPackageName())))).show();
            return;
        }
        if (pending==null) return;
        try {
            Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(
                    Uri.parse("content://"+activity.getPackageName()+".updates/apk"),"application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent); pending=null;
        } catch (Exception e) { show("Couldn't open installer",e.getMessage()); }
    }
    private void show(String title,String message) {
        activity.runOnUiThread(() -> { if (!activity.isFinishing() && !activity.isDestroyed())
            new AlertDialog.Builder(activity).setTitle(title).setMessage(message).setPositiveButton("OK",null).show(); });
    }
    private static long code(PackageInfo p) { return Build.VERSION.SDK_INT>=28 ? p.getLongVersionCode() : p.versionCode; }
    private static InputStream open(String url) throws IOException {
        URLConnection connection=new URL(url).openConnection();
        connection.setConnectTimeout(15000); connection.setReadTimeout(30000);
        connection.setUseCaches(false); return connection.getInputStream();
    }
    private static void copy(InputStream in,OutputStream out,long max) throws IOException {
        byte[] bytes=new byte[65536]; long total=0;
        for (int n;(n=in.read(bytes))!=-1;) { total+=n; if (total>max) throw new IOException("Update is too large"); out.write(bytes,0,n); }
    }
}
