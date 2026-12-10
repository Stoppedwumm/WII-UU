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
    private CrossMatchaRtc rtc;
    private final CrossMatchaInput input = new CrossMatchaInput();
    private final java.util.concurrent.ExecutorService network = java.util.concurrent.Executors.newSingleThreadExecutor();
    private int generation;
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
        stopNative();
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
            showNativeLogin();
        } else {
            showBrowser();
        }
    }

    private void chooseMode() {
        new AlertDialog.Builder(this).setTitle("CrossMatcha mode")
                .setSingleChoiceItems(new String[]{"Native (Android WebRTC, experimental)",
                        "Chrome (in-app WebView)"}, "native".equals(mode) ? 0 : 1,
                        (dialog, selected) -> {
                            mode = selected == 0 ? "native" : "chrome";
                            Store.prefs(this).edit().putString("crossmatcha.mode", mode).apply();
                            dialog.dismiss();
                            showMode();
                        }).setNegativeButton("Cancel", null).show();
    }

    private void stopNative() {
        generation++;
        if (rtc != null) { rtc.close(); rtc = null; }
        input.reset();
    }

    private void showNativeLogin() {
        TextView info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setText("Experimental native player. Microsoft sign-in is not integrated yet. Authorized streaming and console transfer tokens are required for testing.");
        root.addView(info);
        android.widget.EditText region = new android.widget.EditText(this);
        region.setSingleLine(true);
        region.setText("https://weu.core.gssv-play-prod.xboxlive.com");
        root.addView(region);
        android.widget.EditText token = secretField("GSSV streaming token");
        android.widget.EditText transfer = secretField("Console transfer token");
        Button load = new Button(this);
        load.setText("Load native game catalog");
        root.addView(load);
        load.setOnClickListener(v -> {
            final int request = ++generation;
            final String host = region.getText().toString().trim();
            final String bearer = token.getText().toString().trim();
            final String grant = transfer.getText().toString().trim();
            if (bearer.isEmpty() || grant.isEmpty()) { info.setText("Both tokens are required."); return; }
            token.setText(""); transfer.setText(""); load.setEnabled(false);
            info.setText("Loading game catalog...");
            network.submit(() -> {
                try {
                    CrossMatchaSignaling api = new CrossMatchaSignaling(host,bearer);
                    org.json.JSONArray games = api.titles().optJSONArray("results");
                    java.util.ArrayList<String> ids = new java.util.ArrayList<>();
                    java.util.ArrayList<String> names = new java.util.ArrayList<>();
                    if (games != null) for (int i=0;i<games.length();i++) {
                        org.json.JSONObject game=games.optJSONObject(i);
                        if(game==null)continue;
                        org.json.JSONObject details=game.optJSONObject("details");
                        String id=game.optString("titleId");
                        if(details==null||!details.optBoolean("hasEntitlement")||id.isEmpty())continue;
                        ids.add(id);names.add(details.optString("titleName",details.optString("name",id)));
                    }
                    runOnUiThread(() -> {
                        if(request!=generation||isFinishing())return;
                        load.setEnabled(true);
                        info.setText(names.size()+" available games");
                        if(names.isEmpty())return;
                        new AlertDialog.Builder(this).setTitle("Choose a game").setItems(names.toArray(new String[0]),(d,n)->playNative(api,ids.get(n),grant)).setNegativeButton("Cancel",null).show();
                    });
                } catch(Exception e) { runOnUiThread(() -> {if(request==generation){load.setEnabled(true);info.setText("Catalog request failed: "+e.getClass().getSimpleName());}}); }
            });
        });
    }
    private android.widget.EditText secretField(String hint) {
        android.widget.EditText field=new android.widget.EditText(this);
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setHint(hint);field.setSaveEnabled(false);root.addView(field);return field;
    }
    private void playNative(CrossMatchaSignaling api,String title,String transfer) {
        stopNative();
        final int request=generation;
        while(root.getChildCount()>2)root.removeViewAt(2);
        TextView status=new TextView(this);status.setTextColor(Color.WHITE);root.addView(status);
        org.webrtc.SurfaceViewRenderer surface=new org.webrtc.SurfaceViewRenderer(this);
        root.addView(surface,new LinearLayout.LayoutParams(-1,0,1));
        try {
            rtc=new CrossMatchaRtc(this,surface,api,input);
            rtc.start(title,transfer,message->runOnUiThread(()->{if(request==generation)status.setText(message);}));
        } catch(Exception e){status.setText("Native player initialization failed");}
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
        return (rtc != null && input.key(event)) || super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return (rtc != null && input.motion(event)) || super.dispatchGenericMotionEvent(event);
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
        stopNative();
        network.shutdownNow();
        super.onDestroy();
    }
}
