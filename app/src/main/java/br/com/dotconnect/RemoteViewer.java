package br.com.dotconnect;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.*;
import javax.net.ssl.*;
import android.graphics.Bitmap;
import android.os.SystemClock;

/** One explicitly paired, authenticated viewer; never accepts remote commands. */
final class RemoteViewer {
    static final int PORT=43871, MAX_FRAME=1024*1024;
    final String ip, fingerprint, token;
    private final TransportSockets sockets=new TransportSockets();
    private volatile long lastAck=SystemClock.elapsedRealtime();
    private DataInputStream in;
    private DataOutputStream out;
    RemoteViewer(String ip,String fingerprint,String token) {
        PairingCode code=PairingCode.manual(ip,fingerprint,token);
        this.ip=code.ip;this.fingerprint=code.pin;this.token=code.token;
    }
    boolean expired(){return SystemClock.elapsedRealtime()-lastAck>10000L;}
    void connect(ShareGuard.Permit permit) throws Exception {
        if(sockets.isClosed()||!permit.allowed())throw new FrameTransport.Revoked();
        X509TrustManager trust=new X509TrustManager(){
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] c,String a)throws CertificateException{throw new CertificateException("Client trust unsupported");}
            public void checkServerTrusted(X509Certificate[] c,String a)throws CertificateException{
                try{
                    if(c==null||c.length!=1)throw new CertificateException("Unexpected certificate chain");
                    c[0].checkValidity();
                    byte[] digest=MessageDigest.getInstance("SHA-256").digest(c[0].getEncoded());
                    byte[] expected=new byte[32];
                    for(int i=0;i<32;i++)expected[i]=(byte)Integer.parseInt(fingerprint.substring(i*2,i*2+2),16);
                    if(!MessageDigest.isEqual(digest,expected))throw new CertificateException("Certificate mismatch");
                }catch(GeneralSecurityException e){throw new CertificateException(e);}
            }
        };
        SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(null,new TrustManager[]{trust},new SecureRandom());
        Socket raw=new Socket();sockets.attachRaw(raw);
        raw.connect(new InetSocketAddress(ip,PORT),4000);raw.setSoTimeout(5000);
        SSLSocket tls=(SSLSocket)ctx.getSocketFactory().createSocket(raw,ip,PORT,true);
        sockets.attachWrapped(tls);
        java.util.ArrayList<String> protocols=new java.util.ArrayList<>();
        for(String p:tls.getSupportedProtocols())if(p.equals("TLSv1.2")||p.equals("TLSv1.3"))protocols.add(p);
        tls.setEnabledProtocols(protocols.toArray(new String[0]));tls.setSoTimeout(5000);tls.startHandshake();
        if(sockets.isClosed()||!permit.allowed()){abort();throw new FrameTransport.Revoked();}
        in=new DataInputStream(tls.getInputStream());out=new DataOutputStream(tls.getOutputStream());
        if(sockets.isClosed()||!permit.allowed()){abort();throw new FrameTransport.Revoked();}
        out.write(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));out.flush();
        if(in.readUnsignedByte()!=1)throw new IOException("Pairing rejected");
        lastAck=SystemClock.elapsedRealtime();
    }
    void send(Bitmap frame,final ShareGuard.Permit permit)throws IOException {
        if(sockets.isClosed()||out==null||!permit.allowed())throw new FrameTransport.Revoked();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        if(!frame.compress(Bitmap.CompressFormat.PNG,100,bytes))throw new IOException("Encoding failed");
        byte[] payload=bytes.toByteArray();
        if(payload.length==0||payload.length>MAX_FRAME)throw new IOException("Frame size exceeded");
        // Revalidate after potentially long PNG compression, before header/payload writes.
        try{FrameTransport.send(out,in,payload,new ShareGuard.Permit(){
            public boolean allowed(){return !sockets.isClosed()&&permit.allowed();}
        });}catch(FrameTransport.Revoked e){abort();throw e;}
        lastAck=SystemClock.elapsedRealtime();
    }
    boolean abort(){return sockets.abort();}
    boolean close(){return sockets.close();}
}
