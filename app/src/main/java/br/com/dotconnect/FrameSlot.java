package br.com.dotconnect;

/** Latest frame belongs to exactly one capture generation. Stale frames are disposed. */
final class FrameSlot<T> {
    interface Disposer<T>{void dispose(T frame);}
    interface Copier<T>{T copy(T frame);}
    private final Disposer<T> disposer;
    private long counter;
    private long active;
    private T latest;
    FrameSlot(Disposer<T> disposer){this.disposer=disposer;}
    synchronized long begin(){
        clear();
        active=++counter;
        return active;
    }
    synchronized boolean isCurrent(long generation){return generation!=0&&generation==active;}
    synchronized boolean publish(long generation,T frame,ShareGuard.Permit permit){
        if(!isCurrent(generation)||!permit.allowed()){disposer.dispose(frame);return false;}
        clear();latest=frame;return true;
    }
    synchronized T copy(long generation,Copier<T> copier,ShareGuard.Permit permit){
        return isCurrent(generation)&&latest!=null&&permit.allowed()?copier.copy(latest):null;
    }
    synchronized T copyActive(Copier<T> copier,ShareGuard.Permit permit){return copy(active,copier,permit);}
    synchronized void end(long generation){
        if(!isCurrent(generation))return;
        active=0;clear();
    }
    private void clear(){if(latest!=null){T old=latest;latest=null;disposer.dispose(old);}}
}
