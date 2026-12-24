package id.naufal.tellotouch.mission;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Deliberately separate from a flight plan: only reconstructed points from the laptop. */
public final class MapData {
    public final float[] points, cameras;
    public final int[] colors;
    public final int registered, images;
    public final String label;
    private MapData(float[] p,int[] c,float[] trajectory,int registered,int images,String label){this.points=p;this.colors=c;this.cameras=trajectory;this.registered=registered;this.images=images;this.label=label;}
    public static MapData read(InputStream input) throws IOException {
        ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
        while((n=input.read(buffer))!=-1){if(data.size()+n>8*1024*1024)throw new IOException("Peta melebihi8 MB");data.write(buffer,0,n);}
        try{
            JSONObject root=new JSONObject(data.toString(StandardCharsets.UTF_8.name()));
            if(!root.optString("format").equals("skom-tello-map/v1")||!root.optString("units").equals("relative"))throw new IOException("Pilih berkas .tmap hasil rekonstruksi laptop");
            JSONArray items=root.getJSONArray("points");if(items.length()<1||items.length()>30000)throw new IOException("Peta harus berisi1–30000 titik");
            float[] p=new float[items.length()*3];int[] c=new int[items.length()];
            for(int i=0;i<items.length();i++){
                JSONArray row=items.getJSONArray(i);if(row.length()!=6)throw new IOException("Format titik tidak sesuai");
                for(int j=0;j<3;j++){double v=row.getDouble(j);if(!Double.isFinite(v)||Math.abs(v)>1e8)throw new IOException("Koordinat peta tidak valid");p[3*i+j]=(float)v;}
                int r=row.getInt(3),g=row.getInt(4),b=row.getInt(5);if((r|g|b)<0||r>255||g>255||b>255)throw new IOException("Warna titik tidak valid");c[i]=0xff000000|r<<16|g<<8|b;
            }
            JSONArray poses=root.optJSONArray("cameras");int count=poses==null?0:Math.min(1000,poses.length());float[] path=new float[count*3];
            for(int i=0;i<count;i++)for(int j=0;j<3;j++){double v=poses.getJSONArray(i).getDouble(j);if(!Double.isFinite(v)||Math.abs(v)>1e8)throw new IOException("Pose kamera tidak valid");path[3*i+j]=(float)v;}
            return new MapData(p,c,path,root.optInt("registered_images",count),root.optInt("total_images",count),root.optString("label","Rekonstruksi laptop"));
        }catch(JSONException error){throw new IOException("Berkas peta tidak dapat dibaca",error);}
    }
}
