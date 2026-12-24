package id.zekken.moontopia.ai;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.Surface;

/** Small asynchronous readback. No TextureView.getBitmap on the control/UI thread. */
final class SurfaceReadback implements AutoCloseable {
    interface Callback {void done(Bitmap owned,int error,long copyMs);}
    private final Handler main=new Handler(Looper.getMainLooper());
    private final HandlerThread thread=new HandlerThread("moontopia-person-copy",android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler copies;
    private boolean busy,closed;
    private long generation;
    private Bitmap spare;
    SurfaceReadback(){thread.start();copies=new Handler(thread.getLooper());}
    synchronized boolean request(Surface surface,int width,int height,Callback callback){
        if(closed||busy||surface==null||!surface.isValid()||width<1||height<1||width>320||height>320)return false;
        busy=true;long own=generation;
        copies.post(()->{
            Bitmap image=null;
            try{
                synchronized(this){if(spare!=null&&spare.getWidth()==width&&spare.getHeight()==height){image=spare;spare=null;}}
                if(image==null)image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                Bitmap target=image;long began=SystemClock.elapsedRealtime();
                PixelCopy.request(surface,target,error->deliver(target,error,own,SystemClock.elapsedRealtime()-began,callback),copies);
            }catch(RuntimeException|OutOfMemoryError e){if(image!=null)release(image);deliver(null,PixelCopy.ERROR_SOURCE_INVALID,own,0,callback);}
        });
        return true;
    }
    private void deliver(Bitmap image,int error,long own,long elapsed,Callback callback){
        main.post(()->{
            boolean cancelled;synchronized(this){busy=false;cancelled=closed||generation!=own;}
            Bitmap value=image;if(cancelled||error!=PixelCopy.SUCCESS){if(value!=null)release(value);value=null;}
            try{callback.done(value,cancelled?-1:error,elapsed);}finally{synchronized(this){if(closed&&!busy)thread.quitSafely();}}
        });
    }
    synchronized void invalidate(){generation++;}
    synchronized void release(Bitmap image){
        if(image==null||image.isRecycled()||image==spare)return;
        if(closed){image.recycle();return;}
        if(spare!=null)spare.recycle();spare=image;
    }
    @Override public synchronized void close(){closed=true;generation++;if(spare!=null){spare.recycle();spare=null;}if(!busy)thread.quitSafely();}
}
