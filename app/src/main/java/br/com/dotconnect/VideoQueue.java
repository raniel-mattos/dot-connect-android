package br.com.dotconnect;

import java.util.ArrayDeque;
import java.util.Arrays;

/** One generation, bounded access units. Overflow drops whole GOP until actual IDR + SPS/PPS. */
final class VideoQueue {
    static final int MAX_UNITS=3, MAX_BYTES=1024*1024;
    static final long MAX_AGE_MS=350;
    static final class Unit {
        final byte[] data,config;final boolean key;final long pts,queuedAt,epoch;
        Unit(byte[] d,byte[] c,boolean k,long p,long q){this(d,c,k,p,q,0);}
        Unit(byte[] d,byte[] c,boolean k,long p,long q,long e){data=d;config=c;key=k;pts=p;queuedAt=q;epoch=e;}
        int bytes(){return data.length+(config==null?0:config.length);}
        void dispose(){Arrays.fill(data,(byte)0);if(config!=null)Arrays.fill(config,(byte)0);}
    }
    private final ArrayDeque<Unit> queue=new ArrayDeque<Unit>();
    private long counter,active,dropped,streamEpoch,maxPts;
    private int bytes;
    private boolean awaitingKey=true,syncRequested;
    private byte[] config;
    synchronized long begin(){return begin(DurationMode.FINITE);}
    synchronized long begin(int mode){maxPts=DurationMode.maxPts(mode);clear();active=++counter;streamEpoch=1;dropped=0;awaitingKey=true;syncRequested=true;return active;}
    synchronized boolean current(long generation){return generation!=0&&generation==active;}
    synchronized long epoch(long generation){return current(generation)?streamEpoch:0;}
    synchronized boolean current(long generation,long epoch){return current(generation)&&epoch==streamEpoch;}
    synchronized long resetStream(long generation,ShareGuard.Permit permit){
        if(!current(generation)||!permit.allowed())return 0;
        clear();syncRequested=true;return ++streamEpoch;
    }
    synchronized long dropped(long generation){return current(generation)?dropped:0;}
    synchronized boolean takeSyncRequest(long generation,ShareGuard.Permit permit){
        if(!current(generation)||!permit.allowed()||!syncRequested)return false;
        syncRequested=false;return true;
    }
    synchronized void config(long generation,byte[] value,ShareGuard.Permit permit){config(generation,streamEpoch,value,permit);}
    synchronized void config(long generation,long epoch,byte[] value,ShareGuard.Permit permit){
        if(!current(generation,epoch)||!permit.allowed()||!AvcBitstream.completeConfig(value))return;
        if(Arrays.equals(config,value))return;
        clearQueue();if(config!=null)Arrays.fill(config,(byte)0);
        config=value.clone();awaitingKey=true;syncRequested=true;
    }
    /** Takes ownership of encoded data, zeroes discarded payloads. */
    synchronized boolean offer(long generation,byte[] data,boolean key,long pts,long queuedAt,ShareGuard.Permit permit){return offer(generation,streamEpoch,data,key,pts,queuedAt,permit);}
    synchronized boolean offer(long generation,long epoch,byte[] data,boolean key,long pts,long queuedAt,ShareGuard.Permit permit){
        if(data==null)return false;
        if(!current(generation,epoch)||!permit.allowed()||data.length==0||data.length>AvcBitstream.MAX_PACKET||pts<0||pts>maxPts){
            Arrays.fill(data,(byte)0);return false;
        }
        if(key){
            if(config==null||data.length+config.length>MAX_BYTES){dropped++;clearQueue();awaitingKey=true;syncRequested=true;Arrays.fill(data,(byte)0);return false;}
            clearQueue();awaitingKey=false;syncRequested=false;
            Unit unit=new Unit(data,config.clone(),true,pts,queuedAt,epoch);queue.add(unit);bytes=unit.bytes();return true;
        }
        if(awaitingKey||queue.size()>=MAX_UNITS||bytes+data.length>MAX_BYTES||(!queue.isEmpty()&&queuedAt-queue.peek().queuedAt>MAX_AGE_MS)){
            dropped++;clearQueue();awaitingKey=true;syncRequested=true;Arrays.fill(data,(byte)0);return false;
        }
        Unit unit=new Unit(data,null,false,pts,queuedAt,epoch);queue.add(unit);bytes+=unit.bytes();return true;
    }
    synchronized void resync(long generation,ShareGuard.Permit permit){resync(generation,streamEpoch,permit);}
    synchronized void resync(long generation,long epoch,ShareGuard.Permit permit){
        if(!current(generation,epoch)||!permit.allowed())return;
        clearQueue();awaitingKey=true;syncRequested=true;dropped++;
    }
    synchronized Unit poll(long generation,long now,ShareGuard.Permit permit){
        if(!current(generation)||!permit.allowed())return null;
        if(!queue.isEmpty()&&now-queue.peek().queuedAt>MAX_AGE_MS){clearQueue();awaitingKey=true;syncRequested=true;return null;}
        Unit unit=queue.poll();if(unit!=null)bytes-=unit.bytes();return unit;
    }
    synchronized int size(){return queue.size();}
    synchronized int bytes(){return bytes;}
    synchronized void end(long generation){if(current(generation)){active=0;clear();}}
    private void clearQueue(){while(!queue.isEmpty()){queue.remove().dispose();dropped++;}bytes=0;}
    private void clear(){clearQueue();if(config!=null){Arrays.fill(config,(byte)0);config=null;}awaitingKey=true;syncRequested=false;}
}
