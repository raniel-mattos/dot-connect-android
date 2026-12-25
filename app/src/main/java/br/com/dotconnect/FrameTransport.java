package br.com.dotconnect;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Existing framed TLS protocol; guard is evaluated AFTER encoding and before writes. */
final class FrameTransport {
    static final class Revoked extends IOException { private static final long serialVersionUID=1L; Revoked(){super("Session unavailable");} }
    private static void require(ShareGuard.Permit permit)throws Revoked{if(!permit.allowed())throw new Revoked();}
    static void send(DataOutputStream out,DataInputStream in,byte[] payload,ShareGuard.Permit permit)throws IOException{
        require(permit);
        out.writeInt(payload.length);
        require(permit);
        out.write(payload);
        require(permit);
        out.flush();
        require(permit);
        if(in.readUnsignedByte()!=1)throw new IOException("Viewer disconnected");
    }
}
