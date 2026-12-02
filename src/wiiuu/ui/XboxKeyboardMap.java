package wiiuu.ui;

import wiiuu.core.Config;
import java.util.*;

/** Browser KeyboardEvent.code bindings shared by the settings and Xbox launcher. */
final class XboxKeyboardMap {
    private static final Map<String,String> DEFAULTS;
    private static final List<String> INPUTS;
    static {
        Map<String,String> d = new LinkedHashMap<>();
        String[] targets = {"MoveUp","MoveDown","MoveLeft","MoveRight","A","B","X","Y","LeftShoulder","RightShoulder",
                "LeftTrigger","RightTrigger","View","Menu","LeftThumb","RightThumb","DPadUp","DPadDown","DPadLeft","DPadRight","Nexus"};
        String[] values = {"KeyW","KeyS","KeyA","KeyD","Space","KeyC","KeyR","KeyF","KeyQ","KeyE","Mouse2","Mouse0","Tab","Enter",
                "ShiftLeft","ControlLeft","ArrowUp","ArrowDown","ArrowLeft","ArrowRight","None"};
        for (int i=0;i<targets.length;i++) d.put(targets[i],values[i]);
        DEFAULTS = Collections.unmodifiableMap(d);
        List<String> inputs = new ArrayList<>(List.of("None","Mouse0","Mouse1","Mouse2","Mouse3","Mouse4","Space","Enter","Tab",
                "ShiftLeft","ShiftRight","ControlLeft","ControlRight","AltLeft","AltRight","ArrowUp","ArrowDown","ArrowLeft","ArrowRight",
                "Backspace","Delete","Insert","Home","End","PageUp","PageDown","Comma","Period","Slash","Semicolon","Quote","BracketLeft","BracketRight","Backslash","Minus","Equal","Backquote"));
        for(char ch='A';ch<='Z';ch++) inputs.add("Key"+ch);
        for(int i=0;i<=9;i++){inputs.add("Digit"+i);inputs.add("Numpad"+i);}
        INPUTS=List.copyOf(inputs);
    }
    static Map<String,String> defaults(){return DEFAULTS;}
    static List<String> inputs(){return INPUTS;}
    static String binding(Config config,String target){
        String fallback=DEFAULTS.get(target);
        String value=config.get("xcloud.bind."+target,fallback);
        return INPUTS.contains(value)?value:fallback;
    }
    static String label(String target){
        return target.replaceAll("([a-z])([A-Z])","$1 $2");
    }
    static String serialized(Config config){
        List<String> bindings=new ArrayList<>();
        for(String target:DEFAULTS.keySet())bindings.add(target+":"+binding(config,target));
        return String.join(",",bindings);
    }
    static final class NativeInput implements AutoCloseable {
        private final Map<String,String> mappings=new LinkedHashMap<>();
        private final Set<String> held=java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final java.awt.KeyboardFocusManager manager=java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager();
        private final java.awt.KeyEventDispatcher dispatcher=this::key;
        private final java.beans.PropertyChangeListener focus=e->held.clear();
        private final java.awt.event.AWTEventListener mouse=e->{
            if(e instanceof java.awt.event.MouseEvent m && active()){
                String code=switch(m.getButton()){case 1->"Mouse0";case 2->"Mouse1";case 3->"Mouse2";case 4->"Mouse3";case 5->"Mouse4";default->"";};
                if(m.getID()==java.awt.event.MouseEvent.MOUSE_PRESSED)held.add(code);
                if(m.getID()==java.awt.event.MouseEvent.MOUSE_RELEASED)held.remove(code);
            }
        };
        NativeInput(Config config){
            DEFAULTS.keySet().forEach(target->mappings.put(target,binding(config,target)));
            manager.addKeyEventDispatcher(dispatcher);
            manager.addPropertyChangeListener("activeWindow",focus);
            java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(mouse,java.awt.AWTEvent.MOUSE_EVENT_MASK);
        }
        private boolean active(){
            return manager.getActiveWindow() instanceof javax.swing.JFrame f && f.getTitle().startsWith("WII-UU Xbox Cloud Player");
        }
        private boolean key(java.awt.event.KeyEvent e){
            if(!active())return false;
            String code=code(e);
            if(!mappings.containsValue(code))return false;
            if(e.getID()==java.awt.event.KeyEvent.KEY_PRESSED)held.add(code);
            else if(e.getID()==java.awt.event.KeyEvent.KEY_RELEASED)held.remove(code);
            return true;
        }
        private static String code(java.awt.event.KeyEvent e){
            int k=e.getKeyCode();
            if(k>=65&&k<=90)return "Key"+(char)k;
            if(k>=48&&k<=57)return "Digit"+(char)k;
            if(k>=96&&k<=105)return "Numpad"+(k-96);
            String side=e.getKeyLocation()==java.awt.event.KeyEvent.KEY_LOCATION_RIGHT?"Right":"Left";
            return switch(k){
                case 16->"Shift"+side;case 17->"Control"+side;case 18->"Alt"+side;
                case 32->"Space";case 10->"Enter";case 9->"Tab";case 8->"Backspace";
                case 37->"ArrowLeft";case 38->"ArrowUp";case 39->"ArrowRight";case 40->"ArrowDown";
                case 127->"Delete";case 155->"Insert";case 36->"Home";case 35->"End";case 33->"PageUp";case 34->"PageDown";
                case 44->"Comma";case 46->"Period";case 47->"Slash";case 59->"Semicolon";case 222->"Quote";
                case 91->"BracketLeft";case 93->"BracketRight";case 92->"Backslash";case 45->"Minus";case 61->"Equal";case 192->"Backquote";
                default->"None";
            };
        }
        private double value(String target){String code=mappings.get(target);return code!=null&&!code.equals("None")&&held.contains(code)?1:0;}
        List<Map<String,Object>> frames(List<Map<String,Object>> physical){
            List<Map<String,Object>> result=new ArrayList<>(physical==null?List.of():physical);
            Map<String,Object> frame=new LinkedHashMap<>();
            int index=-1;
            for(int i=0;i<result.size();i++)if(result.get(i).get("GamepadIndex") instanceof Number n&&n.intValue()==0){index=i;frame.putAll(result.get(i));break;}
            frame.put("GamepadIndex",0);
            for(String target:DEFAULTS.keySet())if(!target.startsWith("Move"))merge(frame,target,value(target));
            merge(frame,"LeftThumbXAxis",value("MoveRight")-value("MoveLeft"));
            merge(frame,"LeftThumbYAxis",value("MoveDown")-value("MoveUp"));
            if(index<0)result.add(frame);else result.set(index,frame);
            return result;
        }
        private static void merge(Map<String,Object> frame,String key,double value){
            double existing=frame.get(key) instanceof Number n?n.doubleValue():0;
            frame.put(key,Math.abs(value)>Math.abs(existing)?value:existing);
        }
        public void close(){manager.removeKeyEventDispatcher(dispatcher);manager.removePropertyChangeListener("activeWindow",focus);java.awt.Toolkit.getDefaultToolkit().removeAWTEventListener(mouse);held.clear();}
    }
    static int sensitivity(Config config){return Math.max(10,Math.min(300,config.getInt("xcloud.mouseSensitivity",100)));}
}
