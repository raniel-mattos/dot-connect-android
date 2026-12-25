package br.com.dotconnect;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Normalize hardware AVC access units to bounded Annex B. No decoding/reencoding. */
final class AvcBitstream {
    static final int MAX_PACKET=1024*1024, MAX_CONFIG=64*1024;
    private static int startLength(byte[] b,int i){
        if(i+3<=b.length&&b[i]==0&&b[i+1]==0&&b[i+2]==1)return 3;
        if(i+4<=b.length&&b[i]==0&&b[i+1]==0&&b[i+2]==0&&b[i+3]==1)return 4;
        return 0;
    }
    private static boolean nalHeader(byte b){int t=b&31;return (b&0x80)==0&&t>=1&&t<=23;}
    private static List<byte[]> split(byte[] data,int lengthSize,boolean rawConfig){
        if(data==null||data.length==0||data.length>MAX_PACKET)throw new IllegalArgumentException("invalid AVC size");
        List<byte[]> nals=new ArrayList<byte[]>();
        if(startLength(data,0)>0){
            int p=0;
            while(p<data.length){
                int prefix=startLength(data,p);if(prefix==0)throw new IllegalArgumentException("invalid Annex B");
                int start=p+prefix,end=start;
                while(end<data.length&&startLength(data,end)==0)end++;
                if(end==start||!nalHeader(data[start])||nals.size()>=256)throw new IllegalArgumentException("invalid NAL");
                nals.add(Arrays.copyOfRange(data,start,end));p=end;
            }
        }else if(rawConfig&&nalHeader(data[0])&&((data[0]&31)==7||(data[0]&31)==8)){
            nals.add(data.clone());
        }else{
            if(lengthSize!=1&&lengthSize!=2&&lengthSize!=4)throw new IllegalArgumentException("invalid length size");
            int p=0;
            while(p<data.length){
                if(p+lengthSize>data.length)throw new IllegalArgumentException("truncated length");
                long size=0;for(int i=0;i<lengthSize;i++)size=(size<<8)|(data[p++]&255);
                if(size<1||size>data.length-p||!nalHeader(data[p])||nals.size()>=256)throw new IllegalArgumentException("invalid NAL size");
                nals.add(Arrays.copyOfRange(data,p,p+(int)size));p+=(int)size;
            }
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
    static byte[] normalize(byte[] data,int lengthSize){return pack(split(data,lengthSize,false),MAX_PACKET);}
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
        for(byte[] nal:split(annex,4,true)){int type=nal[0]&31;if(type==7||type==8)config.add(nal);}
        return pack(config,MAX_CONFIG);
    }
    static byte[] withoutConfig(byte[] annex){
        List<byte[]> data=new ArrayList<byte[]>();
        for(byte[] nal:split(annex,4,false)){int type=nal[0]&31;if(type!=7&&type!=8)data.add(nal);}
        return pack(data,MAX_PACKET);
    }
    static boolean completeConfig(byte[] config){
        return config!=null&&config.length>0&&hasType(config,7)&&hasType(config,8);
    }
    static final class Config { final byte[] bytes;final int lengthSize;Config(byte[] b,int n){bytes=b;lengthSize=n;} }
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
            return new Config(config,size);
        }
        return new Config(selectConfig(raw),4);
    }
    static byte[] mergeConfig(byte[] old,byte[] fresh){
        if(fresh==null||fresh.length==0)return old==null?null:old.clone();
        List<byte[]> all=new ArrayList<byte[]>();
        List<byte[]> nals=split(fresh,4,true);
        boolean s=false,p=false;
        for(byte[] nal:nals){int t=nal[0]&31;if(t==7)s=true;if(t==8)p=true;}
        if(old!=null&&old.length>0){
            for(byte[] nal:split(old,4,true)){int t=nal[0]&31;if(t==7&&!s||t==8&&!p)all.add(nal);}
        }
        all.addAll(nals);
        List<byte[]> ordered=new ArrayList<byte[]>();
        for(byte[] nal:all)if((nal[0]&31)==7)ordered.add(nal);
        for(byte[] nal:all)if((nal[0]&31)==8)ordered.add(nal);
        return pack(ordered,MAX_CONFIG);
    }
}
