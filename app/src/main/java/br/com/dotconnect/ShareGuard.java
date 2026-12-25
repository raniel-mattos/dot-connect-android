package br.com.dotconnect;

/** No frame may be copied, published or sent outside the currently approved session. */
final class ShareGuard {
    interface Permit { boolean allowed(); }
    static boolean allowed(SessionGate.State state,boolean running,boolean finishing,boolean current,
                           boolean interactive,boolean unlocked,boolean notifications,long now,long deadline){
        return state==SessionGate.State.ACTIVE&&running&&!finishing&&current&&interactive&&unlocked&&notifications&&deadline>0&&now<deadline;
    }
}
