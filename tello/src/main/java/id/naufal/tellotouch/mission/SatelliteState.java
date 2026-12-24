package id.naufal.tellotouch.mission;

import android.content.Context;
import android.content.SharedPreferences;

/** Persisted map preferences, never aircraft telemetry or an automatic flight command. */
public final class SatelliteState {
    private final SharedPreferences prefs;
    public double centerLat=-6.1754,centerLon=106.8272,zoom=18,homeLat,homeLon,bearing;
    public boolean hasHome,satellite=true;
    public double phoneLat,phoneLon,phoneAccuracy;
    public boolean hasPhone;
    public SatelliteState(Context context){
        prefs=context.getSharedPreferences("mission_satellite",Context.MODE_PRIVATE);
        try{
            double lat=Double.parseDouble(prefs.getString("lat","-6.1754")),lon=Double.parseDouble(prefs.getString("lon","106.8272"));
            if(GeoReference.valid(lat,lon)){centerLat=lat;centerLon=lon;}
            zoom=Math.max(3,Math.min(23,Double.parseDouble(prefs.getString("zoom","18"))));
            homeLat=Double.parseDouble(prefs.getString("home_lat","0"));homeLon=Double.parseDouble(prefs.getString("home_lon","0"));bearing=Mission.normalize(Double.parseDouble(prefs.getString("bearing","0")));
            if(!Double.isFinite(zoom))zoom=18;if(!Double.isFinite(bearing))bearing=0;
            hasHome=prefs.getBoolean("has_home",false)&&GeoReference.valid(homeLat,homeLon)&&Double.isFinite(bearing);
            satellite=prefs.getBoolean("satellite",true);
        }catch(NumberFormatException ignored){hasHome=false;zoom=18;}
    }
    public GeoReference reference(){return hasHome?new GeoReference(homeLat,homeLon,bearing):null;}
    public void home(double lat,double lon){if(!GeoReference.valid(lat,lon))throw new IllegalArgumentException("Koordinat H tidak valid");homeLat=lat;homeLon=lon;hasHome=true;save();}
    public void save(){if(!GeoReference.valid(centerLat,centerLon)||!Double.isFinite(zoom)||!Double.isFinite(bearing))return;
        prefs.edit().putString("lat",Double.toString(centerLat)).putString("lon",Double.toString(centerLon)).putString("zoom",Double.toString(zoom)).putString("home_lat",Double.toString(homeLat)).putString("home_lon",Double.toString(homeLon)).putString("bearing",Double.toString(bearing)).putBoolean("has_home",hasHome).putBoolean("satellite",satellite).apply();}
}
