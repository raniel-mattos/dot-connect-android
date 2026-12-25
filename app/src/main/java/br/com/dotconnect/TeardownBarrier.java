package br.com.dotconnect;

/** Three independent resource owners must acknowledge closure before idle. */
final class TeardownBarrier {
    enum Resource { CAPTURE, TRANSPORT, PROJECTION }
    private final int[] outcomes=new int[3]; // 0 pending, 1 closed, -1 failed
    synchronized void acknowledge(Resource resource,boolean closed){
        int index=resource.ordinal();
        if(outcomes[index]==0)outcomes[index]=closed?1:-1;
    }
    synchronized boolean mayStopProjection(){return outcomes[Resource.CAPTURE.ordinal()]==1;}
    synchronized boolean ready(){
        for(int outcome:outcomes)if(outcome!=1)return false;
        return true;
    }
    synchronized boolean failed(){
        for(int outcome:outcomes)if(outcome==-1)return true;
        return false;
    }
}
