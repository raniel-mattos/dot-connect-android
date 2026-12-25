package br.com.dotconnect;

import java.io.IOException;

/** Never start writing an access unit that aged out while waiting for CONFIG ACK. */
final class VideoDispatch {
    interface Clock { long now(); }
    interface Sink { void send(int kind,long pts,byte[] payload)throws IOException; }
    interface Resync { void drop(); }
    interface Current { boolean allowed(); }
    static boolean dispatch(VideoQueue.Unit unit,Clock clock,Sink sink,Resync resync)throws IOException{
        return dispatch(unit,clock,sink,resync,new Current(){public boolean allowed(){return true;}});
    }
    static boolean dispatch(VideoQueue.Unit unit,Clock clock,Sink sink,Resync resync,Current current)throws IOException{
        if(!current.allowed())return false;
        if(clock.now()-unit.queuedAt>VideoQueue.MAX_AGE_MS){resync.drop();return false;}
        if(unit.key)sink.send(VideoTransport.CONFIG,0,unit.config);
        // The CONFIG write/ACK can take much longer than the queue budget.
        if(!current.allowed())return false;
        if(clock.now()-unit.queuedAt>VideoQueue.MAX_AGE_MS){resync.drop();return false;}
        sink.send(unit.key?VideoTransport.KEY:VideoTransport.DELTA,unit.pts,unit.data);
        return true;
    }
}
