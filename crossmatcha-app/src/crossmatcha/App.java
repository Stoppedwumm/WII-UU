package crossmatcha;

import wiiuu.core.Config;
import wiiuu.core.MiniJson;
import wiiuu.core.XboxCloudRuntime;
import wiiuu.ui.NativeRtcSession;
import wiiuu.ui.Ui;
import wiiuu.ui.UiTheme;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.event.KeyEvent;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** CrossMatcha: standalone Xbox Cloud Gaming app using the shared WII-UU UI library and RTC player. */
public final class App implements AutoCloseable {
    private record Game(String id,String name) {
        @Override public String toString(){return name;}
    }
    private final Config config=new Config(Config.defaultHome());
    private final Ui ui=new Ui(matchaTheme());
    private final JFrame window=new JFrame("CrossMatcha");
    private final JLabel status=ui.mutedLabel("Checking native Xbox backend...");
    private final JLabel pairing=ui.label("Sign in to browse Xbox Cloud Gaming.");
    private final List<Game> catalog=new ArrayList<>();
    private final JTextField search=ui.textField("",24);
    private final JLabel searchCount=ui.mutedLabel("0 games");
    private final DefaultListModel<Game> games=new DefaultListModel<>();
    private final JList<Game> list=new JList<>(games){
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            if(getModel().getSize()>0)return;
            Graphics2D g=(Graphics2D)graphics.create();
            try{
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                String title=catalog.isEmpty()?"No games yet":"No games match your search";
                String hint=catalog.isEmpty()?"Your cloud games show up here once you're signed in.":"Try a shorter name, or clear the search.";
                g.setFont(App.this.ui.theme().font(Font.BOLD,20));g.setColor(App.this.ui.theme().colour("text"));
                g.drawString(title,(getWidth()-g.getFontMetrics().stringWidth(title))/2,getHeight()/2-6);
                g.setFont(App.this.ui.theme().font(Font.PLAIN,14));g.setColor(App.this.ui.theme().colour("text-dim"));
                g.drawString(hint,(getWidth()-g.getFontMetrics().stringWidth(hint))/2,getHeight()/2+20);
            }finally{g.dispose();}
        }
    };
    private final JButton install=ui.button("Install native backend");
    private final JButton login=ui.primaryButton("Sign in with Microsoft");
    private final JButton refresh=ui.button("Refresh games");
    private final JButton play=ui.primaryButton("Play selected");
    private final JButton stop=ui.button("Stop stream");
    private final JButton logout=ui.button("Sign out");
    private final JCheckBox audio=ui.checkBox("Enable audio",true);
    private volatile Backend backend;
    private volatile NativeRtcSession session;
    private volatile boolean closed;
    private volatile boolean busy;
    private final AtomicBoolean installRequested=new AtomicBoolean();
    private final javax.swing.Timer authTimer;
    private final ConcurrentHashMap<String,Double> buttons=new ConcurrentHashMap<>();
    private String loginCode="";
    private static final String[] BIND_ACTIONS={"A","B","X","Y","DPadUp","DPadDown","DPadLeft","DPadRight","LeftShoulder","RightShoulder","LeftTrigger","RightTrigger","LeftThumb","RightThumb","Menu","View","Nexus","LeftThumbXAxis-","LeftThumbXAxis+","LeftThumbYAxis-","LeftThumbYAxis+","RightThumbXAxis-","RightThumbXAxis+","RightThumbYAxis-","RightThumbYAxis+"};
    private static final int[] DEFAULT_KEYS={KeyEvent.VK_Z,KeyEvent.VK_X,KeyEvent.VK_A,KeyEvent.VK_S,KeyEvent.VK_UP,KeyEvent.VK_DOWN,KeyEvent.VK_LEFT,KeyEvent.VK_RIGHT,KeyEvent.VK_Q,KeyEvent.VK_W,KeyEvent.VK_1,KeyEvent.VK_2,KeyEvent.VK_3,KeyEvent.VK_4,KeyEvent.VK_ENTER,KeyEvent.VK_BACK_SPACE,KeyEvent.VK_HOME,KeyEvent.VK_F,KeyEvent.VK_H,KeyEvent.VK_T,KeyEvent.VK_G,KeyEvent.VK_J,KeyEvent.VK_L,KeyEvent.VK_I,KeyEvent.VK_K};
    private final Path bindingsFile=config.userHome().resolve("crossmatcha-keybinds.properties");
    private volatile Map<Integer,String> bindings=defaultBindings();
    private final KeyEventDispatcher keyboard=this::keyInput;
    private final java.beans.PropertyChangeListener inputFocus=e->buttons.clear();

    private App() {
        loadBindings();
        window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter(){public void windowClosing(WindowEvent e){close();}});
        window.setMinimumSize(new Dimension(690,490));
        JPanel root=ui.page(new BorderLayout(16,16));
        root.setBorder(BorderFactory.createEmptyBorder(24,28,24,28));
        JPanel header=ui.row(new JLabel(new ImageIcon(icon().getScaledInstance(56,56,Image.SCALE_SMOOTH))),
                Box.createHorizontalStrut(2),
                ui.column(2,ui.heading("CrossMatcha"),ui.mutedLabel("Your cloud games, freshly brewed.")));
        root.add(header,BorderLayout.NORTH);
        JPanel center=ui.card(new BorderLayout(10,10));
        JPanel loginRow=ui.column(10,pairing,ui.row(login,install,logout));
        search.getAccessibleContext().setAccessibleName("Search games");
        JLabel searchLabel=ui.label("Search games");
        searchLabel.setLabelFor(search);
        JButton clearSearch=ui.button("Clear");
        clearSearch.addActionListener(e->{search.setText("");search.requestFocusInWindow();});
        JPanel searchRow=ui.panel(new BorderLayout(8,0));
        searchRow.add(searchLabel,BorderLayout.WEST);
        searchRow.add(search,BorderLayout.CENTER);
        searchRow.add(ui.row(clearSearch,searchCount),BorderLayout.EAST);
        center.add(ui.column(12,loginRow,searchRow),BorderLayout.NORTH);
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){filterGames();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){filterGames();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){filterGames();}
        });
        list.setCellRenderer(new GameRow());
        list.setFixedCellHeight(46);
        list.setBackground(ui.theme().colour("card"));
        list.setForeground(ui.theme().colour("text"));
        list.setSelectionBackground(ui.theme().colour("accent"));
        list.setSelectionForeground(ui.theme().onAccent());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane scroll=ui.scrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder(4,0,0,0));
        scroll.setOpaque(false);
        center.add(scroll,BorderLayout.CENTER);
        root.add(center,BorderLayout.CENTER);
        JButton keybinds=ui.button("Controller keybinds");
        keybinds.addActionListener(e->editBindings());
        JPanel footer=ui.column(10,ui.row(refresh,play,stop,audio,keybinds),status);
        root.add(footer,BorderLayout.SOUTH);
        install.addActionListener(e->install());
        login.addActionListener(e->authenticate());
        refresh.addActionListener(e->loadGames());
        play.addActionListener(e->play());
        stop.addActionListener(e->stopStream());
        logout.addActionListener(e->logout());
        list.addListSelectionListener(e->updateControls());
        list.addMouseListener(new java.awt.event.MouseAdapter(){
            @Override public void mouseClicked(java.awt.event.MouseEvent e){if(e.getClickCount()==2)play();}
        });
        window.setContentPane(root);
        window.setSize(920,650);
        window.setLocationRelativeTo(null);
        window.setIconImage(icon());
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyboard);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("activeWindow",inputFocus);
        authTimer=new javax.swing.Timer(3000,e->pollLogin());
        updateControls();
    }

    /** A game in the list: a rounded pill when chosen, like the lists in Choccy Milk. */
    private final class GameRow extends DefaultListCellRenderer {
        private boolean chosen;
        @Override public Component getListCellRendererComponent(JList<?> of,Object value,int index,boolean selected,boolean focus){
            super.getListCellRendererComponent(of,value,index,false,false);
            chosen=selected;
            setOpaque(false);
            setFont(App.this.ui.theme().font(selected?Font.BOLD:Font.PLAIN,16));
            setForeground(selected?App.this.ui.theme().onAccent():App.this.ui.theme().colour("text"));
            setBorder(BorderFactory.createEmptyBorder(0,20,0,20));
            return this;
        }
        @Override protected void paintComponent(Graphics graphics){
            if(chosen){
                Graphics2D g=(Graphics2D)graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(App.this.ui.theme().colour("accent"));
                g.fillRoundRect(0,2,getWidth(),getHeight()-4,getHeight()-4,getHeight()-4);
                g.dispose();
            }
            super.paintComponent(graphics);
        }
    }

    private static UiTheme matchaTheme(){
        Map<String,Color> palette=new java.util.HashMap<>(UiTheme.dark().colours());
        Map<String,Integer> colors=Map.ofEntries(
            Map.entry("accent",0xB8D77B), Map.entry("text",0xF5F2DF),
            Map.entry("text-dim",0xB3C3A4), Map.entry("card",0x24382A),
            Map.entry("button",0x354D34), Map.entry("divider",0x435C3D),
            Map.entry("dot",0x536E45), Map.entry("icon",0xD5E8A6),
            Map.entry("background-top",0x1C3324), Map.entry("background-bottom",0x101D15),
            Map.entry("boot-top",0x1C3324), Map.entry("boot-bottom",0x101D15),
            Map.entry("boot-fade",0x24382A), Map.entry("toast",0xF0354D34),
            Map.entry("outline",0x405C784A), Map.entry("glow",0x24B8D77B),
            Map.entry("accent-glow",0x30B8D77B), Map.entry("stripes",0x08F5F2DF),
            Map.entry("shadow",0x50081009), Map.entry("dim",0xD914251B));
        colors.forEach((role,value)->{if(palette.containsKey(role))palette.put(role,new Color(value, value<0 || value>0xFFFFFF));});
        return new UiTheme(palette,"Nunito",true);
    }

    private static BufferedImage icon(){
        BufferedImage image=new BufferedImage(256,256,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0,0,new Color(0x35573A),0,256,new Color(0x14251B)));
            g.fillRoundRect(5,5,246,246,72,72);
            // steam
            g.setColor(new Color(0xF5F2DF));
            g.setStroke(new BasicStroke(11,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            for(int x:new int[]{100,128,156}){
                var steam=new java.awt.geom.Path2D.Float();
                int top=x==128?40:52;
                steam.moveTo(x,top+42);steam.curveTo(x-13,top+28,x+13,top+14,x,top);
                g.draw(steam);
            }
            // a tea bowl, seen slightly from above, full of matcha
            g.fill(new java.awt.geom.Arc2D.Float(44,54,168,146,180,180,java.awt.geom.Arc2D.CHORD));
            g.fillRoundRect(94,192,68,20,12,12);
            g.fillOval(44,106,168,42);
            g.setColor(new Color(0xB8D77B));g.fillOval(56,112,144,30);
        }finally{g.dispose();}
        return image;
    }
    private void updateControls(){
        boolean ready=backend!=null&&!busy&&!closed;
        boolean playing=session!=null;
        install.setEnabled(!busy&&!playing&&!closed);
        login.setEnabled(ready&&!playing);
        refresh.setEnabled(ready&&!playing);
        logout.setEnabled(ready&&!playing);
        play.setEnabled(ready&&!playing&&list.getSelectedValue()!=null);
        stop.setEnabled(playing);
    }
    private void message(String text){
        SwingUtilities.invokeLater(()->{if(!closed){status.setText(text);updateControls();}});
    }
    private void install(){
        if(busy||session!=null)return;
        busy=true;installRequested.set(true);updateControls();
        XboxCloudRuntime.installNative(config,text->SwingUtilities.invokeLater(()->{
            if(closed)return;
            status.setText(text);
            if(text.startsWith("CrossMatcha backend installed") || text.startsWith("CrossMatcha backend installation failed") || text.startsWith("An Xbox runtime installation")){
                busy=false;installRequested.set(false);
                if(XboxCloudRuntime.nativeReady(config))connect();
            }
            updateControls();
        }));
    }
    private void connect(){
        if(backend!=null||closed||busy)return;
        if(!XboxCloudRuntime.nativeReady(config)){
            message("Install the native backend first. Node.js and npm must be on PATH.");
            return;
        }
        busy=true;updateControls();
        Thread thread=new Thread(()->{
            try{
                XboxCloudRuntime.syncNativeService(config);
                Backend next=new Backend(XboxCloudRuntime.home(config),
                        Files.createDirectories(config.userHome().resolve("xcloud")),this::event);
                SwingUtilities.invokeLater(()->{
                    busy=false;
                    if(closed){next.close();return;}
                    backend=next;
                    message("Xbox backend ready. Sign in to browse games.");
                    call("signedIn",data->{
                        if(Boolean.TRUE.equals(data.get("signedIn"))){pairing.setText("Signed in");loadGames();}
                    });
                });
            }catch(Exception error){SwingUtilities.invokeLater(()->{busy=false;message("Backend unavailable: "+error.getMessage());});}
        },"crossmatcha-connect");
        thread.setDaemon(true);thread.start();
    }
    private void event(Map<String,Object> msg){
        SwingUtilities.invokeLater(()->{
            if(closed)return;
            String name=MiniJson.string(msg.get("event"));
            if("code".equals(name)){
                loginCode=MiniJson.string(msg.get("code"));
                if(loginCode==null||loginCode.isBlank()){message("Microsoft did not return a sign-in code.");return;}
                pairing.setText("Open https://www.microsoft.com/link and enter: "+loginCode);
                authTimer.start();
            }else if("signedIn".equals(name)){authTimer.stop();loginCode="";pairing.setText("Signed in");loadGames();}
            else if("authError".equals(name)){authTimer.stop();message("Microsoft authentication failed: "+msg.get("message"));}
            else if("ended".equals(name)){backend=null;authTimer.stop();message("Xbox service exited. Restart CrossMatcha to reconnect.");}
            else if("streamEnded".equals(name)){stopStream();}
        });
    }
    private void call(String command,Consumer<Map<String,Object>> done){
        Backend target=backend;
        if(target==null){message("Xbox backend is not running.");return;}
        target.call(command).whenComplete((result,error)->SwingUtilities.invokeLater(()->{
            if(closed)return;
            if(error!=null)message(command+" failed: "+error.getMessage());
            else done.accept(result);
        }));
    }
    private void pollLogin(){
        Backend target=backend;
        if(target==null){authTimer.stop();return;}
        call("signedIn",value->{
            if(Boolean.TRUE.equals(value.get("signedIn"))){authTimer.stop();pairing.setText("Signed in");loadGames();}
        });
    }
    private void authenticate(){call("auth",value->message("Waiting for Microsoft device authorization..."));}
    private void filterGames(){
        Game selected=list.getSelectedValue();
        String query=search.getText().strip().toLowerCase(java.util.Locale.ROOT);
        games.clear();
        for(Game game:catalog){
            if(game.name().toLowerCase(java.util.Locale.ROOT).contains(query))games.addElement(game);
        }
        if(selected!=null)list.setSelectedValue(selected,true);
        searchCount.setText(games.size()+" / "+catalog.size()+" games");
        updateControls();
    }
    private void loadGames(){
        if(session!=null)return;
        message("Loading cloud game catalog...");
        call("games",value->{
            List<Game> entries=new ArrayList<>();
            for(Object item:MiniJson.array(value.get("games"))){
                Map<String,Object> row=MiniJson.object(item);
                String id=MiniJson.string(row.get("id")),name=MiniJson.string(row.get("name"));
                if(id!=null&&!id.isBlank()&&name!=null&&!name.isBlank())entries.add(new Game(id,name));
            }
            entries.sort(Comparator.comparing(Game::name,String.CASE_INSENSITIVE_ORDER));
            catalog.clear();catalog.addAll(entries);filterGames();
            message(entries.size()+" playable Xbox Cloud titles.");
        });
    }
    private void logout(){stopStream();call("logout",data->{catalog.clear();filterGames();loginCode="";pairing.setText("Signed out");message("Signed out of Microsoft.");});}
    private void play(){
        if(session!=null||backend==null||list.getSelectedValue()==null)return;
        Game game=list.getSelectedValue();
        try{
            Backend target=backend;
            NativeRtcSession started=NativeRtcSession.open(XboxCloudRuntime.home(config).resolve("java-rtc"),
                    target.port,target.secret,game.id(),audio.isSelected(),this::controllerFrames,
                    ()->{
                        JPanel panel=ui.page(new GridBagLayout());
                        panel.add(ui.column(12, new JLabel(new ImageIcon(icon().getScaledInstance(80,80,Image.SCALE_SMOOTH))), ui.heading("CrossMatcha"), ui.mutedLabel("Brewing your stream...")));return panel;
                    });
            session=started;
            message("Launching "+game.name()+" with native RTC...");
            started.finished().whenComplete((ignored,error)->SwingUtilities.invokeLater(()->{
                if(session!=started)return;
                session=null;buttons.clear();
                message(error==null?"Stream closed.":"Stream failed: "+error.getMessage());
                updateControls();
            }));
        }catch(Exception error){message("Native RTC unavailable: "+error.getMessage());}
        updateControls();
    }
    private static Map<Integer,String> defaultBindings(){
        Map<Integer,String> result=new java.util.LinkedHashMap<>();
        for(int i=0;i<BIND_ACTIONS.length;i++)result.put(DEFAULT_KEYS[i],BIND_ACTIONS[i]);
        return Map.copyOf(result);
    }
    private void loadBindings(){
        if(!Files.isRegularFile(bindingsFile))return;
        java.util.Properties p=new java.util.Properties();
        try(InputStream in=Files.newInputStream(bindingsFile)){
            p.load(in);
            Map<Integer,String> result=new java.util.LinkedHashMap<>();
            for(String action:BIND_ACTIONS){
                int key=Integer.parseInt(p.getProperty(action,"0"));
                if(key>0 && result.putIfAbsent(key,action)!=null)throw new IOException("Duplicate key");
            }
            bindings=Map.copyOf(result);
        }catch(Exception ignored){bindings=defaultBindings();}
    }
    private void editBindings(){
        if(session!=null){message("Stop the stream before editing controller keybinds.");return;}
        JDialog dialog=new JDialog(window,"Controller keybinds",true);
        JPanel content=ui.page(new BorderLayout(12,12));
        content.setBorder(BorderFactory.createEmptyBorder(18,18,18,18));
        JPanel rows=ui.panel(new GridLayout(0,3,8,6));
        Map<String,Integer> draft=new java.util.LinkedHashMap<>();
        bindings.forEach((key,action)->draft.put(action,key));
        Map<String,JButton> controls=new java.util.LinkedHashMap<>();
        JLabel hint=ui.mutedLabel("Select a binding, then press a key. Each key maps to one action.");
        for(String action:BIND_ACTIONS){
            JLabel label=ui.label(action);
            JButton capture=ui.button(draft.containsKey(action)?KeyEvent.getKeyText(draft.get(action)):"Unbound");
            JButton clear=ui.button("Clear");
            controls.put(action,capture);
            capture.addActionListener(e->{
                capture.setText("Press a key...");
                KeyEventDispatcher listener=new KeyEventDispatcher(){
                    public boolean dispatchKeyEvent(KeyEvent event){
                        if(event.getID()!=KeyEvent.KEY_PRESSED)return false;
                        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(this);
                        int key=event.getKeyCode();
                        if(key!=KeyEvent.VK_ESCAPE){
                            draft.entrySet().removeIf(entry->entry.getValue()==key);
                            draft.put(action,key);
                        }
                        controls.forEach((a,b)->b.setText(draft.containsKey(a)?KeyEvent.getKeyText(draft.get(a)):"Unbound"));
                        return true;
                    }
                };
                KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(listener);
                dialog.addWindowListener(new WindowAdapter(){public void windowClosed(WindowEvent e){KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(listener);}});
            });
            clear.addActionListener(e->{draft.remove(action);capture.setText("Unbound");});
            rows.add(label);rows.add(capture);rows.add(clear);
        }
        JButton reset=ui.button("Reset defaults"),cancel=ui.button("Cancel"),save=ui.primaryButton("Save");
        reset.addActionListener(e->{draft.clear();defaultBindings().forEach((key,action)->draft.put(action,key));controls.forEach((a,b)->b.setText(KeyEvent.getKeyText(draft.get(a))));});
        cancel.addActionListener(e->dialog.dispose());
        save.addActionListener(e->{
            java.util.Properties p=new java.util.Properties();
            draft.forEach((action,key)->p.setProperty(action,Integer.toString(key)));
            try{
                Files.createDirectories(bindingsFile.getParent());
                try(OutputStream out=Files.newOutputStream(bindingsFile)){p.store(out,"CrossMatcha controller keybinds");}
                Map<Integer,String> next=new java.util.LinkedHashMap<>();
                draft.forEach((action,key)->next.put(key,action));
                bindings=Map.copyOf(next);buttons.clear();dialog.dispose();
            }catch(IOException error){hint.setText("Could not save: "+error.getMessage());}
        });
        content.add(hint,BorderLayout.NORTH);
        content.add(ui.scrollPane(rows),BorderLayout.CENTER);
        content.add(ui.row(reset,cancel,save),BorderLayout.SOUTH);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(content);dialog.setSize(650,560);dialog.setLocationRelativeTo(window);dialog.setVisible(true);
    }
    private boolean keyInput(KeyEvent event) {
        if(closed || session==null || !isStreamWindow(event))return false;
        String button=bindings.get(event.getKeyCode());
        if(button==null)return false;
        if(event.getID()==KeyEvent.KEY_PRESSED)buttons.put(button,1.0);
        else if(event.getID()==KeyEvent.KEY_RELEASED)buttons.remove(button);
        return true;
    }
    private boolean isStreamWindow(KeyEvent event){
        if(event.getComponent()==null)return false;
        Window owner=SwingUtilities.getWindowAncestor(event.getComponent());
        return owner instanceof JFrame frame && frame.getTitle().startsWith("WII-UU Xbox Cloud Player");
    }
    /** Keyboard controller frames for the native RTC data channel. */
    private List<Map<String,Object>> controllerFrames(){
        Map<String,Object> frame=new java.util.LinkedHashMap<>();
        frame.put("GamepadIndex",0);
        for(String key:List.of("Nexus","Menu","View","A","B","X","Y","DPadUp","DPadDown","DPadLeft","DPadRight","LeftShoulder","RightShoulder","LeftThumb","RightThumb","LeftTrigger","RightTrigger",
                "LeftThumbXAxis","LeftThumbYAxis","RightThumbXAxis","RightThumbYAxis"))frame.put(key,key.endsWith("Axis")?buttons.getOrDefault(key+"+",0.0)-buttons.getOrDefault(key+"-",0.0):buttons.getOrDefault(key,0.0));
        return List.of(frame);
    }
    private void stopStream(){NativeRtcSession current=session;if(current!=null){current.close();message("Stopping native stream...");}}
    public void close(){
        if(closed)return;
        closed=true;authTimer.stop();KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyboard);KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener("activeWindow",inputFocus);buttons.clear();stopStream();
        Backend target=backend;
        if(target!=null){
            NativeRtcSession current=session;
            if(current!=null)current.finished().whenComplete((ignored,error)->target.close());
            else target.close();
        }
        window.dispose();
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--write-icon")){
            ImageIO.write(icon(),"png",Path.of(args[1]).toFile());return;
        }
        if(args.length!=0){System.err.println("Usage: java -jar CrossMatcha.jar [--write-icon FILE]");return;}
        SwingUtilities.invokeLater(()->{
            App app=new App();app.window.setVisible(true);app.connect();
        });
    }
    private static final class Backend implements AutoCloseable {
        private final Process process;
        private final BufferedWriter writer;
        private final AtomicInteger seq=new AtomicInteger();
        private final ConcurrentHashMap<Integer,CompletableFuture<Map<String,Object>>> pending=new ConcurrentHashMap<>();
        private final Consumer<Map<String,Object>> events;
        private volatile int port;
        private volatile String secret;
        private final CompletableFuture<Void> ready=new CompletableFuture<>();
        Backend(Path root,Path user,Consumer<Map<String,Object>> events)throws Exception{
            this.events=events;
            process=new ProcessBuilder("node",root.resolve("service.cjs").toString(),root.toString(),user.toString())
                    .directory(root.toFile()).redirectError(ProcessBuilder.Redirect.appendTo(root.resolve("backend.log").toFile())).start();
            writer=new BufferedWriter(new OutputStreamWriter(process.getOutputStream(),StandardCharsets.UTF_8));
            Thread reader=new Thread(this::read,"crossmatcha-backend-reader");reader.setDaemon(true);reader.start();
            try{ready.get(15,TimeUnit.SECONDS);}catch(Exception e){close();throw new IOException("Backend handshake failed, see backend.log",e);}
        }
        private void read(){
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8))){
                String line;
                while((line=reader.readLine())!=null){
                    Map<String,Object> msg;
                    try{msg=MiniJson.object(MiniJson.parse(line));}catch(RuntimeException ignored){continue;}
                    if("ready".equals(msg.get("event"))){
                        Double n=MiniJson.number(msg.get("port"));
                        port=n==null?0:n.intValue();secret=MiniJson.string(msg.get("secret"));
                        if(port>0&&secret!=null&&secret.matches("[a-f0-9]{64}"))ready.complete(null);
                        else ready.completeExceptionally(new IOException("Invalid backend handshake"));
                    }else{
                        Double id=MiniJson.number(msg.get("id"));
                        if(id!=null){
                            CompletableFuture<Map<String,Object>> f=pending.remove(id.intValue());
                            if(f!=null){
                                if(Boolean.TRUE.equals(msg.get("ok")))f.complete(MiniJson.object(msg.get("result")));
                                else f.completeExceptionally(new IOException(String.valueOf(msg.getOrDefault("error","Xbox request failed"))));
                            }
                        }else events.accept(msg);
                    }
                }
            }catch(IOException ignored){}
            finally{
                ready.completeExceptionally(new IOException("Backend exited"));
                pending.forEach((id,f)->f.completeExceptionally(new IOException("Backend exited")));
                pending.clear();events.accept(Map.of("event","ended"));
            }
        }
        synchronized CompletableFuture<Map<String,Object>> call(String command){
            CompletableFuture<Map<String,Object>> f=new CompletableFuture<>();
            if(!List.of("auth","games","signedIn","logout","stop").contains(command)){
                f.completeExceptionally(new IllegalArgumentException("Invalid backend command"));return f;
            }
            int id=seq.incrementAndGet();pending.put(id,f);
            try{writer.write("{\"id\":"+id+",\"cmd\":\""+command+"\"}\n");writer.flush();}
            catch(IOException e){pending.remove(id);f.completeExceptionally(e);}
            return f.orTimeout(75,TimeUnit.SECONDS);
        }
        public void close(){process.destroy();if(process.isAlive())process.destroyForcibly();}
    }
}
