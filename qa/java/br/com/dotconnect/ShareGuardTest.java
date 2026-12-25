package br.com.dotconnect;
import java.io.*;
import java.net.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class ShareGuardTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    static boolean allowed(SessionGate.State state,boolean interactive,boolean unlocked,boolean visible,long now){
        return ShareGuard.allowed(state,true,false,true,interactive,unlocked,visible,now,100);
    }
    static void reject(ShareGuard.Permit guard, int bytesExpected)throws Exception{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try{
            FrameTransport.send(new DataOutputStream(bytes),new DataInputStream(new ByteArrayInputStream(new byte[]{1})),new byte[]{1,2,3},guard);
            throw new AssertionError("revoked frame accepted");
        }catch(FrameTransport.Revoked expected){check(bytes.size()==bytesExpected);}
    }
    public static void main(String[] args)throws Exception{
        check(allowed(SessionGate.State.ACTIVE,true,true,true,99));
        check(!allowed(SessionGate.State.STOPPING,true,true,true,99));
        check(!allowed(SessionGate.State.STARTING,true,true,true,99));
        check(!allowed(SessionGate.State.IDLE,true,true,true,99));
        check(!allowed(SessionGate.State.ACTIVE,false,true,true,99));
        check(!allowed(SessionGate.State.ACTIVE,true,false,true,99));
        check(!allowed(SessionGate.State.ACTIVE,true,true,false,99));
        check(!allowed(SessionGate.State.ACTIVE,true,true,true,100));
        check(!ShareGuard.allowed(SessionGate.State.ACTIVE,true,false,false,true,true,true,99,100));
        check(!ShareGuard.allowed(SessionGate.State.ACTIVE,true,true,true,true,true,true,99,100));
        final AtomicBoolean active=new AtomicBoolean(true);
        final ShareGuard.Permit permit=new ShareGuard.Permit(){public boolean allowed(){return active.get();}};
        FrameSlot<String> slot=new FrameSlot<String>(new FrameSlot.Disposer<String>(){public void dispose(String s){}});
        long gen=slot.begin();check(slot.publish(gen,"frame",permit));active.set(false);
        check(!slot.publish(gen,"not allowed",permit));
        check(slot.copy(gen,new FrameSlot.Copier<String>(){public String copy(String s){return s;}},permit)==null);
        // Revocation after compression and before any framing: zero bytes.
        reject(permit,0);
        final AtomicInteger checks=new AtomicInteger();
        reject(new ShareGuard.Permit(){public boolean allowed(){return checks.incrementAndGet()==1;}},4); // header in transit, no payload
        checks.set(0);
        reject(new ShareGuard.Permit(){public boolean allowed(){return checks.incrementAndGet()<=2;}},7); // payload already written cannot be recalled
        // Actual local TCP: raw abort releases a blocked network read without waiting for ACK.
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            Socket client=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort());
            Socket peer=server.accept()){
            final TransportSockets sockets=new TransportSockets();sockets.attachRaw(client);
            final CountDownLatch reading=new CountDownLatch(1),done=new CountDownLatch(1);
            Thread worker=new Thread(new Runnable(){public void run(){reading.countDown();try{client.getInputStream().read();}catch(IOException expected){}finally{done.countDown();}}});
            worker.start();check(reading.await(2,TimeUnit.SECONDS));check(sockets.abort());check(sockets.isClosed());
            check(done.await(2,TimeUnit.SECONDS));worker.join(2000);check(!worker.isAlive());
        }
        System.out.println("PASS absolute deadline/lock/notifications/state; guarded frame slot; post-encode revocation; in-flight header/payload; raw TCP abort releases blocked read");
    }
}
