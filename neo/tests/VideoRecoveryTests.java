import id.zekken.moontopia.core.VideoRecovery;
public class VideoRecoveryTests {
    public static void main(String[] args){
        VideoRecovery r=new VideoRecovery();
        assert !r.tick(0,false,false);
        assert !r.tick(5000,true,false);
        assert !r.tick(8499,true,false);
        assert r.tick(8500,true,false);
        assert !r.tick(12000,true,false);
        assert r.tick(15500,true,false);
        assert !r.tick(16000,true,true);
        assert !r.tick(21000,true,false);
        for(int t=22000;t<80000;t+=100)assert !r.tick(t,true,true);
        assert r.tick(83500,true,false);
        assert !r.tick(95000,false,false);
        assert !r.tick(105000,true,false);
        assert r.total()==3;
        System.out.println("PASS video recovery, cooldown, stable playback, session reset");
    }
}
