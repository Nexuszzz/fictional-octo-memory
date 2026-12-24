package id.naufal.tellotouch.mission;

import org.junit.Test;
import static org.junit.Assert.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class MissionTest {
    @Test public void gridCommandsBoundedAndReturnNearHome(){
        Mission m=Mission.grid(4,4,1,120,30);assertEquals("Sisir area",m.name);assertTrue(m.photos>=10);assertTrue(m.distanceMeters>20);
        for(Mission.Step step:m.steps){assertTrue(step.capture()||TelloClient.valid(step.command));assertTrue(Double.isFinite(step.x));assertTrue(Double.isFinite(step.heading));}
        Mission.Step last=m.steps.get(m.steps.size()-1);assertTrue(Math.hypot(last.x,last.y)<.04);assertTrue(m.durationSeconds<480);
    }
    @Test public void orbitHasMultipleViewsAndFacesCenter(){
        Mission m=Mission.orbit(2,120,30);assertEquals(21,m.photos);
        for(Mission.Step step:m.steps)if(step.capture()&&Math.hypot(step.x,step.y)>0.01){double bearing=Math.toDegrees(Math.atan2(-step.x,2-step.y));assertTrue(Math.abs(Mission.shortTurn(step.heading,bearing))<=.6);}
        Mission.Step last=m.steps.get(m.steps.size()-1);assertTrue(Math.hypot(last.x,last.y)<.04);
    }
    @Test public void customDiagonalCommandsMatchRoundedLocalGeometry(){
        Mission m=Mission.custom(Arrays.asList(new Mission.Point(0,0),new Mission.Point(2,2),new Mission.Point(0,2)),120,30);
        double x=0,y=0,heading=0;
        for(Mission.Step s:m.steps){String[] p=s.command.split(" ");if(p[0].equals("cw"))heading=Mission.normalize(heading+Integer.parseInt(p[1]));if(p[0].equals("ccw"))heading=Mission.normalize(heading-Integer.parseInt(p[1]));if(p[0].equals("forward")){int cm=Integer.parseInt(p[1]);x+=Math.sin(Math.toRadians(heading))*cm/100;y+=Math.cos(Math.toRadians(heading))*cm/100;}assertEquals(x,s.x,.00001);assertEquals(y,s.y,.00001);}
        assertTrue(Math.hypot(x,y)<.04);
    }
    @Test public void invalidPlansRejected(){
        for(double v:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-1,9})try{Mission.grid(v,4,1,120,30);fail("invalid width");}catch(IllegalArgumentException expected){}
        try{Mission.grid(8,8,.5,120,10);fail("flight budget");}catch(IllegalArgumentException expected){}
        try{Mission.custom(Arrays.asList(new Mission.Point(0,0),new Mission.Point(.1,0)),120,30);fail("short leg");}catch(IllegalArgumentException expected){}
        try{Mission.orbit(4,120,30);fail("radius limit");}catch(IllegalArgumentException expected){}
    }
    @Test public void whitelistRejectsGpsEduAndUnboundedFlightCommands(){
        for(String s:new String[]{"forward 501","forward 0","cw 3600","speed 100","go 10 10 10 50","mon","jump 1 2 3 4 5","rc 100 100 100 100","takeoff\nland","emergency"})assertFalse(s,TelloClient.valid(s));
        for(String s:new String[]{"command","takeoff","land","forward 20","up 100","ccw 180","speed 10"})assertTrue(s,TelloClient.valid(s));
    }
    @Test public void telemetryRequiresFiniteFreshReportedValues(){
        assertNull(Telemetry.parse("h:0;",10));assertNull(Telemetry.parse("bat:40;h:NaN;",10));assertNull(Telemetry.parse("bat:101;h:0;",10));
        Telemetry t=Telemetry.parse("bat:50;h:123;vgx:2;vgy:-3;yaw:179;time:20;",1000);assertNotNull(t);assertEquals(123,t.heightCm);assertEquals(179,t.yaw);assertTrue(t.fresh(4000));assertFalse(t.fresh(4001));assertFalse(t.fresh(999));
    }
    @Test public void movementTimeoutIsNotRetriedOrFollowedByMoreMovement()throws Exception{
        InetAddress host=InetAddress.getByName("127.0.0.1");
        try(DatagramSocket fake=new DatagramSocket(0,host)){
            fake.setSoTimeout(100);AtomicBoolean done=new AtomicBoolean();AtomicInteger moves=new AtomicInteger();
            Thread server=new Thread(()->{byte[] b=new byte[512];while(!done.get())try{DatagramPacket p=new DatagramPacket(b,b.length);fake.receive(p);String s=new String(b,0,p.getLength(),StandardCharsets.US_ASCII);if(s.equals("command"))fake.send(new DatagramPacket(new byte[]{'o','k'},2,p.getAddress(),p.getPort()));if(s.startsWith("forward"))moves.incrementAndGet();}catch(Exception ignored){}});server.start();
            TelloClient c=new TelloClient("127.0.0.1",fake.getLocalPort(),0,0,socket->{},new TelloClient.Listener(){public void state(Telemetry s){}public void event(String m){}});
            try{
                CountDownLatch connected=new CountDownLatch(1);c.connect((ok,r)->{assertTrue(ok);connected.countDown();});assertTrue(connected.await(2,TimeUnit.SECONDS));
                AtomicReference<String> reply=new AtomicReference<>();
                CountDownLatch failed=new CountDownLatch(1);c.send("forward 100",400,(ok,r)->{assertFalse(ok);reply.set(r);failed.countDown();});assertTrue(failed.await(2,TimeUnit.SECONDS));
                assertTrue(reply.get().startsWith(TelloClient.NO_REPLY));assertTrue(c.uncertain());
                // 1.8.4: the session survives a lost reply, but a silent drone (no answer to battery?) blocks any further movement.
                CountDownLatch denied=new CountDownLatch(1);c.send("forward 20",400,(ok,r)->{assertFalse(ok);denied.countDown();});assertTrue(denied.await(8,TimeUnit.SECONDS));
                assertEquals(1,moves.get());assertFalse(c.ready());
            }finally{c.close();done.set(true);server.join(500);}
        }
    }
    /** Field case 29 Nov: the "ok" of a move arrives after the timeout. It must not acknowledge the NEXT move. */
    @Test public void lateOkIsConsumedByResyncAndNeverAcknowledgesNextMove()throws Exception{
        InetAddress host=InetAddress.getByName("127.0.0.1");
        try(DatagramSocket fake=new DatagramSocket(0,host)){
            fake.setSoTimeout(100);AtomicBoolean done=new AtomicBoolean();List<String> seen=Collections.synchronizedList(new ArrayList<>());
            Thread server=new Thread(()->{byte[] b=new byte[512];DatagramPacket pendingFor=null;long lateAt=0;while(!done.get())try{
                if(pendingFor!=null&&System.currentTimeMillis()>=lateAt){fake.send(new DatagramPacket(new byte[]{'o','k'},2,pendingFor.getAddress(),pendingFor.getPort()));pendingFor=null;}
                DatagramPacket p=new DatagramPacket(b,b.length);fake.receive(p);String s=new String(b,0,p.getLength(),StandardCharsets.US_ASCII);seen.add(s);
                InetAddress a=p.getAddress();int port=p.getPort();
                if(s.equals("command"))fake.send(new DatagramPacket("ok".getBytes(),2,a,port));
                else if(s.equals("forward 100")){pendingFor=new DatagramPacket(new byte[0],0,a,port);lateAt=System.currentTimeMillis()+600;} // reply late, after the 400 ms timeout
                else if(s.equals("battery?")){Thread.sleep(250);fake.send(new DatagramPacket("87".getBytes(),2,a,port));}
                else if(s.equals("forward 20")){Thread.sleep(150);fake.send(new DatagramPacket("error".getBytes(),5,a,port));}
            }catch(SocketTimeoutException idle){}catch(Exception ignored){}});server.start();
            TelloClient c=new TelloClient("127.0.0.1",fake.getLocalPort(),0,0,socket->{},new TelloClient.Listener(){public void state(Telemetry s){}public void event(String m){}});
            try{
                CountDownLatch connected=new CountDownLatch(1);c.connect((ok,r)->connected.countDown());assertTrue(connected.await(2,TimeUnit.SECONDS));
                CountDownLatch lost=new CountDownLatch(1);c.send("forward 100",400,(ok,r)->{assertFalse(ok);lost.countDown();});assertTrue(lost.await(2,TimeUnit.SECONDS));
                Thread.sleep(450); // the late "ok" is now waiting in the socket
                AtomicReference<String> next=new AtomicReference<>();AtomicBoolean nextOk=new AtomicBoolean(true);CountDownLatch answered=new CountDownLatch(1);
                c.send("forward 20",2000,(ok,r)->{nextOk.set(ok);next.set(r);answered.countDown();});assertTrue(answered.await(6,TimeUnit.SECONDS));
                assertFalse("late ok must not acknowledge forward 20",nextOk.get());assertEquals("error",next.get());
                assertFalse(c.uncertain());assertTrue(c.ready());
                assertEquals(Arrays.asList("command","forward 100","battery?","forward 20"),new ArrayList<>(seen));
            }finally{c.close();done.set(true);server.join(500);}
        }
    }
}
