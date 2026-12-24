package id.zekken.moontopia.ai;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;
import id.zekken.moontopia.core.PersonFrameGate;
import id.zekken.moontopia.core.PersonPreviewBudget;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Visual detection only. This class has no controller, socket, or flight-command reference. */
public final class PeoplePipeline implements AutoCloseable {
    public interface Listener {void state(String value);void result(PeopleResult result);}
    private final Context context;
    private final Listener listener;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final PersonFrameGate gate=new PersonFrameGate();
    private final PersonPreviewBudget preview=new PersonPreviewBudget();
    private ExecutorService worker;
    private final AtomicBoolean releaseQueued=new AtomicBoolean();
    private volatile boolean enabled,active,closed;
    private volatile long generation;
    private SurfaceReadback copies;
    // Interpreter is accessed exclusively by worker; no loading happens until an actual camera frame.
    private PersonDetector detector;
    private volatile boolean modelAllocated;
    private String lastState="AI Orang: OFF";
    private long lastCopyMs,lastInferenceMs,lastLoadMs,errors,copyErrors,previewSkipped;
    private final Runnable releaseInactive=()->{if(!active)releaseModel();};
    public PeoplePipeline(Context context,Listener listener){this.context=context.getApplicationContext();this.listener=listener;}
    public boolean enabled(){return enabled;}
    /** Main thread. A negative/nonfinite FPS means the measurement window is not ready. */
    public void previewLoad(double actualPresentedFps,int decoderQueueDepth){
        boolean allowed=preview.allowed();int before=preview.level();
        preview.update(actualPresentedFps,Math.max(0,decoderQueueDepth),SystemClock.elapsedRealtime());
        if(allowed&&!preview.allowed()){reset();if(enabled)state("AI dijeda · prioritaskan kelancaran video");}
        else if(before!=preview.level()&&enabled&&active)state(preview.allowed()?"AI: anggaran video pulih · menunggu frame":"AI dijeda · prioritaskan kelancaran video");
    }
    public void enable(boolean value){
        if(closed||enabled==value)return;enabled=value;reset();
        if(!value){main.removeCallbacks(releaseInactive);closeCopies();releaseModel();state("AI Orang: OFF");}
        else state(active?"AI Orang: menunggu frame untuk memuat model":"AI Orang: menunggu video Neo");
    }
    public void active(boolean value){
        if(closed||active==value)return;active=value;reset();main.removeCallbacks(releaseInactive);
        if(!value){state(enabled?"AI dijeda · video/fokus belum aktif":"AI Orang: OFF");if(worker!=null&&(modelAllocated||gate.busy()))main.postDelayed(releaseInactive,5000);}
        else if(enabled)state("AI Orang: menunggu frame kamera");
    }
    /** Mengatur ulang generasi pipeline dan membersihkan kotak hasil deteksi lama di layar. */
    public void reset(){generation++;gate.invalidate();if(copies!=null)copies.invalidate();listener.result(null);}
    private void state(String value){if(!lastState.equals(value)){lastState=value;listener.state(value);}}
    /** Memeriksa sensor suhu HP Android; mengembalikan true bila suhu mencapai level SEVERE agar AI dijeda demi keamanan terbang. */
    private boolean hot(){PowerManager pm=context.getSystemService(PowerManager.class);return Build.VERSION.SDK_INT>=29&&pm!=null&&pm.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_SEVERE;}
    /**
     * Dipanggil di Main Thread setiap frame video baru tampil.
     * Mengecek izin anggaran FPS & suhu HP, lalu menyalin gambar video lewat PixelCopy (diperkecil <=320 px) ke worker AI.
     */
    public void frame(Surface surface,int width,int height,long frameAt){
        if(closed||!enabled||!active||surface==null||width<1||height<1)return;
        if(!preview.allowed()){previewSkipped++;state("AI dijeda · prioritaskan kelancaran video");return;}
        long now=SystemClock.elapsedRealtime();PersonFrameGate.Ticket ticket=gate.acquire(frameAt,now,preview.intervalFloorMs());if(ticket==null)return;
        if(hot()){gate.complete(ticket,now,-1);listener.result(null);state("AI dijeda · suhu HP tinggi");return;}
        if(copies==null)copies=new SurfaceReadback();SurfaceReadback owner=copies;
        float scale=Math.min(1,320f/Math.max(width,height));
        boolean admitted=owner.request(surface,Math.max(1,Math.round(width*scale)),Math.max(1,Math.round(height*scale)),(image,error,copyMs)->{
            if(image==null){boolean own=gate.current(ticket);gate.complete(ticket,SystemClock.elapsedRealtime(),-1);if(own&&enabled&&active&&!closed){copyErrors++;if(error>=0)state("AI menunggu salinan frame kamera · PixelCopy="+error);}return;}
            if(closed||!enabled||!active||!gate.current(ticket)){owner.release(image);gate.complete(ticket,SystemClock.elapsedRealtime(),-1);return;}
            lastCopyMs=copyMs;infer(image,ignored->owner.release(image),ticket,copyMs);
        });
        if(!admitted)gate.complete(ticket,SystemClock.elapsedRealtime(),-1);
    }
    /** Borrow the recording copy until inference completes, then return it for annotation. */
    public boolean sharedFrame(Bitmap image,long at,java.util.function.Consumer<PeopleResult> consumed){
        if(closed||!enabled||!active||!preview.allowed())return false;
        if(hot()){listener.result(null);state("AI dijeda · suhu HP tinggi");return false;}
        PersonFrameGate.Ticket ticket=gate.acquire(at,SystemClock.elapsedRealtime(),preview.intervalFloorMs());
        if(ticket==null)return false;
        infer(image,consumed,ticket,0);
        return true;
    }
    /** Non-blocking parallel AI snapshot from an HD recording frame so MP4 encoding runs at smooth 15-20 fps without waiting for CPU inference. */
    public boolean sharedFrameAsync(Bitmap source,long at){
        if(closed||!enabled||!active||!preview.allowed()||source==null||source.isRecycled())return false;
        if(hot()){listener.result(null);state("AI dijeda · suhu HP tinggi");return false;}
        PersonFrameGate.Ticket ticket=gate.acquire(at,SystemClock.elapsedRealtime(),preview.intervalFloorMs());
        if(ticket==null)return false;
        int w=source.getWidth(),h=source.getHeight();
        float scale=Math.min(1f,320f/Math.max(1,Math.max(w,h)));
        int tw=Math.max(1,Math.round(w*scale)),th=Math.max(1,Math.round(h*scale));
        Bitmap tiny;
        try{tiny=Bitmap.createScaledBitmap(source,tw,th,false);}
        catch(RuntimeException|OutOfMemoryError e){gate.complete(ticket,SystemClock.elapsedRealtime(),-1);return false;}
        infer(tiny,ignored->{if(!tiny.isRecycled())tiny.recycle();},ticket,0);
        return true;
    }
    public boolean overloaded(){return !preview.allowed()||hot();}
    /** A still photo must be analysed on the exact captured frame, even when preview sampling is slow. */
    public void analyzePhoto(Bitmap image,long at,java.util.function.BiConsumer<PeopleResult,String> callback){
        if(closed||!active||hot()){callback.accept(null,"Foto AI tertunda, periksa video dan suhu HP");return;}
        enable(true);
        ExecutorService exec=ensureWorker();
        try{exec.execute(()->{
            try{
                if(detector==null){detector=new PersonDetector(context);modelAllocated=true;}
                PeopleResult result=new PeopleResult(detector.detect(image),at,0,0);
                main.post(()->callback.accept(result,null));
            }catch(Exception|LinkageError|OutOfMemoryError e){main.post(()->callback.accept(null,"Analisis foto gagal"));}
            finally{if(closed&&detector!=null){detector.close();detector=null;modelAllocated=false;}}
        });}catch(RejectedExecutionException e){callback.accept(null,"Analisis telah ditutup");}
    }
    /**
     * Menjalankan deteksi AI secara asinkron di thread latar belakang (moontopia-person-inference).
     * Membuat PersonDetector saat pertama kali dibutuhkan, memanggil detector.detect(image), lalu mengirim hasil ke UI.
     */
    private void infer(Bitmap image,java.util.function.Consumer<PeopleResult> consumed,PersonFrameGate.Ticket ticket,long copyMs){
        long ownGeneration=generation;
        ExecutorService executor=ensureWorker();
        if(executor==null){consumed.accept(null);gate.complete(ticket,SystemClock.elapsedRealtime(),-1);return;}
        try{executor.execute(()->{
            if(closed||!enabled||!active||ownGeneration!=generation){main.post(()->{gate.complete(ticket,SystemClock.elapsedRealtime(),-1);consumed.accept(null);});return;}
            PeopleResult result=null;Throwable failure=null;long elapsed=0,load=0;
            try{
                if(detector==null){main.post(()->{if(!closed&&enabled&&active&&gate.current(ticket))state("AI Orang: memuat model lokal...");});long began=SystemClock.elapsedRealtime();detector=new PersonDetector(context);modelAllocated=true;load=SystemClock.elapsedRealtime()-began;}
                long began=SystemClock.elapsedRealtime();
                java.util.List<id.zekken.moontopia.core.PersonBox> boxes=detector.detect(image);elapsed=SystemClock.elapsedRealtime()-began;
                result=new PeopleResult(boxes,ticket.frameAt,copyMs,elapsed);
            }catch(Exception|LinkageError|OutOfMemoryError e){failure=e;}
            final PeopleResult value=result;final Throwable error=failure;final long cost=elapsed,loading=load;
            main.post(()->{
                PeopleResult forSavedFrame=null;
                try{
                    boolean own=gate.current(ticket);
                    boolean valid=gate.complete(ticket,SystemClock.elapsedRealtime(),error==null?cost+copyMs:-1);
                    if(closed||!enabled||!active||!own)return;
                    // A late analysis can still label the exact bitmap being saved, never the live UI or speaker.
                    if(error==null)forSavedFrame=value;
                    lastInferenceMs=cost;if(loading>0)lastLoadMs=loading;
                    if(error!=null){errors++;enable(false);state("AI dihentikan · "+error.getClass().getSimpleName()+"; video/kendali tetap terpisah");}
                    else if(valid){listener.result(value);state("AI Orang: aktif · "+value.boxes.size()+" orang · "+cost+" ms · interval "+effectiveInterval()+" ms");}
                    else{listener.result(null);state("AI Orang: frame lama dibuang · "+cost+" ms · interval "+effectiveInterval()+" ms");}
                }finally{consumed.accept(forSavedFrame);}
            });
        });}catch(RejectedExecutionException e){consumed.accept(null);gate.complete(ticket,SystemClock.elapsedRealtime(),-1);if(!closed)state("AI dijeda · worker sedang ditutup");}
    }
    private long effectiveInterval(){return Math.max(gate.intervalMs(),preview.intervalFloorMs());}
    /** Menyiapkan 1 thread worker berprioritas rendah (THREAD_PRIORITY_BACKGROUND) agar AI tidak pernah memacetkan video/kendali. */
    private synchronized ExecutorService ensureWorker(){
        if(closed)return null;
        if(worker==null)worker=new ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,new LinkedBlockingQueue<>(),r->new Thread(()->{Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);r.run();},"moontopia-person-inference"));
        return worker;
    }
    private void closeCopies(){if(copies!=null){copies.close();copies=null;}}
    private void releaseModel(){
        ExecutorService executor=worker;if(executor==null||closed||(!modelAllocated&&!gate.busy()))return;
        if(releaseQueued.compareAndSet(false,true))try{executor.execute(()->{try{if((!enabled||!active||closed)&&detector!=null){detector.close();detector=null;modelAllocated=false;}}finally{releaseQueued.set(false);}});}catch(RejectedExecutionException e){releaseQueued.set(false);}
    }
    public String summary(){return "enabled="+enabled+" active="+active+" admitted="+gate.admitted+" skipped="+gate.skipped+" stale="+gate.stale+" copyMs="+lastCopyMs+" inferenceMs="+lastInferenceMs+" initialLoadMs="+lastLoadMs+" intervalMs="+effectiveInterval()+" errors="+errors+" copyErrors="+copyErrors+" previewBudget="+preview.level()+" previewSkipped="+previewSkipped+" workerCreated="+(worker!=null);}
    @Override public synchronized void close(){
        if(closed)return;closed=true;enabled=active=false;main.removeCallbacks(releaseInactive);reset();closeCopies();
        if(worker!=null){if(!releaseQueued.get()&&(modelAllocated||gate.busy()))try{worker.execute(()->{if(detector!=null){detector.close();detector=null;modelAllocated=false;}});}catch(RejectedExecutionException ignored){}worker.shutdown();}
    }
}
