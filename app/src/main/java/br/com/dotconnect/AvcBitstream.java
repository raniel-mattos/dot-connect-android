package br.com.dotconnect;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Normalize hardware AVC access units to bounded Annex B. No decoding/reencoding. */
final class AvcBitstream {
    static final int MAX_PACKET=1024*1024,MAX_CONFIG=64*1024;
    enum Framing { UNKNOWN, ANNEX_B, LENGTH_PREFIXED }
    static final class AccessUnit {
        final byte[] bytes;final Framing framing;
        AccessUnit(byte[] bytes,Framing framing){this.bytes=bytes;this.framing=framing;}
    }
    private static int startLength(byte[] b,int i){
        if(i+3<=b.length&&b[i]==0&&b[i+1]==0&&b[i+2]==1)return 3;
        if(i+4<=b.length&&b[i]==0&&b[i+1]==0&&b[i+2]==0&&b[i+3]==1)return 4;
        return 0;
    }
    private static boolean nalHeader(byte b){int t=b&31;return (b&0x80)==0&&t>=1&&t<=23;}
    private static void validSize(byte[] data){if(data==null||data.length==0||data.length>MAX_PACKET)throw new IllegalArgumentException("invalid AVC size");}
    private static List<byte[]> splitAnnex(byte[] data){
        validSize(data);List<byte[]> nals=new ArrayList<byte[]>();
        int p=0;
        while(p<data.length&&startLength(data,p)==0&&data[p]==0)p++;
        if(startLength(data,p)==0)throw new IllegalArgumentException("Annex B required");
        while(p<data.length){
            int prefix=startLength(data,p);if(prefix==0)throw new IllegalArgumentException("invalid Annex B");
            int start=p+prefix,end=start;
            while(end<data.length&&startLength(data,end)==0)end++;
            if(end==start||!nalHeader(data[start])||nals.size()>=256)throw new IllegalArgumentException("invalid NAL");
            nals.add(Arrays.copyOfRange(data,start,end));p=end;
        }
        return nals;
    }
    private static List<byte[]> splitLength(byte[] data,int lengthSize){
        validSize(data);List<byte[]> nals=new ArrayList<byte[]>();
        if(lengthSize!=1&&lengthSize!=2&&lengthSize!=4)throw new IllegalArgumentException("invalid length size");
        int p=0;
        while(p<data.length){
            if(p+lengthSize>data.length)throw new IllegalArgumentException("truncated length");
            long size=0;for(int i=0;i<lengthSize;i++)size=(size<<8)|(data[p++]&255);
            if(size<1||size>data.length-p||!nalHeader(data[p])||nals.size()>=256)throw new IllegalArgumentException("invalid NAL size");
            nals.add(Arrays.copyOfRange(data,p,p+(int)size));p+=(int)size;
        }
        return nals;
    }
    private static byte[] pack(List<byte[]> nals,int maximum){
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(byte[] nal:nals){
            if(out.size()+4L+nal.length>maximum)throw new IllegalArgumentException("AVC packet oversized");
            out.write(0);out.write(0);out.write(0);out.write(1);out.write(nal,0,nal.length);
        }
        return out.toByteArray();
    }
    static AccessUnit normalize(byte[] data,Framing mode,int lengthSize){
        if(mode==Framing.ANNEX_B)return new AccessUnit(pack(splitAnnex(data),MAX_PACKET),mode);
        if(mode==Framing.LENGTH_PREFIXED)return new AccessUnit(pack(splitLength(data,lengthSize),MAX_PACKET),mode);
        // 00 00 01 xx may be a start code OR a 4-byte AVCC length (256–511).
        // Unconfigured ambiguity cannot safely be guessed.
        List<byte[]> annex=null,length=null;
        try{annex=splitAnnex(data);}catch(IllegalArgumentException ignored){}
        try{length=splitLength(data,lengthSize);}catch(IllegalArgumentException ignored){}
        if((annex==null)==(length==null))throw new IllegalArgumentException("ambiguous or invalid AVC framing");
        return annex!=null?new AccessUnit(pack(annex,MAX_PACKET),Framing.ANNEX_B):new AccessUnit(pack(length,MAX_PACKET),Framing.LENGTH_PREFIXED);
    }
    static boolean hasType(byte[] annex,int type){
        if(annex==null)return false;
        for(int p=0;p<annex.length;){
            int prefix=startLength(annex,p);if(prefix==0||p+prefix>=annex.length)return false;
            int start=p+prefix;if((annex[start]&31)==type)return true;
            int end=start+1;while(end<annex.length&&startLength(annex,end)==0)end++;
            p=end;
        }
        return false;
    }
    static byte[] selectConfig(byte[] annex){
        List<byte[]> config=new ArrayList<byte[]>();
        for(byte[] nal:splitAnnex(annex)){int type=nal[0]&31;if(type==7||type==8)config.add(nal);}
        return pack(config,MAX_CONFIG);
    }
    static byte[] withoutConfig(byte[] annex){
        List<byte[]> data=new ArrayList<byte[]>();
        for(byte[] nal:splitAnnex(annex)){int type=nal[0]&31;if(type!=7&&type!=8)data.add(nal);}
        return pack(data,MAX_PACKET);
    }
    static boolean completeConfig(byte[] config){
        return config!=null&&config.length>0&&hasType(config,7)&&hasType(config,8);
    }
    static final class Config {
        final byte[] bytes;final int lengthSize;final Framing framing;
        Config(byte[] b,int n,Framing f){bytes=b;lengthSize=n;framing=f;}
    }
    static Config parseConfig(byte[] raw){
        if(raw==null||raw.length==0||raw.length>MAX_CONFIG)throw new IllegalArgumentException("invalid config");
        if(raw.length>=7&&raw[0]==1&&(raw[4]&0xfc)==0xfc&&(raw[5]&0xe0)==0xe0){
            int size=(raw[4]&3)+1;if(size==3)throw new IllegalArgumentException("invalid avcC size");
            List<byte[]> nals=new ArrayList<byte[]>();
            int p=6,sp=raw[5]&31;
            for(int group=0;group<2;group++){
                int count=group==0?sp:(p<raw.length?raw[p++]&255:0);
                for(int j=0;j<count;j++){
                    if(p+2>raw.length)throw new IllegalArgumentException("truncated avcC");
                    int n=((raw[p]&255)<<8)|(raw[p+1]&255);p+=2;
                    if(n<1||p+n>raw.length||!nalHeader(raw[p])||(raw[p]&31)!=(group==0?7:8))throw new IllegalArgumentException("invalid avcC NAL");
                    nals.add(Arrays.copyOfRange(raw,p,p+n));p+=n;
                }
            }
            byte[] config=pack(nals,MAX_CONFIG);if(!completeConfig(config))throw new IllegalArgumentException("missing SPS/PPS");
            return new Config(config,size,Framing.LENGTH_PREFIXED);
        }
        // Individual raw SPS/PPS or CSD in Annex B does not prove how subsequent media AUs are framed.
        int type=raw[0]&31;
        if(nalHeader(raw[0])&&(type==7||type==8)){
            List<byte[]> one=new ArrayList<byte[]>();one.add(raw.clone());
            return new Config(pack(one,MAX_CONFIG),4,Framing.UNKNOWN);
        }
        try{return new Config(selectConfig(raw),4,Framing.UNKNOWN);}
        catch(IllegalArgumentException e){
            AccessUnit unit=normalize(raw,Framing.UNKNOWN,4);
            return new Config(selectConfig(unit.bytes),4,Framing.UNKNOWN);
        }
    }
    static byte[] mergeConfig(byte[] old,byte[] fresh){
        if(fresh==null||fresh.length==0)return old==null?null:old.clone();
        List<byte[]> all=new ArrayList<byte[]>();
        List<byte[]> nals=splitAnnex(fresh);
        boolean s=false,p=false;
        for(byte[] nal:nals){int t=nal[0]&31;if(t==7)s=true;if(t==8)p=true;}
        if(old!=null&&old.length>0){
            for(byte[] nal:splitAnnex(old)){int t=nal[0]&31;if(t==7&&!s||t==8&&!p)all.add(nal);}
        }
        all.addAll(nals);
        List<byte[]> ordered=new ArrayList<byte[]>();
        for(byte[] nal:all)if((nal[0]&31)==7)ordered.add(nal);
        for(byte[] nal:all)if((nal[0]&31)==8)ordered.add(nal);
        return pack(ordered,MAX_CONFIG);
    }
}
