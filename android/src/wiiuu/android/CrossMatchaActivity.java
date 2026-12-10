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

/** CrossMatcha Android native WebRTC and browser variants. */
public final class CrossMatchaActivity extends Activity {
    private static final String XBOX_URL = "https://www.xbox.com/play";
    private WebView browser;
    private CrossMatchaRtc rtc;
    private final CrossMatchaInput input = new CrossMatchaInput();
    private final java.util.concurrent.ExecutorService network = java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile int generation;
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
        TextView info=new TextView(this);info.setTextColor(Color.WHITE);
        info.setText("Sign in to Microsoft to load your Xbox Cloud Gaming library.");
        root.addView(info);
        Button login=new Button(this);login.setText("Sign in with Microsoft");root.addView(login);
        Button open=new Button(this);open.setText("Open Microsoft verification");open.setVisibility(View.GONE);root.addView(open);
        CrossMatchaTokenStore tokens=new CrossMatchaTokenStore(this);
        Button logout=new Button(this);logout.setText("Forget Microsoft login");root.addView(logout);
        logout.setOnClickListener(v->{generation++;network.submit(()->{tokens.clear();runOnUiThread(()->{if(!isFinishing()){info.setText("Saved Microsoft login removed.");login.setEnabled(true);open.setVisibility(View.GONE);}});});});
        login.setOnClickListener(v->{
            final int request=++generation;login.setEnabled(false);info.setText("Requesting device code...");
            network.submit(()->{
                try{
                    CrossMatchaAuth.Credentials auth=CrossMatchaAuth.login(tokens,(url,code)->runOnUiThread(()->{
                        if(request!=generation)return;
                        info.setText("Enter code "+code+" at "+url);
                        open.setVisibility(View.VISIBLE);
                        open.setOnClickListener(w->startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url))));
                    }),()->request!=generation||Thread.currentThread().isInterrupted());
                    CrossMatchaSignaling api=new CrossMatchaSignaling(auth.region,auth.stream);
                    org.json.JSONArray games=api.titles().optJSONArray("results");
                    java.util.ArrayList<String> ids=new java.util.ArrayList<>(),names=new java.util.ArrayList<>();
                    if(games!=null)for(int i=0;i<games.length();i++){
                        org.json.JSONObject game=games.optJSONObject(i);if(game==null)continue;
                        org.json.JSONObject details=game.optJSONObject("details");String id=game.optString("titleId");
                        if(details==null||!details.optBoolean("hasEntitlement")||id.isEmpty())continue;
                        ids.add(id);names.add(details.optString("titleName",details.optString("name",id)));
                    }
                    runOnUiThread(()->{
                        if(request!=generation||isFinishing())return;
                        open.setVisibility(View.GONE);login.setEnabled(true);info.setText(names.size()+" available games");
                        if(!names.isEmpty())new AlertDialog.Builder(this).setTitle("Choose a game").setItems(names.toArray(new String[0]),(d,n)->playNative(api,ids.get(n),auth.transfer)).setNegativeButton("Cancel",null).show();
                    });
                }catch(Exception e){runOnUiThread(()->{if(request==generation){login.setEnabled(true);open.setVisibility(View.GONE);info.setText("Microsoft/Xbox authorization failed: "+e.getClass().getSimpleName());}});}
            });
        });
    }

    private void playNative(CrossMatchaSignaling api,String title,String transfer) {
        stopNative();
        final int request=generation;
        while(root.getChildCount()>2)root.removeViewAt(2);
        TextView status=new TextView(this);status.setTextColor(Color.WHITE);root.addView(status);
        org.webrtc.SurfaceViewRenderer surface=new org.webrtc.SurfaceViewRenderer(this);
        android.widget.FrameLayout stage=new android.widget.FrameLayout(this);
        stage.addView(surface,new android.widget.FrameLayout.LayoutParams(-1,-1));
        CrossMatchaTouch touch=new CrossMatchaTouch(this,input);
        stage.addView(touch,new android.widget.FrameLayout.LayoutParams(-1,-1));
        Button toggle=new Button(this);toggle.setText("Hide touch controls");
        toggle.setOnClickListener(v->{boolean visible=touch.getVisibility()==View.VISIBLE;touch.release();touch.setVisibility(visible?View.GONE:View.VISIBLE);toggle.setText(visible?"Show touch controls":"Hide touch controls");});
        root.addView(toggle);
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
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
        else if(rtc!=null)showMode();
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

    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(!focused)input.reset();}

    @Override protected void onDestroy() {
        destroyBrowser();
        stopNative();
        network.shutdownNow();
        super.onDestroy();
    }
}
