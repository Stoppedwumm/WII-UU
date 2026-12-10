package wiiuu.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * CrossMatcha on Android. Browser mode runs Xbox Cloud Gaming inside the app's Android
 * Chromium WebView. The native mode is deliberately not a disguised WebView: until the
 * Android WebRTC/signaling backend is ported, it presents an explicit unavailable state.
 */
public final class CrossMatchaActivity extends Activity {
    private static final String XBOX_URL = "https://www.xbox.com/play";
    private WebView browser;
    private LinearLayout root;
    private String mode;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        SharedPreferences prefs = Store.prefs(this);
        mode = getIntent().getStringExtra("mode");
        if (!"native".equals(mode) && !"chrome".equals(mode)) {
            mode = prefs.getString("crossmatcha.mode", "chrome");
        }
        showMode();
    }

    private void showMode() {
        destroyBrowser();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(20,37,27));
        TextView header = new TextView(this);
        header.setText("CrossMatcha  •  " + ("native".equals(mode) ? "Native" : "Chrome WebView"));
        header.setTextSize(20);
        header.setTextColor(Color.rgb(184,215,123));
        header.setPadding(20,16,20,12);
        root.addView(header);
        LinearLayout actions = new LinearLayout(this);
        Button switcher = new Button(this);
        switcher.setText("Switch mode");
        switcher.setOnClickListener(v -> chooseMode());
        actions.addView(switcher);
        Button close = new Button(this);
        close.setText("Back to WII-UU");
        close.setOnClickListener(v -> finish());
        actions.addView(close);
        root.addView(actions);
        setContentView(root);
        if ("native".equals(mode)) {
            showNativeNotice();
        } else {
            showBrowser();
        }
    }

    private void chooseMode() {
        new AlertDialog.Builder(this).setTitle("CrossMatcha mode")
                .setSingleChoiceItems(new String[]{"Native (Android WebRTC, not yet available)",
                        "Chrome (in-app WebView)"}, "native".equals(mode) ? 0 : 1,
                        (dialog, selected) -> {
                            mode = selected == 0 ? "native" : "chrome";
                            Store.prefs(this).edit().putString("crossmatcha.mode", mode).apply();
                            dialog.dismiss();
                            showMode();
                        }).setNegativeButton("Cancel", null).show();
    }

    private void showNativeNotice() {
        TextView notice = new TextView(this);
        notice.setText("Native CrossMatcha on Android is not available yet.\n\n"
                + "The desktop native player uses a Java/Node WebRTC engine that cannot run "
                + "inside Android unchanged. Android needs its own signaling, Microsoft "
                + "authentication, WebRTC video/audio decoding and controller transport.\n\n"
                + "Switch to Chrome mode to play through the in-app WebView.");
        notice.setTextColor(Color.WHITE);
        notice.setTextSize(17);
        notice.setPadding(25,35,25,25);
        root.addView(notice);
        Button useBrowser = new Button(this);
        useBrowser.setText("Use Chrome WebView");
        useBrowser.setOnClickListener(v -> {
            mode = "chrome";
            Store.prefs(this).edit().putString("crossmatcha.mode", mode).apply();
            showMode();
        });
        root.addView(useBrowser);
    }

    private void showBrowser() {
        browser = new WebView(this);
        browser.setBackgroundColor(Color.BLACK);
        browser.getSettings().setJavaScriptEnabled(true);
        browser.getSettings().setDomStorageEnabled(true);
        browser.getSettings().setMediaPlaybackRequiresUserGesture(false);
        browser.getSettings().setSupportMultipleWindows(false);
        browser.setWebChromeClient(new WebChromeClient());
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                if ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl())); }
                catch (Exception ignored) { }
                return true;
            }
        });
        root.addView(browser, new LinearLayout.LayoutParams(-1,0,1));
        browser.loadUrl(XBOX_URL);
    }

    @Override public void onBackPressed() {
        if (browser != null && browser.canGoBack()) browser.goBack();
        else super.onBackPressed();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return super.dispatchGenericMotionEvent(event);
    }

    private void destroyBrowser() {
        if (browser == null) return;
        browser.stopLoading();
        browser.loadUrl("about:blank");
        browser.destroy();
        browser = null;
    }

    @Override protected void onDestroy() {
        destroyBrowser();
        super.onDestroy();
    }
}
