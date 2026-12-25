package br.com.dotconnect;
import java.io.IOException;
import java.net.Socket;

/** Revocation closes raw TCP immediately, independently of TLS read/ACK or compression. */
final class TransportSockets {
    private volatile boolean closed;
    private Socket raw,wrapped;
    boolean isClosed(){return closed;}
    synchronized void attachRaw(Socket socket)throws IOException{
        if(closed){socket.close();throw new IOException("Closed");}
        raw=socket;wrapped=socket;
    }
    synchronized void attachWrapped(Socket socket)throws IOException{
        if(closed){socket.close();throw new IOException("Closed");}
        wrapped=socket;
    }
    synchronized boolean abort(){
        closed=true;
        if(raw!=null)try{raw.close();}catch(IOException|RuntimeException ignored){return raw.isClosed();}
        return true;
    }
    synchronized boolean close(){
        boolean ok=abort();
        if(wrapped!=null&&wrapped!=raw)try{wrapped.close();}catch(IOException|RuntimeException ignored){ok&=wrapped.isClosed();}
        return ok;
    }
}
