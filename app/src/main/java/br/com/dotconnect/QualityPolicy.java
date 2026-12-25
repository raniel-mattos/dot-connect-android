package br.com.dotconnect;

/** Local quality preference with conservative adaptive fallback; never changes consent/duration. */
final class QualityPolicy {
    static final int FLUID=0,BALANCED=1,SHARP=2;
    static final long SAMPLE_MS=3000,DOWN_MS=12000,UP_MS=30000;
    private int preferred=BALANCED,effective=BALANCED,busy,clean;
    private long lastSample,lastChange;
    private boolean initialized;
    static boolean valid(int q){return q>=FLUID&&q<=SHARP;}
    static int maxSide(int q){if(!valid(q))throw new IllegalArgumentException("Qualidade inválida");return q==SHARP?1080:q==BALANCED?960:720;}
    static String label(int q){return q==SHARP?"Nítido 1080":q==BALANCED?"Equilibrado 960":"Fluido 720";}
    static int bitrateCap(int side){return side>960?3500000:side>720?2500000:1500000;}
    static int adaptiveBitrate(int current,int initial,int minimum,long drops){
        if(minimum<1||initial<minimum||current<minimum||current>initial)throw new IllegalArgumentException("Bitrate inválido");
        long target=current;
        if(drops>=2)target=Math.min(current,Math.max(350000,current*80L/100));
        else if(drops==0&&current<initial)target=Math.min(initial,current+Math.max(1,initial/10));
        return (int)Math.max(minimum,Math.min(initial,target));
    }
    static int thermalCap(int thermal){return thermal>=3?FLUID:thermal==2||thermal<0?BALANCED:SHARP;}
    synchronized int preferred(){return preferred;}
    synchronized int effective(){return effective;}
    synchronized boolean choose(int q,long now,int thermal){
        if(!valid(q))throw new IllegalArgumentException("Qualidade inválida");
        if(initialized&&q==preferred&&effective<=thermalCap(thermal))return false;
        initialized=true;preferred=q;int target=Math.min(q,thermalCap(thermal));
        busy=clean=0;lastSample=now;lastChange=now;
        if(target==effective)return false;effective=target;return true;
    }
    /** Samples genuine recent video ACK/queue pressure only; static screen isn't congestion. */
    synchronized boolean sample(long now,int thermal,boolean fresh,long drops,long ackMs,long ageMs,int depth){
        int cap=Math.min(preferred,thermalCap(thermal));
        if(effective>cap){effective=cap;busy=clean=0;lastChange=lastSample=now;return true;}
        if(now-lastSample<SAMPLE_MS)return false;
        lastSample=now;
        if(!fresh){busy=clean=0;return false;}
        boolean pressure=ackMs>=180||ageMs>=180||depth>=2||(drops>=2&&(ackMs>=110||ageMs>=100));
        boolean stable=!pressure&&drops<=1&&ackMs<100&&ageMs<100&&depth<=1;
        busy=pressure?Math.min(3,busy+1):0;clean=stable?Math.min(8,clean+1):0;
        if(busy>=2&&effective>FLUID&&now-lastChange>=DOWN_MS){effective--;busy=clean=0;lastChange=now;return true;}
        if(clean>=6&&effective<cap&&now-lastChange>=UP_MS){effective++;busy=clean=0;lastChange=now;return true;}
        return false;
    }
}
