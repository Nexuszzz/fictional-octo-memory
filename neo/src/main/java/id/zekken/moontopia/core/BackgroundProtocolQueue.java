package id.zekken.moontopia.core;

import java.util.LinkedHashMap;
import java.util.List;

/** Coalesce only unsent periodic commands; reliable transport slots are never removed. */
public final class BackgroundProtocolQueue {
    private final LinkedHashMap<String,byte[]> pending=new LinkedHashMap<>();
    public synchronized void offer(byte[] bytes){
        List<Duml.Packet> frames=Duml.parse(bytes);if(frames.size()!=1)return;
        Duml.Packet p=frames.get(0);
        if(p.set==0x51&&p.id==1){List<Duml.Packet> inner=Duml.parse(p.payload);if(inner.size()!=1)return;p=inner.get(0);}
        String key=p.sender+"/"+p.receiver+"/"+p.set+"/"+p.id+"/"+p.type;
        if(p.set==0x09&&p.id==0xfd&&p.payload.length>=2)key+="/"+Duml.u(p.payload[1]);
        if(!pending.containsKey(key)&&pending.size()>=16)return;
        pending.put(key,bytes.clone());
    }
    public synchronized byte[] poll(){if(pending.isEmpty())return null;String first=pending.keySet().iterator().next();return pending.remove(first);}
    public synchronized int size(){return pending.size();}
    public synchronized void clear(){pending.clear();}
}
