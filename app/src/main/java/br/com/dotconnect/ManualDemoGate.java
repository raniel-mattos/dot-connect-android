package br.com.dotconnect;

/** Session-limited actions for the app-owned synthetic demo; never a global input channel. */
final class ManualDemoGate {
    static final int HEARTBEAT=0, INCREMENT=1, DECREMENT=2, TOGGLE=3;
    static final long MAX_MS=120000L, MIN_MS=100L;
    interface Action { boolean run(int operation); }
    private final long deadline;
    private long last = Long.MIN_VALUE;
    private int expected = 1;
    private boolean stopped = false;

    ManualDemoGate(long now) { deadline = now + MAX_MS; }

    synchronized boolean active(long now) { return !stopped && now < deadline; }

    synchronized void stop() { stopped = true; }

    synchronized boolean authorize(int sequence, int op, long now, boolean visible, Action action) {
        if (!active(now) || !visible || sequence != expected || expected == Integer.MAX_VALUE
                || op < HEARTBEAT || op > TOGGLE || (last != Long.MIN_VALUE && now-last < MIN_MS)) {
            stopped = true;
            return false;
        }
        expected++; last = now;
        if (op == HEARTBEAT) return true;
        if (!action.run(op)) { stopped = true; return false; }
        return true;
    }
}
