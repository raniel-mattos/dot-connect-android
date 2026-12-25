package br.com.dotconnect;
public final class SessionGateTest {
    static void check(boolean x){if(!x)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        SessionGate g=new SessionGate();
        check(g.begin());check(!g.begin());check(g.state()==SessionGate.State.STARTING);
        check(g.activate());check(!g.begin());check(g.stop());check(!g.begin());check(!g.activate());
        g.completed(false);check(g.state()==SessionGate.State.STOPPING);check(!g.begin());
        g.completed(true);check(g.state()==SessionGate.State.IDLE);
        check(g.begin());g.cancelledBeforeDispatch();check(g.state()==SessionGate.State.IDLE);
        check(g.begin());check(g.stop());check(!g.activate());g.completed(true);check(g.state()==SessionGate.State.IDLE);
        final SessionGate concurrent=new SessionGate();final java.util.concurrent.atomic.AtomicInteger winners=new java.util.concurrent.atomic.AtomicInteger();
        Thread[] threads=new Thread[24];
        for(int i=0;i<threads.length;i++){threads[i]=new Thread(new Runnable(){public void run(){if(concurrent.begin())winners.incrementAndGet();}});threads[i].start();}
        for(Thread t:threads)t.join();
        check(winners.get()==1);check(concurrent.state()==SessionGate.State.STARTING);
        System.out.println("PASS lifecycle gate: denied duplicate starts, failed cleanup, stop/start race, 24 concurrent starts");
    }
}
