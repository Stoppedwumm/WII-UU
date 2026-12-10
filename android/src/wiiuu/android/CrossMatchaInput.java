package wiiuu.android;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.InputDevice;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Xbox input V9 wire format, shared in semantics with desktop CrossMatcha. */
final class CrossMatchaInput {
    private static final int[] KEYS={KeyEvent.KEYCODE_BUTTON_MODE,KeyEvent.KEYCODE_BUTTON_START,KeyEvent.KEYCODE_BUTTON_SELECT,KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_BUTTON_B,KeyEvent.KEYCODE_BUTTON_X,KeyEvent.KEYCODE_BUTTON_Y,KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_BUTTON_L1,KeyEvent.KEYCODE_BUTTON_R1,KeyEvent.KEYCODE_BUTTON_THUMBL,KeyEvent.KEYCODE_BUTTON_THUMBR};
    private int buttons,hat,sequence,touchButtons;
    private float tlx,tly,trx,try_,tlt,trt;
    synchronized void touch(int buttons,float lx,float ly,float rx,float ry,float lt,float rt){touchButtons=buttons;tlx=lx;tly=ly;trx=rx;try_=ry;tlt=lt;trt=rt;}
    private static float merge(float a,float b){return Math.abs(a)>Math.abs(b)?a:b;}
    private float lx,ly,rx,ry,lt,rt;
    private boolean digitalLt,digitalRt;
    private final long epoch=System.nanoTime();
    synchronized boolean key(KeyEvent e){
        if((e.getSource()&InputDevice.SOURCE_GAMEPAD)!=InputDevice.SOURCE_GAMEPAD &&
           (e.getSource()&InputDevice.SOURCE_JOYSTICK)!=InputDevice.SOURCE_JOYSTICK &&
           (e.getSource()&InputDevice.SOURCE_DPAD)!=InputDevice.SOURCE_DPAD)return false;
        if(e.getAction()!=KeyEvent.ACTION_DOWN&&e.getAction()!=KeyEvent.ACTION_UP)return false;
        boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        if(e.getKeyCode()==KeyEvent.KEYCODE_BUTTON_L2){digitalLt=down;return true;}
        if(e.getKeyCode()==KeyEvent.KEYCODE_BUTTON_R2){digitalRt=down;return true;}
        for(int i=0;i<KEYS.length;i++)if(e.getKeyCode()==KEYS[i]){
            int bit=1<<(i+1);if(down)buttons|=bit;else buttons&=~bit;return true;
        }
        return false;
    }
    private static float axis(MotionEvent e,int a){
        float v=e.getAxisValue(a);
        InputDevice d=e.getDevice();
        InputDevice.MotionRange r=d==null?null:d.getMotionRange(a,e.getSource());
        return Math.abs(v)<(r==null?0.08f:r.getFlat())?0:v;
    }
    synchronized boolean motion(MotionEvent e){
        if((e.getSource()&InputDevice.SOURCE_JOYSTICK)!=InputDevice.SOURCE_JOYSTICK||e.getAction()!=MotionEvent.ACTION_MOVE)return false;
        lx=axis(e,MotionEvent.AXIS_X);ly=axis(e,MotionEvent.AXIS_Y);
        rx=axis(e,MotionEvent.AXIS_Z);ry=axis(e,MotionEvent.AXIS_RZ);
        InputDevice d=e.getDevice();
        if(d!=null&&d.getMotionRange(MotionEvent.AXIS_Z,e.getSource())==null)rx=axis(e,MotionEvent.AXIS_RX);
        if(d!=null&&d.getMotionRange(MotionEvent.AXIS_RZ,e.getSource())==null)ry=axis(e,MotionEvent.AXIS_RY);
        lt=Math.max(axis(e,MotionEvent.AXIS_LTRIGGER),axis(e,MotionEvent.AXIS_BRAKE));
        rt=Math.max(axis(e,MotionEvent.AXIS_RTRIGGER),axis(e,MotionEvent.AXIS_GAS));
        float x=e.getAxisValue(MotionEvent.AXIS_HAT_X),y=e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        hat=(y<-.5f?1<<8:0)|(y>.5f?1<<9:0)|(x<-.5f?1<<10:0)|(x>.5f?1<<11:0);
        return true;
    }
    synchronized void reset(){buttons=hat=touchButtons=0;tlx=tly=trx=try_=tlt=trt=0;lx=ly=rx=ry=lt=rt=0;digitalLt=digitalRt=false;}
    private ByteBuffer header(int type,int size){return ByteBuffer.allocate(14+size).order(ByteOrder.LITTLE_ENDIAN).putShort((short)type).putInt(sequence++).putDouble((System.nanoTime()-epoch)/1e6);}
    private static short stick(float v){return (short)(Math.max(-1,Math.min(1,v))*32767);}
    private static short trigger(float v){return (short)(Math.max(0,Math.min(1,v))*65535);}
    synchronized ByteBuffer hello(){ByteBuffer b=header(8,1);b.put((byte)0);b.flip();return b;}
    synchronized ByteBuffer packet(){
        ByteBuffer b=header(2,24);
        b.put((byte)1).put((byte)0).putShort((short)(buttons|hat|touchButtons))
         .putShort(stick(merge(lx,tlx))).putShort(stick(-merge(ly,tly))).putShort(stick(merge(rx,trx))).putShort(stick(-merge(ry,try_)))
         .putShort(trigger(digitalLt?1:Math.max(lt,tlt))).putShort(trigger(digitalRt?1:Math.max(rt,trt))).putInt(1).putInt(0x01000000);
        b.flip();return b;
    }
}
