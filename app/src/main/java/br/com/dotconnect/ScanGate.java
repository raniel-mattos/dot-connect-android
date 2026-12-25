package br.com.dotconnect;

/** Camera can run only while foreground, surface ready and explicit scan unfinished. */
final class ScanGate {
    private boolean resumed, surface, finished;
    synchronized void resume(){resumed=true;}
    synchronized void pause(){resumed=false;}
    synchronized void surfaceReady(){surface=true;}
    synchronized void surfaceGone(){surface=false;}
    synchronized boolean eligible(boolean permission){return resumed&&surface&&permission&&!finished;}
    synchronized void finish(){finished=true;}
}
