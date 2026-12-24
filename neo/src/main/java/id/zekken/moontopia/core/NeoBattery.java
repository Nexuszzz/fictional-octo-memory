package id.zekken.moontopia.core;

/** Neo Battery Dynamic Data 0d/02; independent of General OSD freshness. */
public final class NeoBattery {
    public final int percent;public final long at;
    private NeoBattery(int percent,long at){this.percent=percent;this.at=at;}
    public static NeoBattery parse(Duml.Packet p,long now){
        if(p.set!=0x0d||p.id!=2||p.payload.length<21)return null;
        int percent=Duml.u(p.payload[20]);return percent<=100?new NeoBattery(percent,now):null;
    }
    public boolean fresh(long now){return now>=at&&now-at<=1000;}
}
