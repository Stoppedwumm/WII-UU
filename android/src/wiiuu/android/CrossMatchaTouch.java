package wiiuu.android;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.util.SparseIntArray;

final class CrossMatchaTouch extends View {
    private final CrossMatchaInput input;
    private final Paint p=new Paint(3);
    private final SparseIntArray pointers=new SparseIntArray();
    private final String[] labels={"L","R","A","B","X","Y","↑","↓","←","→","LB","RB","LT","RT","View","Menu","Xbox","L3","R3"};
    private final int[] bits={0,0,4,5,6,7,8,9,10,11,12,13,0,0,3,2,1,14,15};
    private final float[][] pos={{.13f,.64f},{.70f,.76f},{.87f,.73f},{.94f,.60f},{.80f,.60f},{.87f,.47f},{.30f,.49f},{.30f,.73f},{.23f,.61f},{.37f,.61f},{.09f,.18f},{.91f,.18f},{.22f,.18f},{.78f,.18f},{.40f,.88f},{.60f,.88f},{.50f,.88f},{.13f,.90f},{.70f,.96f}};
    private float lx,ly,rx,ry;
    CrossMatchaTouch(Context c,CrossMatchaInput input){super(c);this.input=input;setContentDescription("Xbox touchscreen controller");}
    private float radius(int i){return Math.min(getWidth(),getHeight())*(i<2?.13f:.055f);}
    private float x(int i){return pos[i][0]*getWidth();}
    private float y(int i){return pos[i][1]*getHeight();}
    private boolean held(int i){return pointers.indexOfValue(i)>=0;}
    @Override protected void onDraw(Canvas c){super.onDraw(c);for(int i=0;i<labels.length;i++){
        float r=radius(i);p.setColor(held(i)?0xAA98C768:0x55203028);c.drawCircle(x(i),y(i),r,p);
        p.setColor(0x99FFFFFF);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2);c.drawCircle(x(i),y(i),r,p);p.setStyle(Paint.Style.FILL);
        if(i<2){p.setColor(0x99B8D77B);c.drawCircle(x(i)+(i==0?lx:rx)*r*.65f,y(i)+(i==0?ly:ry)*r*.65f,r*.42f,p);}
        else{p.setColor(Color.WHITE);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(r*.65f);c.drawText(labels[i],x(i),y(i)-(p.ascent()+p.descent())/2,p);}
    }}
    private int hit(float x,float y){int best=-1;float distance=Float.MAX_VALUE;for(int i=0;i<labels.length;i++){float d=(float)Math.hypot(x-x(i),y-y(i));if(d<=radius(i)*1.25f&&d<distance){best=i;distance=d;}}return best;}
    private void update(MotionEvent e){lx=ly=rx=ry=0;int mask=0;float lt=0,rt=0;for(int j=0;j<e.getPointerCount();j++){int i=pointers.get(e.getPointerId(j),-1);if(i<0)continue;if(i<2){float dx=(e.getX(j)-x(i))/radius(i),dy=(e.getY(j)-y(i))/radius(i);float scale=Math.max(1,(float)Math.hypot(dx,dy));if(i==0){lx=dx/scale;ly=dy/scale;}else{rx=dx/scale;ry=dy/scale;}}else if(i==12)lt=1;else if(i==13)rt=1;else mask|=1<<bits[i];}input.touch(mask,lx,ly,rx,ry,lt,rt);invalidate();}
    void release(){pointers.clear();lx=ly=rx=ry=0;input.touch(0,0,0,0,0,0,0);invalidate();}
    @Override public boolean onTouchEvent(MotionEvent e){int a=e.getActionMasked(),j=e.getActionIndex();if(a==MotionEvent.ACTION_CANCEL){release();return true;}if(a==MotionEvent.ACTION_DOWN||a==MotionEvent.ACTION_POINTER_DOWN){int i=hit(e.getX(j),e.getY(j));if(i>=0)pointers.put(e.getPointerId(j),i);}if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_POINTER_UP)pointers.delete(e.getPointerId(j));update(e);return true;}
    @Override protected void onDetachedFromWindow(){release();super.onDetachedFromWindow();}
}
