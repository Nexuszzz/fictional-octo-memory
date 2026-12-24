import id.zekken.moontopia.core.PersonBox;
import id.zekken.moontopia.core.PersonFrameGate;
import id.zekken.moontopia.core.PersonGeometry;
import id.zekken.moontopia.core.PersonPreviewBudget;

public final class PersonPipelineTests {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static void near(float actual,float expected,String why){check(Math.abs(actual-expected)<.0001f,why+": "+actual);}
    public static void main(String[] args){
        PersonFrameGate gate=new PersonFrameGate();
        PersonFrameGate.Ticket a=gate.acquire(1000,1000);check(a!=null,"first frame admitted");
        for(int i=0;i<100;i++)check(gate.acquire(1001+i,1001+i)==null,"busy frames are dropped, never queued");
        gate.invalidate();check(gate.busy(),"cancellation keeps bitmap owned until completion");
        check(gate.acquire(1600,1600)==null,"invalidate cannot create overlapping inference");
        check(!gate.complete(a,1600,100),"result invalidated by mode/focus generation");
        check(!gate.busy(),"completion releases owned ticket");
        PersonFrameGate.Ticket b=gate.acquire(1700,1700);check(b!=null,"new generation admits next frame");
        check(!gate.complete(a,1701,0)&&gate.busy(),"old duplicate completion cannot free new ticket");
        check(gate.complete(b,1800,100),"fresh current result accepted");
        check(gate.acquire(1850,1850)==null,"AI capped at two frames per second");
        PersonFrameGate.Ticket c=gate.acquire(2300,2300);check(c!=null,"interval permits next frame");
        check(!gate.complete(c,3301,700),"slow stale result never drawn");
        check(gate.intervalMs()>PersonFrameGate.BASE_INTERVAL_MS,"slow inference reduces sampling rate");
        check(gate.acquire(3200,3401)==null,"already stale source frame refused");
        check(gate.acquire(5000,4999)==null,"future timestamp refused");
        check(PersonFrameGate.fresh(100,1100),"freshness includes exact boundary");
        check(!PersonFrameGate.fresh(100,1101),"expired overlay is not live");
        check(!PersonFrameGate.fresh(100,99),"future overlay is not live");
        PersonGeometry.Fit input=PersonGeometry.fit(320,320,1920,1080);
        near(input.left,0,"landscape left");near(input.top,70,"landscape letterbox");near(input.width,320,"landscape width");near(input.height,180,"landscape height");
        PersonBox full=PersonGeometry.person(new float[]{70f/320,0,250f/320,1},0,.9f,.45f,input,320);
        check(full!=null,"letterboxed full image maps");near(full.left,0,"image left");near(full.top,0,"image top");near(full.right,1,"image right");near(full.bottom,1,"image bottom");
        PersonGeometry.Fit output=PersonGeometry.fit(1000,1000,1920,1080);near(output.top,218.75f,"display fit matches camera contain fit");
        PersonGeometry.Fit portrait=PersonGeometry.fit(320,320,1080,1920);near(portrait.left,70,"portrait letterbox");
        check(PersonGeometry.person(new float[]{0,0,1,1},1,.9f,.45f,input,320)==null,"non-person class ignored");
        check(PersonGeometry.person(new float[]{0,0,1,1},0,.44f,.45f,input,320)==null,"below threshold ignored");
        check(PersonGeometry.person(new float[]{0,0,1,1},0,1.01f,.45f,input,320)==null,"out-of-range confidence ignored");
        check(PersonGeometry.person(new float[]{0,0,1,1},Float.NaN,.9f,.45f,input,320)==null,"NaN class ignored");
        check(PersonGeometry.person(new float[]{0,Float.POSITIVE_INFINITY,1,1},0,.9f,.45f,input,320)==null,"nonfinite box ignored");
        check(PersonGeometry.person(new float[]{0,0},0,.9f,.45f,input,320)==null,"malformed box ignored");
        check(PersonGeometry.person(new float[]{1,1,0,0},0,.9f,.45f,input,320)==null,"reversed box ignored");
        check(PersonGeometry.person(new float[]{0,0,.1f,1},0,.9f,.45f,input,320)==null,"box only in letterbox ignored");
        boolean failed=false;try{PersonGeometry.fit(Float.NaN,320,1920,1080);}catch(IllegalArgumentException e){failed=true;}check(failed,"invalid frame dimensions rejected");
        check(gate.admitted==3&&gate.stale==2,"diagnostic counters reflect dropped stale results");
        PersonPreviewBudget preview=new PersonPreviewBudget();
        preview.update(-1,0,0);check(preview.allowed()&&preview.intervalFloorMs()==500,"initial unknown FPS does not fabricate pressure");
        preview.update(30,0,100);check(preview.level()==0,"healthy presented video permits two AI samples per second");
        preview.update(22,0,200);check(preview.level()==1&&preview.intervalFloorMs()==1000,"low presented FPS immediately halves AI admission");
        preview.update(12,0,300);check(!preview.allowed(),"seriously low presented FPS pauses AI");
        preview.update(30,0,400);check(!preview.allowed(),"healthy sample cannot instantly restart AI");
        preview.update(30,0,2399);check(!preview.allowed(),"recovery waits full hysteresis");
        preview.update(30,0,2400);check(preview.level()==0&&preview.allowed(),"two seconds healthy video recovers AI");
        preview.update(30,3,2500);check(preview.level()==1,"decoder queue pressure throttles even with healthy FPS");
        preview.update(30,8,2600);check(!preview.allowed(),"large decoder queue pauses AI before another copy");
        preview.update(30,0,2700);preview.update(30,8,4600);preview.update(30,0,4700);preview.update(30,0,6600);
        check(!preview.allowed(),"renewed pressure restarts recovery timer");
        preview.update(30,0,6700);check(preview.allowed(),"stable recovery after renewed pressure succeeds");
        preview.update(0,0,6800);check(!preview.allowed(),"measured zero FPS differs from unknown measurement");
        preview.update(30,0,6900);preview.update(30,0,6000);preview.update(30,0,7999);check(!preview.allowed(),"clock rewind never shortcuts recovery");
        preview.update(30,0,8000);check(preview.allowed(),"recovery works after clock epoch reset");
        PersonFrameGate limited=new PersonFrameGate();PersonFrameGate.Ticket first=limited.acquire(0,0,1000);
        check(first!=null&&limited.complete(first,20,20),"first admitted frame with preview floor");
        check(limited.acquire(600,600,1000)==null,"preview budget prevents otherwise admissible half-second frame");
        check(limited.acquire(1000,1000,1000)!=null,"preview admission resumes at one second");
        System.out.println("PASS: "+checks+" person geometry/scheduling checks");
    }
}
