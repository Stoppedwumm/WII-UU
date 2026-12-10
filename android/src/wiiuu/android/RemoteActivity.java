package wiiuu.android;

import android.app.*;
import android.os.*;
import android.hardware.display.DisplayManager;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.Set;
import java.util.concurrent.*;

/** Native remote GamePad: handheld second screen, optional attached TV display, physical and touch input. */
public final class RemoteActivity extends Activity implements DisplayManager.DisplayListener {
    private static final int MAGIC = 0x57475031;
    private static final String[] BUTTONS = {"B","Y","MINUS","PLUS","UP","DOWN","LEFT","RIGHT","A","X","L","R","ZL","ZR","L3","R3"};
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ExecutorService workers;
    private final BlockingQueue<String> changes = new ArrayBlockingQueue<>(64);
    private volatile int generation;
    private volatile boolean connected;
    private volatile int keys, motion, touchButtons;
    private static final int HOME_CHORD = (1 << 2) | (1 << 3);
    private volatile boolean homeHeld;
    private volatile float lx, ly, rx, ry;
    private volatile String touchLine = "";
    private Image screen;
    private TextView status;
    private Presentation external;
    private volatile String mode = "second";
    private String address, code;
    private int port;
    private DisplayManager displays;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        address = getIntent().getStringExtra("host"); code = getIntent().getStringExtra("code");
        port = getIntent().getIntExtra("port", 8080);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this); status.setTextColor(Color.WHITE); root.addView(status);
        Button switchScreen = new Button(this); switchScreen.setText("Switch TV / second screen");
        switchScreen.setOnClickListener(v -> { mode = mode.equals("second") ? "tv" : "second"; restart(); });
        root.addView(switchScreen);
        FrameLayout content = new FrameLayout(this);
        screen = new Image(this, true); content.addView(screen, new FrameLayout.LayoutParams(-1,-1));
        TouchPad pad = new TouchPad(this, () -> {});
        pad.setSink(value -> { touchButtons = value; changed(); });
        // Physical handheld controls leave the entire screen free for stylus input.
        pad.setVisibility(hasController() ? View.GONE : View.VISIBLE);
        content.addView(pad, new FrameLayout.LayoutParams(-1,-1));
        root.addView(content, new LinearLayout.LayoutParams(-1,0,1)); setContentView(root);
        displays = (DisplayManager)getSystemService(DISPLAY_SERVICE);
        displays.registerDisplayListener(this, ui);
    }
    private boolean hasController() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && !device.isVirtual() && Pad.fromController(device.getSources())) return true;
        }
        return false;
    }
    @Override protected void onResume() { super.onResume(); restart(); }
    @Override protected void onPause() { stop(); super.onPause(); }
    @Override protected void onDestroy() { displays.unregisterDisplayListener(this); super.onDestroy(); }
    private void stop() {
        generation++; connected = false;
        if (workers != null) workers.shutdownNow();
        for (Socket s : sockets) try { s.close(); } catch (IOException ignored) {}
        sockets.clear(); changes.clear(); keys = motion = touchButtons = 0; lx = ly = rx = ry = 0;
        touchLine = ""; homeHeld = false;
        if (external != null) { external.dismiss(); external = null; }
    }
    private void restart() {
        stop(); final int g = generation;
        workers = Executors.newFixedThreadPool(4);
        status.setText("Connecting to " + address + ":" + port + "…");
        workers.execute(() -> connect(g));
    }
    private Socket socket(int g) throws IOException {
        Socket s = new Socket(); sockets.add(s);
        s.connect(new InetSocketAddress(address, port), 3000); s.setTcpNoDelay(true); s.setSoTimeout(4000);
        if (g != generation) { s.close(); throw new IOException("Connection cancelled"); }
        return s;
    }
    private void connect(int g) {
        try {
            Socket s = socket(g);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            out.writeInt(MAGIC); out.writeByte(0); out.writeUTF(code); out.flush();
            String session;
            try { session = new DataInputStream(s.getInputStream()).readUTF(); }
            catch (EOFException e) { throw new IOException("Pairing rejected; check the console code"); }
            if (g != generation) return;
            connected = true;
            ui.post(() -> { if (g == generation) {
                status.setText("Connected · " + mode + " · Back to disconnect"); attachDisplay(session, g);
            }});
            workers.execute(() -> video(session, mode, screen, g));
            RemoteInputFilter filter = new RemoteInputFilter();
            out.writeUTF(filter.changedTouches(snapshot())); out.flush();
            while (g == generation && !Thread.currentThread().isInterrupted()) {
                // Event-driven snapshots preserve even taps shorter than one display frame.
                String body = changes.poll(250, TimeUnit.MILLISECONDS);
                out.writeUTF(body == null ? "" : filter.changedTouches(body)); out.flush();
            }
        } catch (Exception e) { failed(g, e); }
    }
    private void changed() {
        String state = snapshot();
        if (!changes.offer(state)) { changes.clear(); changes.offer(state); }
    }
    private synchronized String snapshot() {
        int bits = keys | motion | touchButtons;
        // Keep HOME latched until both buttons are released, avoiding stray Start/Select on release.
        if ((bits & HOME_CHORD) == HOME_CHORD) homeHeld = true;
        else if ((bits & HOME_CHORD) == 0) homeHeld = false;
        boolean home = homeHeld && (bits & HOME_CHORD) == HOME_CHORD;
        if (homeHeld) bits &= ~HOME_CHORD;
        StringBuilder b = new StringBuilder();
        for (int i=0;i<16;i++) b.append("b ").append(BUTTONS[i]).append(' ').append((bits >> i)&1).append('\n');
        b.append("b HOME ").append(home ? 1 : 0).append('\n');
        return b.append("s 0 ").append(lx).append(' ').append(ly).append("\ns 1 ").append(rx).append(' ').append(ry)
                .append('\n').append(touchLine).toString();
    }
    private void failed(int g, Exception e) {
        ui.post(() -> { if (g == generation) { stop(); status.setText("Disconnected: " + e.getMessage() + ". Switch screen to retry, or Back to change address/code."); }});
    }
    private void video(String session, String target, Image image, int g) {
        try (Socket s = socket(g)) {
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(s.getInputStream());
            out.writeInt(MAGIC); out.writeByte(1); out.writeUTF(session); out.writeUTF(target); out.flush();
            while (g == generation && !Thread.currentThread().isInterrupted()) {
                out.writeByte(1); out.flush(); in.readLong(); int n = in.readInt();
                if (n < 0 || n > 8*1024*1024) throw new IOException("Invalid frame size");
                if (n == 0) { Thread.sleep(16); continue; }
                byte[] jpeg = new byte[n]; in.readFully(jpeg);
                Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg,0,n);
                if (bitmap == null) throw new IOException("Invalid image");
                // One pending decoded frame per view, replaced when a newer frame arrives.
                image.offer(bitmap, g);
            }
        } catch (Exception e) { failed(g,e); }
    }
    private void attachDisplay(String session, int g) {
        Display[] choices = displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        if (choices.length == 0) return;
        external = new Presentation(this, choices[0]);
        Image tv = new Image(external.getContext(), false); external.setContentView(tv);
        try { external.show(); workers.execute(() -> video(session,"tv",tv,g)); }
        catch (WindowManager.InvalidDisplayException e) { external = null; }
    }
    @Override public void onDisplayAdded(int id) { if (connected) restart(); }
    @Override public void onDisplayRemoved(int id) { if (connected) restart(); }
    @Override public void onDisplayChanged(int id) {}
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int bit = Pad.button(e.getKeyCode());
        if (bit == 0) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) keys |= bit;
        else if (e.getAction() == KeyEvent.ACTION_UP) keys &= ~bit;
        changed(); return true;
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (!Pad.fromController(e.getSource())) return super.dispatchGenericMotionEvent(e);
        lx=Pad.axis(e.getAxisValue(MotionEvent.AXIS_X))/32767f; ly=Pad.axis(e.getAxisValue(MotionEvent.AXIS_Y))/32767f;
        rx=Pad.axis(e.getAxisValue(MotionEvent.AXIS_Z))/32767f; ry=Pad.axis(e.getAxisValue(MotionEvent.AXIS_RZ))/32767f;
        motion=Pad.fromMotion(e); changed(); return true;
    }
    private final class Image extends View {
        private Bitmap frame, pending;
        private boolean posted;
        private final boolean interactive;
        private final RectF rect = new RectF();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        Image(android.content.Context c, boolean touch) { super(c); interactive=touch; }
        synchronized void offer(Bitmap next, int g) {
            if (g != generation) { next.recycle(); return; }
            if (pending != null) pending.recycle(); pending=next;
            if (!posted) { posted=true; ui.post(() -> {
                synchronized (Image.this) {
                    posted=false;
                    if (frame != null) frame.recycle(); frame=pending; pending=null;
                }
                invalidate();
            }); }
        }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(Color.BLACK);
            if (frame == null) return;
            float scale=Math.min(getWidth()/(float)frame.getWidth(),getHeight()/(float)frame.getHeight());
            float w=frame.getWidth()*scale, h=frame.getHeight()*scale;
            rect.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
            c.drawBitmap(frame,null,rect,paint);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!interactive || rect.width()==0) return false;
            int a=e.getActionMasked();
            int state=a==MotionEvent.ACTION_UP || a==MotionEvent.ACTION_CANCEL ? 0 : a==MotionEvent.ACTION_DOWN ? 1 : 2;
            if (a==MotionEvent.ACTION_DOWN && !rect.contains(e.getX(),e.getY())) return false;
            float x=Math.max(0,Math.min(1,(e.getX()-rect.left)/rect.width()));
            float y=Math.max(0,Math.min(1,(e.getY()-rect.top)/rect.height()));
            touchLine="t " + mode + " " + x + " " + y + " " + state; changed(); return true;
        }
    }
}
