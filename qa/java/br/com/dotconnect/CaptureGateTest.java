package br.com.dotconnect;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CaptureGateTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    static void waitFor(CountDownLatch l){try{check(l.await(3,TimeUnit.SECONDS));}catch(InterruptedException e){throw new AssertionError(e);}}
    public static void main(String[] args)throws Exception{
        final CaptureGate gate=new CaptureGate();
        final CountDownLatch reading=new CountDownLatch(1),finishRead=new CountDownLatch(1),networkBlocked=new CountDownLatch(1),finishNetwork=new CountDownLatch(1),closeStarted=new CountDownLatch(1),closeDone=new CountDownLatch(1);
        final AtomicBoolean imageClosed=new AtomicBoolean(),readerClosed=new AtomicBoolean(),unexpectedRead=new AtomicBoolean();
        check(gate.read(new CaptureGate.Read<String>(){public String read(){unexpectedRead.set(true);return "bad";}})==null);
        gate.enable();
        Thread capture=new Thread(new Runnable(){public void run(){
            String frame=gate.read(new CaptureGate.Read<String>(){public String read(){
                reading.countDown();waitFor(finishRead);imageClosed.set(true);return "copied";
            }});
            check("copied".equals(frame));
            networkBlocked.countDown();waitFor(finishNetwork);
        }});
        Thread closer=new Thread(new Runnable(){public void run(){
            closeStarted.countDown();
            check(gate.close(new CaptureGate.Close(){public boolean close(){
                check(imageClosed.get());readerClosed.set(true);return true;
            }}));closeDone.countDown();
        }});
        capture.start();waitFor(reading);closer.start();waitFor(closeStarted);
        check(!readerClosed.get()); // reader cannot close while native image read is in flight.
        finishRead.countDown();waitFor(networkBlocked);waitFor(closeDone);
        check(readerClosed.get()); // network is still blocked, but close completed independently.
        check(gate.read(new CaptureGate.Read<String>(){public String read(){unexpectedRead.set(true);return "bad";}})==null);
        check(!unexpectedRead.get());
        finishNetwork.countDown();capture.join(3000);closer.join(3000);
        check(!capture.isAlive()&&!closer.isAlive());
        // Close error still blocks reads; a later explicit resource cleanup may succeed.
        gate.enable();check(!gate.close(new CaptureGate.Close(){public boolean close(){return false;}}));
        check(gate.read(new CaptureGate.Read<String>(){public String read(){unexpectedRead.set(true);return "bad";}})==null);
        check(!unexpectedRead.get());
        check(gate.close(new CaptureGate.Close(){public boolean close(){return true;}}));
        System.out.println("PASS native read/close serialized; blocked transport does not delay reader cleanup; failed cleanup denies reads");
    }
}
