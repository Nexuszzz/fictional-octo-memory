package id.zekken.moontopia.core;

/** One frame in flight, no inference queue, adaptive maximum two analyses per second. */
public final class PersonFrameGate {
    public static final long BASE_INTERVAL_MS=500,MAX_INTERVAL_MS=2000,MAX_AGE_MS=1000;
    public static final class Ticket {
        public final long generation,id,frameAt;
        private Ticket(long generation,long id,long frameAt){this.generation=generation;this.id=id;this.frameAt=frameAt;}
    }
    private long generation,nextId,lastAdmitted=Long.MIN_VALUE,intervalMs=BASE_INTERVAL_MS;
    private Ticket inFlight;
    public long admitted,skipped,stale;
    public Ticket acquire(long frameAt,long now){return acquire(frameAt,now,BASE_INTERVAL_MS);}
    public Ticket acquire(long frameAt,long now,long floorMs){
        long interval=Math.max(intervalMs,Math.max(BASE_INTERVAL_MS,Math.min(MAX_INTERVAL_MS,floorMs)));
        if(inFlight!=null||now<frameAt||now-frameAt>200||(lastAdmitted!=Long.MIN_VALUE&&(now<lastAdmitted||now-lastAdmitted<interval))){skipped++;return null;}
        inFlight=new Ticket(generation,++nextId,frameAt);lastAdmitted=now;admitted++;return inFlight;
    }
    public boolean complete(Ticket ticket,long now,long workMs){
        if(ticket==null||ticket!=inFlight)return false;
        inFlight=null;
        if(workMs>=0){long wanted=Math.max(BASE_INTERVAL_MS,Math.min(MAX_INTERVAL_MS,workMs>MAX_INTERVAL_MS/3?MAX_INTERVAL_MS:workMs*3));intervalMs=(intervalMs+wanted)/2;}
        boolean valid=ticket.generation==generation&&now>=ticket.frameAt&&now-ticket.frameAt<=MAX_AGE_MS;
        if(!valid)stale++;
        return valid;
    }
    /** Invalidating never frees an in-use frame or admits work before its consumer finishes. */
    public void invalidate(){generation++;lastAdmitted=Long.MIN_VALUE;}
    public boolean current(Ticket ticket){return ticket!=null&&ticket==inFlight&&ticket.generation==generation;}
    public boolean busy(){return inFlight!=null;}
    public long intervalMs(){return intervalMs;}
    public static boolean fresh(long frameAt,long now){return now>=frameAt&&now-frameAt<=MAX_AGE_MS;}
}
