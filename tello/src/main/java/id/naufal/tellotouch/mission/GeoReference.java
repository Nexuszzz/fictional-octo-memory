package id.naufal.tellotouch.mission;

/** Display/planning anchor only. Standard Tello has no geographic pose sensor.
 * Local X=right, Y=forward; bearing is a user-supplied clockwise angle from north. */
public final class GeoReference {
    public static final double R = 6378137.0, MAX_LAT = 85.05112878;
    public final double latitude, longitude, bearing;
    public static final class Coordinate {
        public final double latitude, longitude;
        public Coordinate(double latitude, double longitude) { this.latitude=latitude;this.longitude=longitude; }
    }
    public GeoReference(double latitude,double longitude,double bearing) {
        if(!valid(latitude,longitude)||!Double.isFinite(bearing))throw new IllegalArgumentException("Koordinat atau arah H tidak valid");
        this.latitude=latitude;this.longitude=longitude;this.bearing=Mission.normalize(bearing);
    }
    public static boolean valid(double lat,double lon){return Double.isFinite(lat)&&Double.isFinite(lon)&&Math.abs(lat)<=MAX_LAT&&Math.abs(lon)<=180;}
    public static double wrapLongitude(double longitude){return ((longitude+180)%360+360)%360-180;}
    public Coordinate geographic(double x,double y){
        if(!Double.isFinite(x)||!Double.isFinite(y)||Math.hypot(x,y)>1000)throw new IllegalArgumentException("Koordinat lokal di luar batas");
        double angle=Math.toRadians(bearing),east=x*Math.cos(angle)+y*Math.sin(angle),north=-x*Math.sin(angle)+y*Math.cos(angle);
        return new Coordinate(latitude+Math.toDegrees(north/R),wrapLongitude(longitude+Math.toDegrees(east/(R*Math.cos(Math.toRadians(latitude))))));
    }
    public Mission.Point local(double lat,double lon){
        if(!valid(lat,lon))throw new IllegalArgumentException("Koordinat peta tidak valid");
        double east=R*Math.cos(Math.toRadians(latitude))*Math.toRadians(wrapLongitude(lon-longitude)),north=R*Math.toRadians(lat-latitude),angle=Math.toRadians(bearing);
        double x=east*Math.cos(angle)-north*Math.sin(angle),y=east*Math.sin(angle)+north*Math.cos(angle);
        if(Math.hypot(x,y)>1000)throw new IllegalArgumentException("Titik terlalu jauh dari H");
        return new Mission.Point(x,y);
    }
    public static double worldX(double lon){return (wrapLongitude(lon)+180)/360;}
    public static double worldY(double lat){double v=Math.toRadians(Math.max(-MAX_LAT,Math.min(MAX_LAT,lat)));return (1-Math.log(Math.tan(Math.PI/4+v/2))/Math.PI)/2;}
    public static Coordinate fromWorld(double x,double y){return new Coordinate(Math.toDegrees(Math.atan(Math.sinh(Math.PI*(1-2*Math.max(0,Math.min(1,y)))))),wrapLongitude(x*360-180));}
    public static double wrappedDelta(double value){if(value>.5)return value-1;if(value<-.5)return value+1;return value;}
    public static double metersPerPixel(double latitude,double zoom,double density){return 2*Math.PI*R*Math.cos(Math.toRadians(latitude))/(256*density*Math.pow(2,zoom));}
}
