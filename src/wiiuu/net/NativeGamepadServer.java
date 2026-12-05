package wiiuu.net;

import java.io.*;
import java.net.*;
import java.util.Set;
import java.util.concurrent.*;

/** WGP1: bounded, persistent binary LAN transport. Video never blocks the input socket. */
public final class NativeGamepadServer implements AutoCloseable {
    public static final int MAGIC = 0x57475031;
    public record Frame(long sequence, byte[] jpeg) {}
    public interface Host {
        String pair(String code) throws IOException;
        boolean active(String session);
        void input(String session, String lines);
        Frame frame(String mode, long after) throws InterruptedException;
        void disconnect(String session);
    }
    private final Host host;
    private final ServerSocket server;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newFixedThreadPool(24, r -> {
        Thread t = new Thread(r, "native-gamepad"); t.setDaemon(true); return t;
    });
    private final Semaphore slots = new Semaphore(24);
    private volatile boolean closed;

    /** Receives sockets from the shared HTTP/native listener without binding a second port. */
    public NativeGamepadServer(Host host) {
        this.host = host; this.server = null;
    }
    public NativeGamepadServer(int port, Host host) throws IOException {
        this.host = host;
        server = new ServerSocket(port);
        Thread accept = new Thread(this::accept, "native-gamepad-accept");
        accept.setDaemon(true); accept.start();
    }
    public int port() { return server == null ? -1 : server.getLocalPort(); }
    private void accept() {
        while (!closed) {
            try {
                Socket s = server.accept();
                accept(s, s.getInputStream());
            } catch (IOException e) { if (!closed) close(); }
        }
    }
    public void accept(Socket s, InputStream input) throws IOException {
        if (closed || !slots.tryAcquire()) { s.close(); return; }
        sockets.add(s);
        try { workers.execute(() -> serve(s, input)); }
        catch (RejectedExecutionException e) {
            sockets.remove(s); slots.release(); s.close();
        }
    }
    private void serve(Socket s, InputStream input) {
        String session = null;
        boolean control = false;
        try (s) {
            s.setTcpNoDelay(true); s.setSoTimeout(2000);
            DataInputStream in = new DataInputStream(input);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            if (in.readInt() != MAGIC) return;
            int type = in.readUnsignedByte();
            if (type == 0) {
                control = true;
                session = host.pair(readText(in, 16));
                out.writeUTF(session); out.flush();
                while (!closed) {
                    String body = readText(in, 2048);
                    if (!host.active(session)) break;
                    host.input(session, body);
                }
            } else if (type == 1) {
                session = readText(in, 64);
                String mode = readText(in, 6);
                if (!mode.equals("tv") && !mode.equals("second")) return;
                long after = 0;
                while (!closed && host.active(session)) {
                    // Pull one latest frame at a time; no unbounded video backlog.
                    if (in.readUnsignedByte() != 1) return;
                    Frame f = host.frame(mode, after);
                    out.writeLong(f == null ? after : f.sequence());
                    out.writeInt(f == null ? 0 : f.jpeg().length);
                    if (f != null) { out.write(f.jpeg()); after = f.sequence(); }
                    out.flush();
                }
            }
        } catch (IOException ignored) {
        } catch (InterruptedException e) { Thread.currentThread().interrupt();
        } finally {
            if (control && session != null) host.disconnect(session);
            sockets.remove(s); slots.release();
        }
    }
    private static String readText(DataInputStream in, int max) throws IOException {
        // Bound before allocation (modified UTF-8, like DataOutputStream.writeUTF).
        int size = in.readUnsignedShort();
        if (size > max) throw new IOException("Oversize message");
        byte[] bytes = new byte[size + 2]; bytes[0] = (byte)(size >>> 8); bytes[1] = (byte)size;
        in.readFully(bytes, 2, size);
        return new DataInputStream(new ByteArrayInputStream(bytes)).readUTF();
    }
    @Override public void close() {
        closed = true;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        for (Socket s : sockets) try { s.close(); } catch (IOException ignored) {}
        workers.shutdownNow();
    }
}
