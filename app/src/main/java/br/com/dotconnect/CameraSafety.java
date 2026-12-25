package br.com.dotconnect;

/** Process-wide fail-closed camera lease; MediaProjection may start only after release. */
final class CameraSafety {
    private enum State { CLEAR, OPEN, FAULT }
    private static State state=State.CLEAR;
    static synchronized boolean acquire(){
        if(state!=State.CLEAR)return false;
        state=State.OPEN;return true;
    }
    static synchronized boolean clear(){return state==State.CLEAR;}
    static synchronized void cleanup(boolean released){
        if(state!=State.CLEAR)state=released?State.CLEAR:State.FAULT;
    }
}
