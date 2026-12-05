package wiiuu.net;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class NativeGamepadServerTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] args) throws Exception {
        AtomicBoolean active = new AtomicBoolean();
        BlockingQueue<String> input = new LinkedBlockingQueue<>();
        CountDownLatch released = new CountDownLatch(1);
        NativeGamepadServer.Host host = new NativeGamepadServer.Host() {
            public String pair(String code) throws IOException {
                if (!code.equals("0123")) throw new IOException("wrong code");
                active.set(true); return "session";
            }
            public boolean active(String id) { return active.get() && id.equals("session"); }
            public void input(String id, String body) { input.offer(body); }
            public NativeGamepadServer.Frame frame(String mode,long after) {
                return new NativeGamepadServer.Frame(after+1,new byte[]{1,2,3});
            }
            public void disconnect(String id) { active.set(false); released.countDown(); }
        };
        try (NativeGamepadServer server = new NativeGamepadServer(0,host)) {
            try (Socket bad = socket(server)) {
                DataOutputStream out = hello(bad,0); out.writeUTF("wrong"); out.flush();
                check(bad.getInputStream().read()==-1,"wrong code must close");
                check(!active.get(),"wrong code must not activate");
            }
            try (Socket pad = socket(server)) {
                DataOutputStream out = hello(pad,0); out.writeUTF("0123"); out.flush();
                check(new DataInputStream(pad.getInputStream()).readUTF().equals("session"),"paired session");
                try (Socket video = socket(server)) {
                    DataOutputStream frames = hello(video,1);
                    frames.writeUTF("session"); frames.writeUTF("second"); frames.writeByte(1); frames.flush();
                    DataInputStream images = new DataInputStream(video.getInputStream());
                    check(images.readLong()==1 && images.readInt()==3,"frame envelope");
                    check(images.read()==1 && images.read()==2 && images.read()==3,"frame bytes");
                    // Video is idle while the independent input socket still delivers immediately.
                    out.writeUTF("b A 1\ns 0 0.5 -0.5"); out.flush();
                    check("b A 1\ns 0 0.5 -0.5".equals(input.poll(1,TimeUnit.SECONDS)),"independent input");
                }
                // Oversize payload is rejected before allocation and releases the session.
                out.writeShort(2049); out.flush();
                check(pad.getInputStream().read()==-1,"bounded input");
                check(released.await(1,TimeUnit.SECONDS),"disconnect releases controller");
            }
            try (Socket pad = socket(server)) {
                DataOutputStream out = hello(pad,0); out.writeUTF("0123"); out.flush();
                new DataInputStream(pad.getInputStream()).readUTF();
                Thread.sleep(2300);
                check(pad.getInputStream().read()==-1,"heartbeat timeout");
                check(!active.get(),"timeout releases controller");
            }
            try (Socket video = socket(server)) {
                DataOutputStream out = hello(video,1); out.writeUTF("unknown"); out.writeUTF("tv"); out.flush();
                check(video.getInputStream().read()==-1,"unauthenticated video rejected");
            }
        }
        System.out.println("NativeGamepadServerTest passed");
    }
    private static Socket socket(NativeGamepadServer server) throws IOException {
        Socket s=new Socket("127.0.0.1",server.port()); s.setSoTimeout(4000); return s;
    }
    private static DataOutputStream hello(Socket s,int type) throws IOException {
        DataOutputStream out=new DataOutputStream(s.getOutputStream());
        out.writeInt(NativeGamepadServer.MAGIC); out.writeByte(type); return out;
    }
}
