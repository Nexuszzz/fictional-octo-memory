package id.zekken.moontopia;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.view.Surface;
import id.zekken.moontopia.ai.*;
import id.zekken.moontopia.media.*;
import org.json.*;

/** UI owner for recording, voice and local preferences. Has no access to flight commands. */
final class CameraTools implements AutoCloseable {
    static final int STORAGE=17;
    final MediaController media;
    private final Activity activity;
    private final PeoplePipeline people;
    private final PersonSound sound;
    private android.media.MediaPlayer voicePreview;
    private final SharedPreferences prefs;
    private PeopleResult latest;
    private boolean audible, boxes;
    private long frameAt;
    private int notice;
    private String message="";
    CameraTools(Activity owner,PeoplePipeline pipeline){
        activity=owner;people=pipeline;prefs=owner.getSharedPreferences("moontopia",Context.MODE_PRIVATE);
        audible=prefs.getBoolean("sound",true);boxes=prefs.getBoolean("boxes",true);
        sound=new PersonSound(owner,this::notifyUser);
        sound.voice(PersonSound.Voice.read(prefs.getString("voice",PersonSound.Voice.HARI_IBU.name())));
        media=new MediaController(owner,pipeline,this::notifyUser);
    }
    void notifyUser(String text){
        message=text;notice++;
        GalleryFile.Saved saved=media.lastSaved();
        if(saved!=null)prefs.edit().putString("uri",saved.uri().toString()).putString("mime",saved.mime()).apply();
    }
    void result(PeopleResult value){
        latest=value;media.people(value);
        if(value==null||value.boxes.isEmpty())sound.audible(false);
    }
    void invalidate(){
        sound.audible(false);frameAt=0;media.invalidateFrames();
    }
    void pause(){
        invalidate();media.stop("Sesi kamera dijeda");
    }
    void frame(Surface surface,int w,int h,long now,int queued){
        frameAt=now;media.frame(surface,w,h,now,0,queued);
    }
    boolean isCapturing(){return media.recording()||media.photoBusy();}
    void publish(JSONObject state,boolean live,boolean focused) throws JSONException {
        long now=SystemClock.elapsedRealtime();
        boolean fresh=live&&focused&&people.enabled()&&latest!=null&&latest.fresh(now);
        sound.audible(PersonAlertPolicy.audible(audible,live&&focused,people.enabled(),frameAt,latest,now));
        media.tick(frameAt);
        if(media.recording()&&media.needsAi()&&!people.enabled())media.stop("Deteksi AI terhenti");
        state.put("peopleCount",fresh?latest.boxes.size():-1).put("sound",audible).put("boxes",boxes)
             .put("voice",sound.voice().name()).put("recording",media.recording()).put("saving",media.finishing())
             .put("preparing",media.preparing()).put("recordMs",media.duration()).put("photoBusy",media.photoBusy()).put("captureMode",media.mode().name())
             .put("profile",media.profile().label).put("mediaStatus",media.status()).put("mediaNotice",notice)
             .put("mediaMessage",message).put("hasMedia",prefs.contains("uri"));
    }
    void toggleAi(boolean enabled){
        if(!enabled&&media.needsAi()){notifyUser("Selesaikan rekaman AI dulu");return;}
        people.enable(enabled);
    }
    void action(String action,JSONObject data,Surface surface,int w,int h,boolean live,boolean locked,Runnable keyframe){
        switch(action){
            case "sound":
                audible=!audible;prefs.edit().putBoolean("sound",audible).apply();
                if(!audible)sound.audible(false);
                notifyUser(audible?"Suara deteksi aktif":"Suara deteksi dimatikan");return;
            case "voice": {
                PersonSound.Voice next = sound.voice().next();
                sound.voice(next);
                prefs.edit().putString("voice", next.name()).apply();
                previewVoice(next);
                notifyUser("Suara deteksi: " + next.label + (audible ? "" : " · Suara masih OFF"));
                return;
            }
            case "boxes":
                boxes=!boxes;prefs.edit().putBoolean("boxes",boxes).apply();return;
            case "captureMode":media.selectMode(CaptureMode.valueOf(data.optString("value")));return;
            case "profile":media.cycleProfile();return;
            case "gallery":
                if(!locked||media.recording()||media.finishing()){notifyUser("Buka hasil setelah kendali dikunci dan rekaman selesai");return;}
                if(!prefs.contains("uri"))return;
                try{
                    Intent view=new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(prefs.getString("uri","")),prefs.getString("mime","image/jpeg"));
                    activity.startActivity(view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                }catch(RuntimeException e){notifyUser("Buka folder Moontopia di Galeri HP");}
                return;
            case "record":if(media.recording()){media.stop(null);return;}break;
            case "photo":break;
            default:return;
        }
        if(!live||frameAt==0||SystemClock.elapsedRealtime()-frameAt>1000||surface==null||!surface.isValid()||w<=0||h<=0){
            notifyUser("Tunggu video Neo tampil");return;
        }
        if(Build.VERSION.SDK_INT<29&&activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED){
            if(!locked){notifyUser("Kunci kendali sebelum meminta izin penyimpanan");return;}
            activity.requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},STORAGE);return;
        }
        if("photo".equals(action))media.photo(surface,w,h,frameAt);
        else if(!media.finishing()){
            media.start(w,h);
            if(media.mode().original)keyframe.run();
        }
    }
    /** Memutar pratinjau suara deteksi 1 kali saat pengguna mengganti pilihan suara di menu Kamera. */
    private void previewVoice(PersonSound.Voice selected) {
        if (voicePreview != null) {
            try { voicePreview.release(); } catch (RuntimeException ignored) {}
            voicePreview = null;
        }
        try {
            android.media.MediaPlayer p = android.media.MediaPlayer.create(activity, selected.raw);
            if (p != null) {
                voicePreview = p;
                p.setOnCompletionListener(done -> {
                    done.release();
                    if (voicePreview == done) voicePreview = null;
                });
                p.start();
            }
        } catch (RuntimeException ignored) {}
    }

    boolean boxes(){return boxes;}
    @Override public void close(){
        if (voicePreview != null) {
            try { voicePreview.release(); } catch (RuntimeException ignored) {}
            voicePreview = null;
        }
        sound.close();media.close();
    }
}
