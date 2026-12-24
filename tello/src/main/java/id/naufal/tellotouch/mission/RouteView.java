package id.naufal.tellotouch.mission;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.Locale;

/** Offline local plan. Never presented as measured GPS, coverage or a SLAM map. */
public final class RouteView extends View {
    public interface Editor { void point(Mission.Point point); }
    public Editor editor;
    private final Paint p = new Paint(3);
    private Mission plan;
    private double x, y, heading;
    private boolean moving, simulation;
    private float left, top, scale, minX, maxY;
    public RouteView(Context context) { super(context); setContentDescription("Rencana rute lokal dalam meter, bukan posisi GPS drone"); }
    public void plan(Mission value) { plan = value; invalidate(); }
    public void pose(double x, double y, double heading, boolean moving, boolean simulation) { this.x=x;this.y=y;this.heading=heading;this.moving=moving;this.simulation=simulation;invalidate(); }
    private float d(float n) { return n * getResources().getDisplayMetrics().density; }
    private float px(double value) { return left + ((float)value - minX) * scale; }
    private float py(double value) { return top + (maxY - (float)value) * scale; }
    private void text(Canvas c,String s,float x,float y,int color,float size) { p.setColor(color);p.setTextSize(d(size));p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));p.setStyle(Paint.Style.FILL);c.drawText(s,x,y,p); }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c); c.drawColor(0xff0d1c27); if(plan==null)return;
        double loX=-.6, hiX=.6, loY=-.6, hiY=.6;
        for(Mission.Point q:plan.points){loX=Math.min(loX,q.x-.6);hiX=Math.max(hiX,q.x+.6);loY=Math.min(loY,q.y-.6);hiY=Math.max(hiY,q.y+.6);}
        minX=(float)loX;maxY=(float)hiY;float w=(float)(hiX-loX),h=(float)(hiY-loY);
        scale=Math.min((getWidth()-d(76))/w,(getHeight()-d(86))/h);
        left=(getWidth()-w*scale)/2;top=d(42)+(getHeight()-d(86)-h*scale)/2;
        p.setStrokeWidth(d(.7f));p.setColor(0xff263d4b);
        for(int n=(int)Math.floor(loX);n<=Math.ceil(hiX);n++)c.drawLine(px(n),py(loY),px(n),py(hiY),p);
        for(int n=(int)Math.floor(loY);n<=Math.ceil(hiY);n++)c.drawLine(px(loX),py(n),px(hiX),py(n),p);
        Path path=new Path();boolean first=true;
        for(Mission.Point q:plan.points){if(first){path.moveTo(px(q.x),py(q.y));first=false;}else path.lineTo(px(q.x),py(q.y));}
        p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(d(2));p.setColor(0xff49e5ba);c.drawPath(path,p);p.setStyle(Paint.Style.FILL);
        for(int n=1;n<plan.points.size();n++){
            Mission.Point q=plan.points.get(n);if(q.distance(plan.points.get(0))<.1)continue;
            p.setColor(0xff102f35);c.drawCircle(px(q.x),py(q.y),d(10),p);p.setColor(0xff49e5ba);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(d(1));c.drawCircle(px(q.x),py(q.y),d(10),p);p.setStyle(Paint.Style.FILL);
            text(c,""+n,px(q.x)-d(n>=10?6:3),py(q.y)+d(3),0xffe7f9f2,9);
        }
        p.setColor(0xffffc66d);c.drawCircle(px(0),py(0),d(11),p);text(c,"H",px(0)-d(4),py(0)+d(4),0xff14222a,11);
        if(moving){c.save();c.translate(px(x),py(y));c.rotate((float)heading);Path arrow=new Path();arrow.moveTo(0,-d(14));arrow.lineTo(-d(8),d(10));arrow.lineTo(0,d(6));arrow.lineTo(d(8),d(10));arrow.close();p.setColor(0xffffc66d);c.drawPath(arrow,p);c.restore();}
        text(c,"LOKAL  /  +Y DEPAN",d(16),d(23),0xff8ca8b9,10);
        String bottom=editor!=null?"Ketuk untuk menambah titik · grid 0,5 m":moving?(simulation?"SIMULASI · posisi model":"POSISI PERINTAH · belum terukur"):"RUTE RENCANA · bukan hasil pemetaan";
        text(c,bottom,d(14),getHeight()-d(14),0xff8ca8b9,9);
        text(c,String.format(Locale.US,"1 petak = 1 m"),getWidth()-d(110),d(23),0xff8ca8b9,9);
    }
    @Override public boolean onTouchEvent(android.view.MotionEvent event){
        if(editor==null)return false;
        if(event.getAction()==android.view.MotionEvent.ACTION_UP&&scale>0){
            double xx=Math.round(((event.getX()-left)/scale+minX)*2)/2.0,yy=Math.round((maxY-(event.getY()-top)/scale)*2)/2.0;
            if(xx>=-6&&xx<=6&&yy>=-2&&yy<=8)editor.point(new Mission.Point(xx,yy));performClick();return true;
        }return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
