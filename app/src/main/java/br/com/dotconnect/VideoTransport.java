package br.com.dotconnect;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Protocol v3: duration mode negotiated before media; strict magic, record kind/u32 length/u64 media-relative PTS, ACK per record. */
final class VideoTransport {
    static final int CONFIG=1,KEY=2,DELTA=3,HEARTBEAT=4;
    static final byte[] MAGIC={'D','C','V','3'};
    static class Revoked extends IOException{private static final long serialVersionUID=1L;Revoked(){super("Session unavailable");}}
    private static void require(ShareGuard.Permit p)throws Revoked{if(!p.allowed())throw new Revoked();}
    static void handshake(DataOutputStream out,DataInputStream in,String token,ShareGuard.Permit permit)throws IOException{handshake(out,in,token,DurationMode.FINITE,permit);}
    static void handshake(DataOutputStream out,DataInputStream in,String token,int mode,ShareGuard.Permit permit)throws IOException{
        if(!DurationMode.valid(mode)||token==null||!token.matches("[0-9a-f]{64}"))throw new IOException("Invalid token");
        require(permit);out.write(MAGIC);require(permit);out.write(token.getBytes(StandardCharsets.US_ASCII));require(permit);out.writeByte(mode);require(permit);out.flush();
        require(permit);if(in.readUnsignedByte()!=1)throw new IOException("Version or pairing rejected");
    }
    static void send(DataOutputStream out,DataInputStream in,int kind,long pts,byte[] payload,ShareGuard.Permit permit)throws IOException{send(out,in,kind,pts,payload,DurationMode.FINITE,permit);}
    static void send(DataOutputStream out,DataInputStream in,int kind,long pts,byte[] payload,int mode,ShareGuard.Permit permit)throws IOException{
        if(!DurationMode.valid(mode)||payload==null||pts<0||pts>DurationMode.maxPts(mode))throw new IOException("Invalid record");
        if(kind==HEARTBEAT){if(payload.length!=0||pts!=0)throw new IOException("Invalid heartbeat");}
        else if(kind==CONFIG){if(payload.length==0||payload.length>AvcBitstream.MAX_CONFIG||pts!=0)throw new IOException("Invalid config");}
        else if(kind==KEY||kind==DELTA){if(payload.length==0||payload.length>AvcBitstream.MAX_PACKET)throw new IOException("Invalid access unit");}
        else throw new IOException("Invalid type");
        require(permit);out.writeByte(kind);out.writeInt(payload.length);out.writeLong(pts);
        require(permit);if(payload.length>0)out.write(payload);
        require(permit);out.flush();require(permit);
        if(in.readUnsignedByte()!=1)throw new IOException("Record rejected");
    }
}
