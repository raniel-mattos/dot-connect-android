package br.com.dotconnect;

/** Fail-closed lifecycle. IDLE is only published after all capture resources close. */
final class SessionGate {
    enum State { IDLE, STARTING, ACTIVE, STOPPING }
    private State state=State.IDLE;
    synchronized State state(){return state;}
    synchronized boolean begin(){if(state!=State.IDLE)return false;state=State.STARTING;return true;}
    synchronized boolean activate(){if(state!=State.STARTING)return false;state=State.ACTIVE;return true;}
    synchronized boolean stop(){if(state==State.IDLE||state==State.STOPPING)return false;state=State.STOPPING;return true;}
    synchronized void cancelledBeforeDispatch(){if(state==State.STARTING)state=State.IDLE;}
    synchronized void completed(boolean allClosed){if(state==State.STOPPING&&allClosed)state=State.IDLE;}
}
