package br.com.dotconnect;
import android.app.Application;

public final class DotApplication extends Application {
    @Override public void onCreate(){
        super.onCreate();
        try{CrashDiagnostics.init(this);}catch(RuntimeException ignored){return;}
        final Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
        if(previous==null)return;
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler(){
            public void uncaughtException(Thread thread,Throwable error){
                try{CrashDiagnostics.record(error);}catch(Throwable ignored){}
                finally{previous.uncaughtException(thread,error);}
            }
        });
    }
}
