package br.com.dotconnect;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class VideoProtocolTest {
    static final byte[] SPS={0,0,0,1,0x67,0x42,0x11};
    static final byte[] PPS={0,0,0,1,0x68,0x12};
    static final byte[] IDR={0,0,0,1,0x65,0x15};
    static final byte[] DELTA={0,0,0,1,0x41,0x16};
    static byte[] cat(byte[] a,byte[] b){byte[] r=Arrays.copyOf(a,a.length+b.length);System.arraycopy(b,0,r,a.length,b.length);return r;}
    static final byte[] CONFIG=cat(SPS,PPS);
    static final ShareGuard.Permit ALLOW=new ShareGuard.Permit(){public boolean allowed(){return true;}};
    static void check(boolean b){if(!b)throw new AssertionError();}
    static void invalid(byte[] b){try{AvcBitstream.normalize(b,4);throw new AssertionError("accepted malformed AVC");}catch(IllegalArgumentException expected){}}
    static byte[] token(){byte[] t=new byte[64];Arrays.fill(t,(byte)'a');return t;}
    static DataInputStream ack(int value){return new DataInputStream(new ByteArrayInputStream(new byte[]{(byte)value}));}
    public static void main(String[] args)throws Exception{
        check(AvcBitstream.completeConfig(CONFIG));
        check(Arrays.equals(AvcBitstream.mergeConfig(PPS,SPS),CONFIG));
        check(Arrays.equals(AvcBitstream.normalize(new byte[]{0,0,0,2,0x65,0x15},4),IDR));
        check(Arrays.equals(AvcBitstream.normalize(new byte[]{0,0,1,0x65,0x15},4),IDR));
        check(AvcBitstream.hasType(IDR,5)&&!AvcBitstream.hasType(DELTA,5));
        check(Arrays.equals(AvcBitstream.withoutConfig(cat(CONFIG,DELTA)),DELTA));
        check(Arrays.equals(AvcBitstream.selectConfig(cat(CONFIG,IDR)),CONFIG));
        byte[] avcc={1,0x42,0,0x1f,(byte)0xff,(byte)0xe1,0,3,0x67,0x42,0x11,1,0,2,0x68,0x12};
        check(Arrays.equals(AvcBitstream.parseConfig(avcc).bytes,CONFIG));
        invalid(new byte[]{0,0,0,0});invalid(new byte[]{0,0,0,9,0x65});invalid(new byte[]{0,0,1,(byte)0x80});invalid(new byte[]{0,0,1});
        VideoQueue q=new VideoQueue();long gen=q.begin();
        byte[] orphan=DELTA.clone();check(!q.offer(gen,orphan,false,1,0,ALLOW));check(orphan[4]==0);
        q.config(gen,CONFIG,ALLOW);check(q.offer(gen,IDR.clone(),true,2,1,ALLOW));
        VideoQueue.Unit key=q.poll(gen,1,ALLOW);check(key.key&&Arrays.equals(key.config,CONFIG));key.dispose();
        for(int i=0;i<3;i++)check(q.offer(gen,DELTA.clone(),false,3+i,2+i,ALLOW));
        check(q.size()==3&&q.bytes()<=VideoQueue.MAX_BYTES);
        check(!q.offer(gen,DELTA.clone(),false,8,5,ALLOW));check(q.size()==0&&q.takeSyncRequest(gen,ALLOW));
        check(!q.offer(gen,DELTA.clone(),false,9,6,ALLOW));check(q.offer(gen,IDR.clone(),true,10,7,ALLOW));
        check(q.poll(gen,400,ALLOW)==null);check(q.takeSyncRequest(gen,ALLOW));
        check(q.offer(gen,IDR.clone(),true,11,401,ALLOW));
        final AtomicBoolean active=new AtomicBoolean(true);
        ShareGuard.Permit permit=new ShareGuard.Permit(){public boolean allowed(){return active.get();}};
        active.set(false);check(q.poll(gen,402,permit)==null);q.end(gen);long next=q.begin();
        check(next!=gen);byte[] stale=IDR.clone();check(!q.offer(gen,stale,true,1,0,ALLOW)&&stale[4]==0);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        String t=new String(token(),java.nio.charset.StandardCharsets.US_ASCII);
        VideoTransport.handshake(new DataOutputStream(bytes),ack(1),t,ALLOW);
        check(bytes.size()==68&&Arrays.equals(Arrays.copyOf(bytes.toByteArray(),4),VideoTransport.MAGIC));
        try{VideoTransport.handshake(new DataOutputStream(new ByteArrayOutputStream()),ack(0),t,ALLOW);throw new AssertionError("accepted old/version reject");}catch(IOException expected){}
        bytes.reset();VideoTransport.send(new DataOutputStream(bytes),ack(1),VideoTransport.KEY,123,IDR,ALLOW);
        DataInputStream wire=new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        check(wire.readUnsignedByte()==2&&wire.readInt()==IDR.length&&wire.readLong()==123);
        byte[] received=new byte[IDR.length];wire.readFully(received);check(Arrays.equals(received,IDR));
        try{VideoTransport.send(new DataOutputStream(new ByteArrayOutputStream()),ack(1),VideoTransport.HEARTBEAT,1,new byte[0],ALLOW);throw new AssertionError("accepted malformed heartbeat");}catch(IOException expected){}
        try{VideoTransport.send(new DataOutputStream(new ByteArrayOutputStream()),ack(1),VideoTransport.DELTA,0,new byte[AvcBitstream.MAX_PACKET+1],ALLOW);throw new AssertionError("accepted oversized");}catch(IOException expected){}
        bytes.reset();final AtomicInteger checks=new AtomicInteger();
        try{VideoTransport.send(new DataOutputStream(bytes),ack(1),VideoTransport.KEY,1,IDR,new ShareGuard.Permit(){public boolean allowed(){return checks.incrementAndGet()==1;}});throw new AssertionError("revoked payload accepted");}catch(VideoTransport.Revoked expected){check(bytes.size()==13);}
        bytes.reset();
        try{VideoTransport.send(new DataOutputStream(bytes),ack(1),VideoTransport.KEY,1,IDR,permit);throw new AssertionError("revoked frame accepted");}catch(VideoTransport.Revoked expected){check(bytes.size()==0);}
        System.out.println("PASS AVC normalization/config/IDR, malformed, bounded GOP drop + sync recovery, age, cross-gen, DCV2 version/framing/ACK/revocation");
    }
}
