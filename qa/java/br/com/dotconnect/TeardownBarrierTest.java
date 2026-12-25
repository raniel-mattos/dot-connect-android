package br.com.dotconnect;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class TeardownBarrierTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    static void waitFor(CountDownLatch latch){try{check(latch.await(3,TimeUnit.SECONDS));}catch(InterruptedException e){throw new AssertionError(e);}}
    public static void main(String[] args)throws Exception{
        final TeardownBarrier barrier=new TeardownBarrier();
        final SessionGate session=new SessionGate();
        check(session.begin());check(session.activate());check(session.stop());check(!session.begin());
        final CountDownLatch captureRelease=new CountDownLatch(1),transportRelease=new CountDownLatch(1);
        Thread capture=new Thread(new Runnable(){public void run(){waitFor(captureRelease);barrier.acknowledge(TeardownBarrier.Resource.CAPTURE,true);barrier.acknowledge(TeardownBarrier.Resource.PROJECTION,true);}});
        Thread transport=new Thread(new Runnable(){public void run(){waitFor(transportRelease);barrier.acknowledge(TeardownBarrier.Resource.TRANSPORT,true);}});
        capture.start();transport.start();
        check(!barrier.ready());check(!barrier.failed());check(!barrier.mayStopProjection());check(!session.begin());
        captureRelease.countDown();capture.join(3000);check(!capture.isAlive());check(barrier.mayStopProjection());check(!barrier.ready());check(!session.begin());
        transportRelease.countDown();transport.join(3000);check(!transport.isAlive());check(barrier.ready());
        session.completed(barrier.ready());check(session.state()==SessionGate.State.IDLE);
        TeardownBarrier failed=new TeardownBarrier();failed.acknowledge(TeardownBarrier.Resource.TRANSPORT,false);
        failed.acknowledge(TeardownBarrier.Resource.CAPTURE,true);failed.acknowledge(TeardownBarrier.Resource.PROJECTION,true);
        check(failed.failed());check(!failed.ready());failed.acknowledge(TeardownBarrier.Resource.TRANSPORT,true);check(!failed.ready());
        TeardownBarrier captureFailed=new TeardownBarrier();captureFailed.acknowledge(TeardownBarrier.Resource.CAPTURE,false);
        check(!captureFailed.mayStopProjection());captureFailed.acknowledge(TeardownBarrier.Resource.PROJECTION,false);
        captureFailed.acknowledge(TeardownBarrier.Resource.TRANSPORT,true);check(captureFailed.failed());check(!captureFailed.ready());
        System.out.println("PASS three-owner teardown barrier; no IDLE before all acknowledgments; partial failure stays blocked");
    }
}
