package wiiuu.net;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Exercises real JDK HTTP, keep-alive, streaming, and WGP1 through the same public socket. */
public final class SharedGamepadPortTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        AtomicBoolean active = new AtomicBoolean();
        BlockingQueue<String> inputs = new LinkedBlockingQueue<>();
        NativeGamepadServer.Host host = new NativeGamepadServer.Host() {
            public String pair(String code) throws IOException {
                if (!code.equals("0123")) throw new IOException("wrong code");
                active.set(true); return "session";
            }
            public boolean active(String id) { return active.get() && id.equals("session"); }
            public void input(String id, String body) { inputs.offer(body); }
            public NativeGamepadServer.Frame frame(String mode, long after) {
                return new NativeGamepadServer.Frame(after + 1, new byte[]{1,2,3});
            }
            public void disconnect(String id) { active.set(false); }
        };
        HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        AtomicReference<SharedGamepadPort> front = new AtomicReference<>();
        AtomicReference<InetSocketAddress> observed = new AtomicReference<>();
        http.createContext("/", ex -> {
            try (ex) {
                observed.set(front.get().origin(ex.getRemoteAddress()));
                byte[] body = ex.getRequestURI().getPath().equals("/stream") ? new byte[256*1024]
                        : (ex.getRequestMethod() + ":" + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, 0); // chunked transfer, as for live streams
                ex.getResponseBody().write(body);
            }
        });
        http.start();
        try (NativeGamepadServer nativeServer = new NativeGamepadServer(host);
             SharedGamepadPort shared = new SharedGamepadPort(0, http.getAddress(), nativeServer::accept)) {
            front.set(shared); shared.start();
            check(nativeServer.port() == -1, "native transport must not bind another listening port");
            HttpClient browser = HttpClient.newHttpClient();
            URI uri = URI.create("http://127.0.0.1:" + shared.port() + "/");
            check(browser.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString()).body().equals("GET:"), "browser GET");
            try (Socket control = socket(shared.port())) {
                DataOutputStream out = new DataOutputStream(control.getOutputStream());
                // Fragmented magic must still be detected without losing any bytes.
                out.writeByte('W'); out.flush(); out.write(new byte[]{'G','P','1'});
                out.writeByte(0); out.writeUTF("0123"); out.flush();
                check(new DataInputStream(control.getInputStream()).readUTF().equals("session"), "native pairing on HTTP port");
                out.writeUTF("b A 1"); out.flush();
                check("b A 1".equals(inputs.poll(1, TimeUnit.SECONDS)), "native input");
                var post = HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofString("hello")).build();
                check(browser.send(post, HttpResponse.BodyHandlers.ofString()).body().equals("POST:hello"), "HTTP remains available with native client connected");
                check(browser.send(HttpRequest.newBuilder(uri.resolve("/stream")).build(), HttpResponse.BodyHandlers.ofByteArray()).body().length == 256*1024, "chunked stream is not truncated");
                try (Socket video = socket(shared.port())) {
                    DataOutputStream request = new DataOutputStream(video.getOutputStream());
                    request.writeInt(NativeGamepadServer.MAGIC); request.writeByte(1);
                    request.writeUTF("session"); request.writeUTF("second"); request.writeByte(1); request.flush();
                    DataInputStream image = new DataInputStream(video.getInputStream());
                    check(image.readLong() == 1 && image.readInt() == 3 && image.readNBytes(3).length == 3, "native video on the same port");
                }
            }
            // HTTP/1.1 keep-alive and the real source port survive the loopback forwarding hop.
            try (Socket keepAlive = socket(shared.port())) {
                for (int i=0; i<2; i++) {
                    keepAlive.getOutputStream().write(("GET / HTTP/1.1\r\nHost: localhost\r\nX-Forwarded-For: 192.0.2.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    keepAlive.getOutputStream().flush();
                    ByteArrayOutputStream response = new ByteArrayOutputStream();
                    while (!response.toString(StandardCharsets.US_ASCII).endsWith("0\r\n\r\n")) {
                        int next = keepAlive.getInputStream().read();
                        check(next >= 0, "HTTP response ended prematurely"); response.write(next);
                    }
                    check(response.toString(StandardCharsets.US_ASCII).startsWith("HTTP/1.1 200"), "keep-alive response " + i);
                    check(observed.get().getPort() == keepAlive.getLocalPort(), "preserve true peer address for console linking");
                }
            }
            try (Socket half = socket(shared.port())) {
                half.getOutputStream().write("GET / HTTP/1.0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                half.shutdownOutput();
                String reply = new String(half.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
                check(reply.contains("GET:"), "half-close drains response: " + reply);
            }
            // Disabled native mode closes WGP1 while retaining browser support.
            try (SharedGamepadPort webOnly = new SharedGamepadPort(0, http.getAddress(), null)) {
                front.set(webOnly); webOnly.start();
                URI web = URI.create("http://127.0.0.1:" + webOnly.port() + "/");
                check(browser.send(HttpRequest.newBuilder(web).GET().build(), HttpResponse.BodyHandlers.ofString()).body().equals("GET:"), "browser works with native disabled");
                try (Socket s = socket(webOnly.port())) {
                    new DataOutputStream(s.getOutputStream()).writeInt(NativeGamepadServer.MAGIC);
                    check(s.getInputStream().read() == -1, "disabled native protocol closes cleanly");
                }
            }
        } finally { http.stop(0); }
        System.out.println("SharedGamepadPortTest passed");
    }
    private static Socket socket(int port) throws IOException {
        Socket s = new Socket("127.0.0.1", port); s.setSoTimeout(4000); return s;
    }
}
