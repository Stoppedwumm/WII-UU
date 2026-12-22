package wiiuu.ui;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Keeps one native library classloader per JVM. Reloading JNI under another
 * classloader can fail or crash, so updating the optional module needs a restart. */
public final class NativeRtcSession implements AutoCloseable {
    private static URLClassLoader loader;
    private static Path loadedRoot;
    private static CompletableFuture<Void> active;
    private final Runnable stop;
    private final CompletableFuture<Void> finished;
    private final AtomicInteger volume;
    private final CompletableFuture<java.awt.Window> window;
    private NativeRtcSession(Runnable stop,CompletableFuture<Void> finished, AtomicInteger volume,
            CompletableFuture<java.awt.Window> window){
        this.stop=stop;this.finished=finished;
        this.volume=volume;this.window=window;
    }
    public static synchronized NativeRtcSession open(Path root,int port,String secret,String title,boolean audio,
            Supplier<List<Map<String,Object>>> frames,Supplier<javax.swing.JComponent> loadingFactory)throws IOException {
        if(active!=null&&!active.isDone())throw new IOException("Another Java RTC session is still stopping");
        root=root.toAbsolutePath().normalize();
        if(loader!=null&&!root.equals(loadedRoot))throw new IOException("Restart WII-UU after moving the RTC runtime");
        if(loader==null){
            List<URL> urls;
            if(NativeRtcBundle.present()){
                urls=NativeRtcBundle.extract(root);
            }else{
                // Development-only JDK builds and the offline classloader fixture.
                Path jar=root.resolve("java-rtc.jar"),dependencies=root.resolve("dependency");
                if(!Files.isRegularFile(jar)||!Files.isDirectory(dependencies))throw new IOException("Java RTC not bundled in this development build");
                urls=new ArrayList<>();
                urls.add(jar.toUri().toURL());
                try(var files=Files.list(dependencies)){
                    for(Path file:files.filter(p->Files.isRegularFile(p)&&p.getFileName().toString().endsWith(".jar")).sorted().toList())urls.add(file.toUri().toURL());
                }
            }
            loader=new URLClassLoader(urls.toArray(URL[]::new),NativeRtcSession.class.getClassLoader());
            loadedRoot=root;
        }
        try{
            Class<?> type=Class.forName("wiiuu.xcloud.NativeRtcPlayer",true,loader);
            CompletableFuture<Void> done=new CompletableFuture<>();
            Runnable stop;
            AtomicInteger volume = new AtomicInteger(100);
            CompletableFuture<java.awt.Window> window = new CompletableFuture<>();
            try {
                stop = (Runnable) type.getMethod("openWithVolume", int.class, String.class, String.class, boolean.class,
                        Supplier.class, CompletableFuture.class, Supplier.class,
                        java.util.function.IntSupplier.class, java.util.function.Consumer.class)
                        .invoke(null, port, secret, title, audio, frames, done, loadingFactory,
                                (java.util.function.IntSupplier) volume::get,
                                (java.util.function.Consumer<java.awt.Window>) window::complete);
            } catch (NoSuchMethodException oldRuntime) {
                stop = (Runnable) type.getMethod("open", int.class, String.class, String.class, boolean.class,
                        Supplier.class, CompletableFuture.class, Supplier.class)
                        .invoke(null, port, secret, title, audio, frames, done, loadingFactory);
                volume = null;
            }
            active=done;
            return new NativeRtcSession(stop,done,volume,window);
        }catch(ReflectiveOperationException|LinkageError e){
            throw new IOException("Cannot load Java RTC runtime; rebuild it and restart WII-UU",e);
        }
    }
    public CompletableFuture<Void> finished(){return finished;}
    boolean changeVolume(int delta, java.util.function.BiConsumer<java.awt.Window, Integer> overlay) {
        if (volume == null) return false;
        int level = volume.updateAndGet(previous -> Math.max(0, Math.min(100, previous + delta)));
        java.awt.Window player = window.getNow(null);
        if (player != null) overlay.accept(player, level);
        return true;
    }
    public void close(){stop.run();}
}
