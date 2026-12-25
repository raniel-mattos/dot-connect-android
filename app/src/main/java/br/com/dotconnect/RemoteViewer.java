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
    private volatile Socket socket;
    private volatile boolean closed;
    private volatile long lastAck=SystemClock.elapsedRealtime();
    private DataInputStream in;
    private DataOutputStream out;
    RemoteViewer(String ip,String fingerprint,String token) {
        if(!privateIp(ip)||!fingerprint.matches("[0-9a-fA-F]{64}")||!token.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Dados de pareamento inválidos");
        this.ip=ip; this.fingerprint=fingerprint.toLowerCase(java.util.Locale.ROOT); this.token=token;
    }
    static boolean privateIp(String ip) {
        String[] p=ip.split("\\.",-1);
        if(p.length!=4)return false;
        int[] n=new int[4];
        for(int i=0;i<4;i++){if(!p[i].matches("0|[1-9][0-9]{0,2}"))return false;n[i]=Integer.parseInt(p[i]);if(n[i]>255)return false;}
        return n[0]==10 || (n[0]==172 && n[1]>=16 && n[1]<=31) || (n[0]==192 && n[1]==168);
    }
    boolean expired(){return SystemClock.elapsedRealtime()-lastAck>10000L;}
    void connect() throws Exception {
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
        Socket raw=new Socket();publish(raw);
        raw.connect(new InetSocketAddress(ip,PORT),4000);raw.setSoTimeout(5000);
        SSLSocket tls=(SSLSocket)ctx.getSocketFactory().createSocket(raw,ip,PORT,true);
        publish(tls);
        java.util.ArrayList<String> protocols=new java.util.ArrayList<>();
        for(String p:tls.getSupportedProtocols())if(p.equals("TLSv1.2")||p.equals("TLSv1.3"))protocols.add(p);
        tls.setEnabledProtocols(protocols.toArray(new String[0]));tls.setSoTimeout(5000);tls.startHandshake();
        in=new DataInputStream(tls.getInputStream());out=new DataOutputStream(tls.getOutputStream());
        out.write(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));out.flush();
        if(in.readUnsignedByte()!=1)throw new IOException("Pairing rejected");
        lastAck=SystemClock.elapsedRealtime();
    }
    void send(Bitmap frame) throws IOException {
        if(closed||out==null)throw new IOException("Not connected");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        if(!frame.compress(Bitmap.CompressFormat.PNG,100,bytes))throw new IOException("Encoding failed");
        byte[] payload=bytes.toByteArray();
        if(payload.length==0||payload.length>MAX_FRAME)throw new IOException("Frame size exceeded");
        out.writeInt(payload.length);out.write(payload);out.flush();
        if(in.readUnsignedByte()!=1)throw new IOException("Viewer disconnected");
        lastAck=SystemClock.elapsedRealtime();
    }
    private synchronized void publish(Socket s)throws IOException{if(closed){s.close();throw new IOException("Closed");}socket=s;}
    synchronized boolean close(){closed=true;Socket s=socket;if(s!=null)try{s.close();}catch(IOException ignored){return s.isClosed();}return true;}
}
