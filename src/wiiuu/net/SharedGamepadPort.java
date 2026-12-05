package wiiuu.net;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.Set;
import java.util.concurrent.*;

/** One public listener: WGP1 goes directly to native input, other traffic to the loopback HTTP server. */
public final class SharedGamepadPort implements AutoCloseable {
    @FunctionalInterface public interface NativeHandler {
        void accept(Socket socket, InputStream input) throws IOException;
    }
    private final ServerSocket listener;
    private final InetSocketAddress http;
    private final NativeHandler nativeHandler;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<InetSocketAddress, InetSocketAddress> origins = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(128);
    private final ExecutorService workers = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "gamepad-port"); t.setDaemon(true); return t;
    });
    private volatile boolean closed;

    public SharedGamepadPort(int port, InetSocketAddress http, NativeHandler nativeHandler) throws IOException {
        this.http = http; this.nativeHandler = nativeHandler;
        listener = new ServerSocket(port);
    }
    public void start() {
        Thread t = new Thread(this::accept, "gamepad-port-accept"); t.setDaemon(true); t.start();
    }
    public int port() { return listener.getLocalPort(); }
    /** Resolve the socket's true origin; never trust a client-supplied forwarding header. */
    public InetSocketAddress origin(InetSocketAddress backendPeer) throws IOException {
        InetSocketAddress source = origins.get(backendPeer);
        if (source == null) throw new IOException("HTTP connection has closed");
        return source;
    }
    private void accept() {
        while (!closed) {
            try {
                Socket socket = listener.accept();
                if (closed || !slots.tryAcquire()) { socket.close(); continue; }
                sockets.add(socket);
                try { workers.execute(() -> route(socket)); }
                catch (RejectedExecutionException e) {
                    sockets.remove(socket); slots.release(); socket.close();
                }
            } catch (IOException e) { if (!closed) close(); }
        }
    }
    private void route(Socket socket) {
        Socket backend = null;
        InetSocketAddress key = null;
        boolean handedOff = false;
        try {
            socket.setTcpNoDelay(true); socket.setSoTimeout(2000);
            PushbackInputStream input = new PushbackInputStream(socket.getInputStream(), 4);
            byte[] prefix = input.readNBytes(4);
            if (prefix.length != 4) return;
            input.unread(prefix);
            if (ByteBuffer.wrap(prefix).getInt() == NativeGamepadServer.MAGIC) {
                if (nativeHandler != null) { nativeHandler.accept(socket, input); handedOff = true; }
                return;
            }
            // HTTP remains on the existing JDK implementation, including keep-alive and streams.
            socket.setSoTimeout(0);
            backend = new Socket(); sockets.add(backend);
            backend.connect(http, 2000); backend.setTcpNoDelay(true);
            key = (InetSocketAddress) backend.getLocalSocketAddress();
            origins.put(key, (InetSocketAddress)socket.getRemoteSocketAddress());
            Socket target = backend;
            Future<?> response = workers.submit(() -> {
                try { target.getInputStream().transferTo(socket.getOutputStream()); }
                catch (IOException ignored) {}
                finally { closeSocket(socket); closeSocket(target); }
            });
            input.transferTo(backend.getOutputStream());
            // A client may half-close its request while still expecting the complete response.
            // The JDK HTTP server may discard an in-flight reply if its input is shut down.
            // HTTP framing already delimits the request; allow the reply to drain first.
            response.get(30, TimeUnit.SECONDS);
        } catch (IOException | ExecutionException | TimeoutException ignored) {
        } catch (InterruptedException e) { Thread.currentThread().interrupt();
        } finally {
            if (key != null) origins.remove(key);
            if (backend != null) { closeSocket(backend); sockets.remove(backend); }
            if (!handedOff) closeSocket(socket);
            sockets.remove(socket); slots.release();
        }
    }
    private static void closeSocket(Socket socket) { try { socket.close(); } catch (IOException ignored) {} }
    @Override public void close() {
        closed = true;
        try { listener.close(); } catch (IOException ignored) {}
        sockets.forEach(SharedGamepadPort::closeSocket);
        workers.shutdownNow();
    }
}
