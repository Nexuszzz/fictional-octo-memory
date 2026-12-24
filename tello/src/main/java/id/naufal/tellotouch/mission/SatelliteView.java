package id.naufal.tellotouch.mission;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.Locale;

/** Native north-up imagery with a user-anchored local route. No GPS telemetry
 * is inferred from the map; the optional aircraft arrow is a command estimate. */
public final class SatelliteView extends View {
    public enum Edit { PAN,HOME,POINT }
    public interface Listener { void changed();void home(double lat,double lon);void point(double lat,double lon); }
    private final SatelliteState state;
    private final ImageryTiles tiles;
    private final Listener listener;
    private final Paint p=new Paint(3),imagePaint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path path=new Path(),arrow=new Path();
    private final RectF target=new RectF();
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private Mission plan;
    private Edit edit=Edit.PAN;
    private double x,y,heading;
    private boolean moving,simulation;
    private boolean scaled;
    private final Runnable tileChanged=this::invalidate;
    private float sx,sy;
    public int visibleLoaded;
    public SatelliteView(Context context,SatelliteState state,ImageryTiles tiles,Listener listener){super(context);this.state=state;this.tiles=tiles;this.listener=listener;setContentDescription("Peta satelit online; H dan arah rute ditentukan pengguna, bukan GPS drone");
        gestures=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent e){return true;}
            @Override public boolean onScroll(MotionEvent e,MotionEvent next,float dx,float dy){if(!pinch.isInProgress()){double scale=worldPixels();center(GeoReference.worldX(state.centerLon)+dx/scale,GeoReference.worldY(state.centerLat)+dy/scale);invalidate();listener.changed();}return true;}
            @Override public boolean onSingleTapConfirmed(MotionEvent e){if(scaled)return true;GeoReference.Coordinate point=coordinate(e.getX(),e.getY());if(edit==Edit.HOME)listener.home(point.latitude,point.longitude);else if(edit==Edit.POINT)listener.point(point.latitude,point.longitude);performClick();return true;}
            @Override public boolean onDoubleTap(MotionEvent e){zoomAt(1,e.getX(),e.getY());return true;}
        });
        pinch=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){@Override public boolean onScale(ScaleGestureDetector d){zoomAt(Math.log(d.getScaleFactor())/Math.log(2),d.getFocusX(),d.getFocusY());return true;}});
    }
    private float dp(float n){return n*getResources().getDisplayMetrics().density;}
    private double worldPixels(){return 256*getResources().getDisplayMetrics().density*Math.pow(2,state.zoom);}
    public void plan(Mission value){plan=value;invalidate();}
    public void pose(double x,double y,double heading,boolean moving,boolean simulation){this.x=x;this.y=y;this.heading=heading;this.moving=moving;this.simulation=simulation;invalidate();}
    public void edit(Edit value){edit=value;invalidate();}
    public Edit edit(){return edit;}
    public void zoom(double delta){zoomAt(delta,getWidth()/2f,getHeight()/2f);}
    private void zoomAt(double delta,float focusX,float focusY){double old=worldPixels(),px=GeoReference.worldX(state.centerLon)+(focusX-getWidth()/2f)/old,py=GeoReference.worldY(state.centerLat)+(focusY-getHeight()/2f)/old;state.zoom=Math.max(3,Math.min(23,state.zoom+delta));double after=worldPixels();center(px-(focusX-getWidth()/2f)/after,py-(focusY-getHeight()/2f)/after);invalidate();listener.changed();}
    private void center(double x,double y){GeoReference.Coordinate p=GeoReference.fromWorld(x,y);state.centerLat=p.latitude;state.centerLon=p.longitude;}
    public GeoReference.Coordinate coordinate(float px,float py){return GeoReference.fromWorld(GeoReference.worldX(state.centerLon)+(px-getWidth()/2f)/worldPixels(),GeoReference.worldY(state.centerLat)+(py-getHeight()/2f)/worldPixels());}
    private void project(double lat,double lon){sx=(float)(getWidth()/2.0+GeoReference.wrappedDelta(GeoReference.worldX(lon)-GeoReference.worldX(state.centerLon))*worldPixels());sy=(float)(getHeight()/2.0+(GeoReference.worldY(lat)-GeoReference.worldY(state.centerLat))*worldPixels());}
    public void focus(){if(!state.hasHome)return;GeoReference reference=state.reference();double mx=0,my=0,minX=0,maxX=0,minY=0,maxY=0;if(plan!=null)for(Mission.Point point:plan.points){minX=Math.min(minX,point.x);maxX=Math.max(maxX,point.x);minY=Math.min(minY,point.y);maxY=Math.max(maxY,point.y);}mx=(minX+maxX)/2;my=(minY+maxY)/2;GeoReference.Coordinate middle=reference.geographic(mx,my);state.centerLat=middle.latitude;state.centerLon=middle.longitude;double meters=Math.max(18,Math.max(maxX-minX,maxY-minY)+10),pixels=Math.max(dp(180),Math.min(getWidth(),getHeight()));state.zoom=Math.max(3,Math.min(23,Math.log(2*Math.PI*GeoReference.R*Math.cos(Math.toRadians(middle.latitude))*pixels/(meters*256*getResources().getDisplayMetrics().density))/Math.log(2)));state.save();invalidate();listener.changed();}
    private void text(Canvas c,String value,float px,float py,int color,float size){p.setStyle(Paint.Style.FILL);p.setColor(color);p.setTextSize(dp(size));p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));c.drawText(value,px,py,p);}
    @Override protected void onDraw(Canvas c){super.onDraw(c);c.drawColor(0xff101e29);int z=Math.min(19,(int)Math.floor(state.zoom));double span=256*Math.pow(2,z),cx=GeoReference.worldX(state.centerLon)*span,cy=GeoReference.worldY(state.centerLat)*span,scale=worldPixels()/span;int left=(int)Math.floor((cx-getWidth()/2.0/scale)/256),right=(int)Math.floor((cx+getWidth()/2.0/scale)/256),top=(int)Math.floor((cy-getHeight()/2.0/scale)/256),bottom=(int)Math.floor((cy+getHeight()/2.0/scale)/256);visibleLoaded=0;
        for(int ty=top;ty<=bottom;ty++)for(int tx=left;tx<=right;tx++){if(ty<0||ty>=(1<<z))continue;float xx=(float)((tx*256-cx)*scale+getWidth()/2.0),yy=(float)((ty*256-cy)*scale+getHeight()/2.0),size=(float)(256*scale);target.set(xx,yy,xx+size+.5f,yy+size+.5f);Bitmap tile=tiles.tile(z,tx,ty);if(tile!=null){c.drawBitmap(tile,null,target,imagePaint);visibleLoaded++;}else{p.setColor(0xff203440);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(.7f));c.drawRect(target,p);}}
        if(visibleLoaded==0){p.setColor(0xe90a121a);p.setStyle(Paint.Style.FILL);c.drawRect(0,getHeight()/2f-dp(35),getWidth(),getHeight()/2f+dp(35),p);text(c,tiles.lastError.isEmpty()?"Memuat citra satelit…":"Citra belum tersedia · periksa internet",dp(14),getHeight()/2f,0xffdfeef1,12);}
        if(state.hasHome&&plan!=null){GeoReference reference=state.reference();path.rewind();boolean first=true;for(Mission.Point point:plan.points){GeoReference.Coordinate q=reference.geographic(point.x,point.y);project(q.latitude,q.longitude);if(first){path.moveTo(sx,sy);first=false;}else path.lineTo(sx,sy);}p.setStyle(Paint.Style.STROKE);p.setColor(0xdd061618);p.setStrokeWidth(dp(5));c.drawPath(path,p);p.setColor(0xff49e5ba);p.setStrokeWidth(dp(2.5f));c.drawPath(path,p);p.setStyle(Paint.Style.FILL);
            double metersPerPixel=GeoReference.metersPerPixel(state.homeLat,state.zoom,getResources().getDisplayMetrics().density);
            for(int n=1;n<plan.points.size();n++){Mission.Point point=plan.points.get(n);if(Math.hypot(point.x,point.y)<.1)continue;GeoReference.Coordinate q=reference.geographic(point.x,point.y);project(q.latitude,q.longitude);double nearest=Double.MAX_VALUE;for(Mission.Point other:plan.points){double distance=point.distance(other);if(distance>.01)nearest=Math.min(nearest,distance);}boolean label=nearest/metersPerPixel>=dp(22);p.setColor(label?0xf0102f35:0xff49e5ba);c.drawCircle(sx,sy,dp(label?9:2),p);if(label)text(c,Integer.toString(n),sx-dp(n>=10?5.5f:3),sy+dp(3),0xffeaf8f3,9);}
            project(state.homeLat,state.homeLon);p.setColor(0xffffc66d);c.drawCircle(sx,sy,dp(12),p);text(c,"H",sx-dp(4),sy+dp(4),0xff10202a,12);
            GeoReference.Coordinate front=reference.geographic(0,2);float hx=sx,hy=sy;project(front.latitude,front.longitude);p.setColor(0xffffc66d);p.setStrokeWidth(dp(2));c.drawLine(hx,hy,sx,sy,p);if(Math.hypot(sx-hx,sy-hy)>=dp(28))text(c,"+Y",sx+dp(4),sy,0xffffdb9c,10);
            if(moving){GeoReference.Coordinate q=reference.geographic(x,y);project(q.latitude,q.longitude);c.save();c.translate(sx,sy);c.rotate((float)(state.bearing+heading));arrow.rewind();arrow.moveTo(0,-dp(13));arrow.lineTo(-dp(8),dp(9));arrow.lineTo(0,dp(5));arrow.lineTo(dp(8),dp(9));arrow.close();p.setColor(0xfff9c56b);c.drawPath(arrow,p);c.restore();}
        }
        if(state.hasPhone){project(state.phoneLat,state.phoneLon);p.setStyle(Paint.Style.FILL);p.setColor(0x3343a9ff);c.drawCircle(sx,sy,(float)Math.min(getWidth(),state.phoneAccuracy/GeoReference.metersPerPixel(state.centerLat,state.zoom,getResources().getDisplayMetrics().density)),p);p.setColor(0xff53baff);c.drawCircle(sx,sy,dp(5),p);text(c,"HP",sx+dp(8),sy-dp(4),0xffc3e5ff,10);}
        p.setStyle(Paint.Style.FILL);p.setColor(0xd90a121a);c.drawRect(0,0,getWidth(),dp(28),p);text(c,edit==Edit.HOME?"KETUK TITIK LEPAS LANDAS H":edit==Edit.POINT?"KETUK UNTUK MENAMBAH TITIK LOKAL":"SATELIT · geser / cubit untuk zoom",dp(10),dp(18),0xffedf6f7,10);
        p.setColor(0xd90a121a);c.drawRect(0,getHeight()-dp(27),getWidth(),getHeight(),p);String caption=moving?(simulation?"SIMULASI · bukan posisi drone asli":"POSISI PERINTAH · bukan GPS drone"):state.hasHome?"H & arah ditentukan pengguna · rute perkiraan":"Contoh pusat Jakarta / lokasi pilihan · tentukan H";text(c,caption,dp(10),getHeight()-dp(9),0xffffd99b,9);
        text(c,"N ↑",getWidth()-dp(40),dp(46),0xffffffff,12);
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();tiles.listen(tileChanged);}
    @Override protected void onDetachedFromWindow(){tiles.unlisten(tileChanged);super.onDetachedFromWindow();}
    @Override public boolean onTouchEvent(MotionEvent event){if(event.getActionMasked()==MotionEvent.ACTION_DOWN)scaled=false;if(event.getPointerCount()>1)scaled=true;getParent().requestDisallowInterceptTouchEvent(true);pinch.onTouchEvent(event);gestures.onTouchEvent(event);if(event.getActionMasked()==MotionEvent.ACTION_UP||event.getActionMasked()==MotionEvent.ACTION_CANCEL){state.save();getParent().requestDisallowInterceptTouchEvent(false);}return true;}
    @Override public boolean performClick(){super.performClick();return true;}
}
