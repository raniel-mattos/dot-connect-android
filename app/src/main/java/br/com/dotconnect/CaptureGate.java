package br.com.dotconnect;

/** Only native image acquisition/copy/close is serialized with reader/display teardown. */
final class CaptureGate {
    interface Read<T>{T read();}
    interface Close{boolean close();}
    private boolean open;
    synchronized void enable(){open=true;}
    synchronized <T> T read(Read<T> action){return open?action.read():null;}
    synchronized boolean close(Close action){open=false;return action.close();}
}
