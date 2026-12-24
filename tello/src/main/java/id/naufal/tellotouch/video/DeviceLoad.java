package id.naufal.tellotouch.video;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

/** Polled at most once a second, never on the UDP/codec threads. No performance/OS settings changed. */
public final class DeviceLoad {
    private final PowerManager power;private long next;private int thermal;
    public DeviceLoad(Context context){power=(PowerManager)context.getSystemService(Context.POWER_SERVICE);}
    public int thermal(long now){
        if(now>=next){next=now+1000;if(Build.VERSION.SDK_INT>=29&&power!=null)try{thermal=power.getCurrentThermalStatus();}catch(RuntimeException ignored){}}
        return thermal;
    }
}
