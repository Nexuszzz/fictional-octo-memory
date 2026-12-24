package id.naufal.tellotouch.mission;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.*;
import android.util.LruCache;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Visible online World Imagery tiles only. Bounded RAM cache, no persistent
 * tile package, bulk prefetch, screenshot export, or dependency on API secrets. */
public final class ImageryTiles implements AutoCloseable {
    public static final String SERVICE="https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer";
    public static final String SOURCE="Esri, Vantor, Earthstar Geographics, and the GIS User Community";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor workers=new ThreadPoolExecutor(3,3,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(32));
    private final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(18*1024*1024){@Override protected int sizeOf(String key,Bitmap image){return image.getByteCount();}};
    private final Set<String> pending=new HashSet<>();
    private final Map<String,Long> failures=new HashMap<>();
    private final ArrayList<Runnable> listeners=new ArrayList<>();
    private volatile boolean closed;
    private volatile JSONArray contributors;
    public volatile int loaded;
    public volatile String lastError="";
    public ImageryTiles(){
        workers.execute(()->{try{byte[] bytes=download("https://static.arcgis.com/attribution/World_Imagery",2*1024*1024);contributors=new JSONObject(new String(bytes,StandardCharsets.UTF_8)).optJSONArray("contributors");notifyChanged();}catch(Exception ignored){}});
    }
    public void listen(Runnable listener){listeners.add(listener);}
    public void unlisten(Runnable listener){listeners.remove(listener);}
    public Bitmap tile(int z,int x,int y){
        if(z<0||z>19||y<0||y>=(1<<z))return null;int count=1<<z;int xx=((x%count)+count)%count;
        String key=z+"/"+y+"/"+xx;Bitmap image=cache.get(key);if(image!=null||closed)return image;
        synchronized(pending){Long until=failures.get(key);if(pending.contains(key)||until!=null&&SystemClock.elapsedRealtime()<until)return null;pending.add(key);}
        try{workers.execute(()->{
            try{byte[] bytes=download(SERVICE+"/tile/"+key,1024*1024);BitmapFactory.Options options=new BitmapFactory.Options();options.inPreferredConfig=Bitmap.Config.RGB_565;Bitmap value=BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                if(value==null||value.getWidth()>1024||value.getHeight()>1024){if(value!=null)value.recycle();throw new IOException("Citra tidak tersedia untuk area ini");}
                if(!closed){cache.put(key,value);loaded++;lastError="";}
            }catch(Exception error){lastError="Citra belum termuat. Periksa internet atau coba area/zoom lain.";synchronized(pending){failures.put(key,SystemClock.elapsedRealtime()+30000);if(failures.size()>300)failures.clear();}}
            finally{synchronized(pending){pending.remove(key);}notifyChanged();}
        });}catch(RejectedExecutionException busy){synchronized(pending){pending.remove(key);}}
        return null;
    }
    private static byte[] download(String address,int maximum)throws IOException{
        HttpURLConnection connection=(HttpURLConnection)new URL(address).openConnection();connection.setConnectTimeout(6000);connection.setReadTimeout(7000);connection.setUseCaches(false);connection.setRequestProperty("User-Agent","TelloTouch/1.8 satellite-map");
        try{if(connection.getResponseCode()!=200)throw new IOException("HTTP "+connection.getResponseCode());try(InputStream input=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] bytes=new byte[8192];int n;while((n=input.read(bytes))!=-1){if(out.size()+n>maximum)throw new IOException("Respons citra terlalu besar");out.write(bytes,0,n);}return out.toByteArray();}}finally{connection.disconnect();}
    }
    public void retry(){synchronized(pending){failures.clear();}lastError="";notifyChanged();}
    public int attributionVersion(){return contributors==null?0:1;}
    private void notifyChanged(){main.post(()->{if(!closed)for(Runnable listener:listeners)listener.run();});}
    public String attribution(double lat,double lon,int zoom){
        LinkedHashSet<String> names=new LinkedHashSet<>();names.add(SOURCE);JSONArray list=contributors;if(list==null)return "World Imagery · "+SOURCE;
        for(int n=0;n<list.length();n++){
            JSONObject contributor=list.optJSONObject(n);if(contributor==null)continue;JSONArray coverage=contributor.optJSONArray("coverageAreas");if(coverage==null)continue;
            for(int j=0;j<coverage.length();j++){JSONObject a=coverage.optJSONObject(j);if(a==null||zoom<a.optInt("zoomMin",0)||zoom>a.optInt("zoomMax",23))continue;JSONArray b=a.optJSONArray("bbox");if(b==null||b.length()!=4)continue;
                double south=b.optDouble(0),west=b.optDouble(1),north=b.optDouble(2),east=b.optDouble(3);
                if(lat>=south&&lat<=north&&(west<=east?lon>=west&&lon<=east:lon>=west||lon<=east)){String credit=contributor.optString("attribution");if(!credit.isEmpty())names.add(credit);break;}
            }
        }
        return "World Imagery · "+String.join("; ",names);
    }
    @Override public void close(){closed=true;workers.shutdownNow();listeners.clear();cache.evictAll();}
}
