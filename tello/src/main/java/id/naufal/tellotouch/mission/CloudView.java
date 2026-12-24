package id.naufal.tellotouch.mission;

import android.content.Context;
import android.graphics.*;
import android.view.*;

/** Interactive orthographic point-cloud view. 2D is a projection, not an orthomosaic. */
public final class CloudView extends View {
    private final Paint p=new Paint(3);
    private final ScaleGestureDetector pinch;
    private MapData data;
    private boolean topDown,dragging;
    private float yaw=.4f,pitch=.25f,zoom=1,lastX,lastY;
    private float cx,cy,cz,radius=1;
    private float screenX,screenY;
    public CloudView(Context context){super(context);setContentDescription("Hasil rekonstruksi point cloud; geser untuk memutar, cubit untuk zoom");pinch=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){@Override public boolean onScale(ScaleGestureDetector detector){zoom=Math.max(.3f,Math.min(8,zoom*detector.getScaleFactor()));invalidate();return true;}});}
    public void data(MapData value){data=value;zoom=1;yaw=.4f;pitch=.25f;
        float[] lo={Float.MAX_VALUE,Float.MAX_VALUE,Float.MAX_VALUE},hi={-Float.MAX_VALUE,-Float.MAX_VALUE,-Float.MAX_VALUE};
        for(int i=0;i<value.points.length;i++) {int axis=i%3;lo[axis]=Math.min(lo[axis],value.points[i]);hi[axis]=Math.max(hi[axis],value.points[i]);}
        cx=(lo[0]+hi[0])/2;cy=(lo[1]+hi[1])/2;cz=(lo[2]+hi[2])/2;radius=Math.max(.001f,Math.max(hi[0]-lo[0],Math.max(hi[1]-lo[1],hi[2]-lo[2]))/2);invalidate();}
    public void topDown(boolean value){topDown=value;invalidate();}
    private void project(float x,float y,float z){x-=cx;y-=cy;z-=cz;float a,b;if(topDown){a=x;b=z;}else{a=(float)(Math.cos(yaw)*x+Math.sin(yaw)*z);float depth=(float)(-Math.sin(yaw)*x+Math.cos(yaw)*z);b=(float)(Math.cos(pitch)*y-Math.sin(pitch)*depth);}float scale=Math.min(getWidth(),getHeight())*.4f/radius*zoom;screenX=getWidth()/2f+a*scale;screenY=getHeight()/2f-b*scale;}
    @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);canvas.drawColor(0xff0d1c27);float density=getResources().getDisplayMetrics().density;
        p.setColor(0xff243c4b);p.setStrokeWidth(density*.6f);for(int i=1;i<8;i++){canvas.drawLine(getWidth()*i/8f,0,getWidth()*i/8f,getHeight(),p);canvas.drawLine(0,getHeight()*i/8f,getWidth(),getHeight()*i/8f,p);}
        p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));p.setTextSize(11*density);p.setColor(0xff8ca8b9);
        if(data==null){canvas.drawText("Belum ada hasil rekonstruksi",20*density,getHeight()/2f,p);return;}
        int stride=dragging?Math.max(1,data.colors.length/6000):1;
        for(int i=0;i<data.colors.length;i+=stride){project(data.points[3*i],data.points[3*i+1],data.points[3*i+2]);p.setColor(data.colors[i]);canvas.drawCircle(screenX,screenY,density*(dragging?1:1.1f),p);}
        p.setStrokeWidth(density*1.5f);p.setColor(0xffffc66d);
        for(int i=3;i<data.cameras.length;i+=3){project(data.cameras[i-3],data.cameras[i-2],data.cameras[i-1]);float a=screenX,b=screenY;project(data.cameras[i],data.cameras[i+1],data.cameras[i+2]);canvas.drawLine(a,b,screenX,screenY,p);}
        p.setColor(0xff8ca8b9);canvas.drawText(topDown?"PROYEKSI 2D X/Z · skala relatif":"POINT CLOUD 3D · skala relatif",14*density,23*density,p);
    }
    @Override public boolean onTouchEvent(MotionEvent event){pinch.onTouchEvent(event);getParent().requestDisallowInterceptTouchEvent(true);
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:dragging=true;lastX=event.getX();lastY=event.getY();return true;
            case MotionEvent.ACTION_MOVE:if(!pinch.isInProgress()&&event.getPointerCount()==1){yaw+=(event.getX()-lastX)*.008f;pitch=Math.max(-1.5f,Math.min(1.5f,pitch+(event.getY()-lastY)*.008f));lastX=event.getX();lastY=event.getY();invalidate();}return true;
            case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:dragging=false;invalidate();performClick();return true;
            default:return true;
        }
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
