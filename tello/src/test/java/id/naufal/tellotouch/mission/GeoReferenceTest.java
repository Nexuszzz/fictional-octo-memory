package id.naufal.tellotouch.mission;

import org.junit.Test;
import static org.junit.Assert.*;

public final class GeoReferenceTest {
    @Test public void northFacingLocalAxesAndDistance(){GeoReference r=new GeoReference(0,0,0);GeoReference.Coordinate right=r.geographic(1,0),front=r.geographic(0,1);assertEquals(0,right.latitude,1e-10);assertEquals(.00000898315284,right.longitude,1e-10);assertEquals(.00000898315284,front.latitude,1e-10);assertEquals(0,front.longitude,1e-10);}
    @Test public void eastBearingMakesForwardEastAndRightSouth(){GeoReference r=new GeoReference(-6.2,106.8,90);GeoReference.Coordinate f=r.geographic(0,5),right=r.geographic(5,0);assertTrue(f.longitude>106.8);assertEquals(-6.2,f.latitude,1e-9);assertTrue(right.latitude < -6.2);assertEquals(106.8,right.longitude,1e-9);}
    @Test public void localGeographicRoundTripsForAllHeadings(){for(int heading:new int[]{0,45,90,179,270,359}){GeoReference r=new GeoReference(-6.1754,106.8272,heading);for(double x:new double[]{-6,0,6})for(double y:new double[]{-2,0,8}){GeoReference.Coordinate g=r.geographic(x,y);Mission.Point p=r.local(g.latitude,g.longitude);assertEquals(x,p.x,.00001);assertEquals(y,p.y,.00001);}}}
    @Test public void datelineCrossingUsesShortestLocalDelta(){GeoReference r=new GeoReference(0,179.99999,0);GeoReference.Coordinate p=r.geographic(5,0);assertTrue(p.longitude<0);assertEquals(5,r.local(p.latitude,p.longitude).x,.00001);}
    @Test public void mercatorRoundTripAndLatitudeClamp(){for(double lat:new double[]{-80,-6.2,0,50,80})for(double lon:new double[]{-179,0,106.8,179}){GeoReference.Coordinate r=GeoReference.fromWorld(GeoReference.worldX(lon),GeoReference.worldY(lat));assertEquals(lat,r.latitude,1e-8);assertEquals(lon,r.longitude,1e-8);}assertTrue(Double.isFinite(GeoReference.worldY(90)));assertEquals(0,GeoReference.worldX(-180),0);assertEquals(0,GeoReference.worldX(180),0);}
    @Test public void invalidAndDistantInputsAreRejected(){for(double v:new double[]{Double.NaN,Double.POSITIVE_INFINITY,91,-91})assertFalse(GeoReference.valid(v,0));try{new GeoReference(0,0,Double.NaN);fail();}catch(IllegalArgumentException expected){}try{new GeoReference(0,0,0).local(1,1);fail();}catch(IllegalArgumentException expected){}try{new GeoReference(0,0,0).geographic(2000,0);fail();}catch(IllegalArgumentException expected){}}
    @Test public void imageryZoomIsDisplayScaleNotFlightDistance(){double a=GeoReference.metersPerPixel(0,19,1),b=GeoReference.metersPerPixel(0,20,1);assertEquals(a/2,b,1e-10);assertEquals(a/2,GeoReference.metersPerPixel(60,19,1),1e-8);assertTrue(a>0&&a<1);}
}
