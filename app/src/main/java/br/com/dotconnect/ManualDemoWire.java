package br.com.dotconnect;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.*;
import javax.net.ssl.*;

/** Only fixed-size authenticated demo commands; separate from DCV3 viewing. */
final class ManualDemoWire {
    static final int PORT=43872;
    interface Sink { boolean command(int sequence, int operation); }
    private final TransportSockets sockets=new TransportSockets();
    private final String ip, pin;
    private String token;
    ManualDemoWire(PairingCode pairing) {ip=pairing.ip;pin=pairing.pin;token=pairing.token;}
    void abort(){sockets.abort();}

    void run(Sink sink) throws Exception {
        try {
            X509TrustManager trust=new X509TrustManager(){
                public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
                public void checkClientTrusted(X509Certificate[] c,String a)throws CertificateException{throw new CertificateException("Client trust unsupported");}
                public void checkServerTrusted(X509Certificate[] c,String a)throws CertificateException{
                    try {
                        if(c==null||c.length!=1)throw new CertificateException("Unexpected chain");
                        c[0].checkValidity();
                        byte[] expected=hex(pin);
                        if(!MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(c[0].getEncoded()),expected))
                            throw new CertificateException("Certificate mismatch");
                    } catch(GeneralSecurityException e){throw new CertificateException(e);}
                }
            };
            SSLContext context=SSLContext.getInstance("TLS");
            context.init(null,new TrustManager[]{trust},new SecureRandom());
            if(sockets.isClosed())return;
            Socket raw=new Socket();sockets.attachRaw(raw);
            raw.connect(new InetSocketAddress(ip,PORT),4000);raw.setSoTimeout(4000);
            SSLSocket tls=(SSLSocket)context.getSocketFactory().createSocket(raw,ip,PORT,true);
            sockets.attachWrapped(tls);
            java.util.ArrayList<String> protocols=new java.util.ArrayList<>();
            for(String p:tls.getSupportedProtocols())if(p.equals("TLSv1.2")||p.equals("TLSv1.3"))protocols.add(p);
            tls.setEnabledProtocols(protocols.toArray(new String[0]));tls.setSoTimeout(4000);tls.startHandshake();
            if(sockets.isClosed())return;
            DataInputStream in=new DataInputStream(tls.getInputStream());
            DataOutputStream out=new DataOutputStream(tls.getOutputStream());
            out.writeInt(0x44434d31);out.write(hex(token));token=null;out.flush();
            if(in.readUnsignedByte()!=1)return;
            while(!sockets.isClosed()){
                int sequence=in.readInt(), operation=in.readUnsignedByte();
                if(sockets.isClosed()||!sink.command(sequence,operation)||sockets.isClosed())return;
                out.writeInt(sequence);out.writeByte(1);out.flush();
            }
        } finally { token=null; sockets.abort(); }
    }
    static byte[] hex(String value){
        byte[] bytes=new byte[value.length()/2];
        for(int i=0;i<bytes.length;i++)bytes[i]=(byte)Integer.parseInt(value.substring(i*2,i*2+2),16);
        return bytes;
    }
}
