package br.com.dotconnect;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class FrameSlotTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        final AtomicInteger disposed=new AtomicInteger();
        final FrameSlot<String> slot=new FrameSlot<String>(new FrameSlot.Disposer<String>(){public void dispose(String s){disposed.incrementAndGet();}});
        FrameSlot.Copier<String> copy=new FrameSlot.Copier<String>(){public String copy(String s){return s;}};
        final long old=slot.begin();
        check(slot.publish(old,"old shown"));
        final CountDownLatch inFlight=new CountDownLatch(1),resume=new CountDownLatch(1);
        final AtomicBoolean accepted=new AtomicBoolean(true);
        Thread stale=new Thread(new Runnable(){public void run(){
            check(slot.isCurrent(old));inFlight.countDown();
            try{resume.await();}catch(InterruptedException e){throw new AssertionError(e);}
            accepted.set(slot.publish(old,"old in flight"));
        }});
        stale.start();inFlight.await();
        slot.end(old);check(slot.copyActive(copy)==null);check(disposed.get()==1);
        long next=slot.begin();check(next!=old);check(slot.publish(next,"new frame"));
        resume.countDown();stale.join();
        check(!accepted.get());check(disposed.get()==2);
        check(slot.copy(old,copy)==null);check("new frame".equals(slot.copy(next,copy)));
        slot.end(old);check("new frame".equals(slot.copyActive(copy)));
        slot.end(next);check(slot.copyActive(copy)==null);check(disposed.get()==3);
        System.out.println("PASS frame generation: callback in flight rejected after stop/start, no stale read or stale invalidation");
    }
}
