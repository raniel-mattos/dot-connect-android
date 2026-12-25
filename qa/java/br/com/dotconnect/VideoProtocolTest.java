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
    static void invalid(byte[] b){try{AvcBitstream.normalize(b,AvcBitstream.Framing.UNKNOWN,4);throw new AssertionError("accepted malformed AVC");}catch(IllegalArgumentException expected){}}
    static byte[] token(){byte[] t=new byte[64];Arrays.fill(t,(byte)'a');return t;}
    static DataInputStream ack(int value){return new DataInputStream(new ByteArrayInputStream(new byte[]{(byte)value}));}
    public static void main(String[] args)throws Exception{
        check(AvcBitstream.completeConfig(CONFIG));
        check(Arrays.equals(AvcBitstream.mergeConfig(PPS,SPS),CONFIG));
        check(Arrays.equals(AvcBitstream.normalize(new byte[]{0,0,0,2,0x65,0x15},AvcBitstream.Framing.LENGTH_PREFIXED,4).bytes,IDR));
        check(Arrays.equals(AvcBitstream.normalize(new byte[]{0,0,1,0x65,0x15},AvcBitstream.Framing.ANNEX_B,4).bytes,IDR));
        check(AvcBitstream.hasType(IDR,5)&&!AvcBitstream.hasType(DELTA,5));
        check(Arrays.equals(AvcBitstream.withoutConfig(cat(CONFIG,DELTA)),DELTA));
        check(Arrays.equals(AvcBitstream.selectConfig(cat(CONFIG,IDR)),CONFIG));
        byte[] avcc={1,0x42,0,0x1f,(byte)0xff,(byte)0xe1,0,3,0x67,0x42,0x11,1,0,2,0x68,0x12};
        check(Arrays.equals(AvcBitstream.parseConfig(avcc).bytes,CONFIG));
        check(AvcBitstream.parseConfig(avcc).framing==AvcBitstream.Framing.LENGTH_PREFIXED);
        byte[] oneByteConfig=avcc.clone();oneByteConfig[4]=(byte)0xfc;
        AvcBitstream.Config sizeOne=AvcBitstream.parseConfig(oneByteConfig);
        check(sizeOne.framing==AvcBitstream.Framing.LENGTH_PREFIXED&&sizeOne.lengthSize==1);
        check(Arrays.equals(AvcBitstream.normalize(new byte[]{2,0x65,0x15},sizeOne.framing,sizeOne.lengthSize).bytes,IDR));
        AvcBitstream.Config sizeFour=AvcBitstream.parseConfig(avcc);
        check(sizeFour.framing==AvcBitstream.Framing.LENGTH_PREFIXED&&sizeFour.lengthSize==4);
        check(Arrays.equals(AvcBitstream.normalize(new byte[]{0,0,0,2,0x65,0x15},sizeFour.framing,sizeFour.lengthSize).bytes,IDR));
        // An explicit AVCC length 257/300 collides with 3-byte Annex B start code.
        for(int size:new int[]{257,300}){
            byte[] packet=new byte[size+4];packet[2]=1;packet[3]=(byte)(size&255);packet[4]=0x65;
            Arrays.fill(packet,5,packet.length,(byte)0x55);
            byte[] normalized=AvcBitstream.normalize(packet,AvcBitstream.Framing.LENGTH_PREFIXED,4).bytes;
            check(normalized.length==size+4&&normalized[4]==0x65);
            invalid(packet); // UNKNOWN ambiguous must fail closed
        }
        check(AvcBitstream.normalize(IDR,AvcBitstream.Framing.ANNEX_B,4).framing==AvcBitstream.Framing.ANNEX_B);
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
        check(bytes.size()==69&&bytes.toByteArray()[68]==0&&Arrays.equals(Arrays.copyOf(bytes.toByteArray(),4),VideoTransport.MAGIC));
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
        final long[] clock={0};final AtomicInteger writes=new AtomicInteger(),drops=new AtomicInteger();
        VideoQueue.Unit delayed=new VideoQueue.Unit(IDR.clone(),CONFIG.clone(),true,5,0);
        boolean delivered=VideoDispatch.dispatch(delayed,new VideoDispatch.Clock(){public long now(){return clock[0];}},
            new VideoDispatch.Sink(){public void send(int kind,long p,byte[] data){check(kind==VideoTransport.CONFIG);writes.incrementAndGet();clock[0]=500;}},
            new VideoDispatch.Resync(){public void drop(){drops.incrementAndGet();}});
        check(!delivered&&writes.get()==1&&drops.get()==1);delayed.dispose();
        writes.set(0);clock[0]=400;
        VideoQueue.Unit staleDelta=new VideoQueue.Unit(DELTA.clone(),null,false,6,0);
        check(!VideoDispatch.dispatch(staleDelta,new VideoDispatch.Clock(){public long now(){return clock[0];}},
            new VideoDispatch.Sink(){public void send(int kind,long p,byte[] data){writes.incrementAndGet();}},
            new VideoDispatch.Resync(){public void drop(){drops.incrementAndGet();}}));
        check(writes.get()==0&&drops.get()==2);staleDelta.dispose();
        // Rotation during CONFIG ACK: old epoch cannot start its IDR, old codec cannot publish,
        // new epoch requires its own config and key; revocation prevents a new stream.
        final VideoQueue rotated=new VideoQueue();final long rg=rotated.begin();final long re=rotated.epoch(rg);
        rotated.config(rg,re,CONFIG,ALLOW);check(rotated.offer(rg,re,IDR.clone(),true,1,0,ALLOW));
        final VideoQueue.Unit oldKey=rotated.poll(rg,0,ALLOW);final long[] newEpoch={0};writes.set(0);
        check(!VideoDispatch.dispatch(oldKey,new VideoDispatch.Clock(){public long now(){return 0;}},
            new VideoDispatch.Sink(){public void send(int kind,long p,byte[] data){check(kind==VideoTransport.CONFIG);writes.incrementAndGet();newEpoch[0]=rotated.resetStream(rg,ALLOW);}},
            new VideoDispatch.Resync(){public void drop(){throw new AssertionError("old epoch must not reset fresh stream");}},
            new VideoDispatch.Current(){public boolean allowed(){return rotated.current(rg,re);}}));
        check(writes.get()==1&&newEpoch[0]>re);oldKey.dispose();byte[] oldFrame=IDR.clone();
        rotated.config(rg,re,CONFIG,ALLOW);check(!rotated.offer(rg,re,oldFrame,true,2,0,ALLOW)&&oldFrame[4]==0);
        check(!rotated.offer(rg,newEpoch[0],IDR.clone(),true,3,0,ALLOW));
        byte[] landscapeConfig=cat(new byte[]{0,0,0,1,0x67,0x42,0x21},PPS);
        rotated.config(rg,newEpoch[0],landscapeConfig,ALLOW);check(!rotated.offer(rg,newEpoch[0],DELTA.clone(),false,4,0,ALLOW));
        check(rotated.offer(rg,newEpoch[0],IDR.clone(),true,5,0,ALLOW));
        VideoQueue.Unit newKey=rotated.poll(rg,0,ALLOW);check(newKey.epoch==newEpoch[0]&&Arrays.equals(newKey.config,landscapeConfig));newKey.dispose();
        rotated.resync(rg,re,ALLOW);check(rotated.offer(rg,newEpoch[0],DELTA.clone(),false,6,0,ALLOW));
        rotated.end(rg);check(rotated.resetStream(rg,ALLOW)==0);
        // Explicit mutually selected duration mode and finite/unlimited PTS.
        long now=1000,finite=DurationMode.deadline(now,DurationMode.FINITE),unlimited=DurationMode.deadline(now,DurationMode.UNLIMITED);
        check(finite==901000L&&unlimited==Long.MAX_VALUE);
        check(!ShareGuard.allowed(SessionGate.State.ACTIVE,true,false,true,true,true,true,finite,finite));
        check(ShareGuard.allowed(SessionGate.State.ACTIVE,true,false,true,true,true,true,finite+1,unlimited));
        check(!ShareGuard.allowed(SessionGate.State.ACTIVE,true,false,true,true,false,true,finite+1,unlimited));
        check(!ShareGuard.allowed(SessionGate.State.ACTIVE,true,false,true,false,true,true,finite+1,unlimited));
        check(!ShareGuard.allowed(SessionGate.State.ACTIVE,true,false,true,true,true,false,finite+1,unlimited));
        check(!ShareGuard.allowed(SessionGate.State.STOPPING,true,false,true,true,true,true,finite+1,unlimited));
        bytes.reset();VideoTransport.handshake(new DataOutputStream(bytes),ack(1),t,DurationMode.UNLIMITED,ALLOW);
        check(bytes.size()==69&&bytes.toByteArray()[68]==1);
        bytes.reset();try{VideoTransport.handshake(new DataOutputStream(bytes),ack(1),t,2,ALLOW);throw new AssertionError("unknown duration");}catch(IOException expected){check(bytes.size()==0);}
        long late=DurationMode.FINITE_MAX_PTS+1000;
        try{VideoTransport.send(new DataOutputStream(bytes),ack(1),VideoTransport.KEY,late,IDR,DurationMode.FINITE,ALLOW);throw new AssertionError("late finite PTS");}catch(IOException expected){check(bytes.size()==0);}
        VideoTransport.send(new DataOutputStream(bytes),ack(1),VideoTransport.KEY,late,IDR,DurationMode.UNLIMITED,ALLOW);check(bytes.size()>13);
        VideoQueue longQueue=new VideoQueue();long lg=longQueue.begin(DurationMode.UNLIMITED);longQueue.config(lg,CONFIG,ALLOW);check(longQueue.offer(lg,IDR.clone(),true,late,0,ALLOW));longQueue.end(lg);
        long fg=longQueue.begin();longQueue.config(fg,CONFIG,ALLOW);check(!longQueue.offer(fg,IDR.clone(),true,late,0,ALLOW));
        System.out.println("PASS duration negotiation, finite deadline/unlimited guards and PTS; AVC normalization/config/IDR, malformed, bounded GOP drop + sync recovery, age, cross-gen, DCV3 version/framing/ACK/revocation");
    }
}
