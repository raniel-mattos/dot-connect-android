package br.com.dotconnect;
import android.content.Context;
import android.content.SharedPreferences;
import java.text.DateFormat;
import java.util.Date;

/** Disabled by default. Private, bounded one-record storage only; never uploaded. */
final class CrashDiagnostics {
    private static SharedPreferences prefs;
    private static volatile boolean enabled;
    static synchronized void init(Context context){
        prefs=context.getSharedPreferences("local_crash_diagnostics",Context.MODE_PRIVATE);
        enabled=prefs.getBoolean("enabled",false);
    }
    static boolean enabled(){return enabled;}
    static synchronized boolean setEnabled(boolean value){
        enabled=value;
        SharedPreferences p=prefs;if(p==null){enabled=false;return false;}
        try{
            SharedPreferences.Editor editor=p.edit().putBoolean("enabled",value);
            if(!value)editor.remove("class").remove("frames").remove("timestamp");
            boolean ok=editor.commit();
            if(!ok)enabled=false;
            return ok;
        }catch(RuntimeException e){enabled=false;return false;}
    }
    static synchronized void record(Throwable error){
        if(!enabled||prefs==null)return;
        prefs.edit().putString("class",CrashSummary.exceptionClass(error))
            .putString("frames",CrashSummary.ownFrames(error))
            .putLong("timestamp",System.currentTimeMillis()).commit();
    }
    static synchronized String report(){
        if(!enabled||prefs==null)return "Registro detalhado local: desativado.";
        try{
            String cls=prefs.getString("class","");
            if(cls.isEmpty())return "Registro detalhado local: ativo; nenhuma exceção registrada.";
            String frames=prefs.getString("frames","");
            long time=prefs.getLong("timestamp",0);
            return "Registro local: "+cls+"\n"+DateFormat.getDateTimeInstance().format(new Date(time))+(frames.isEmpty()?"":"\n"+frames);
        }catch(RuntimeException e){return "Registro local indisponível.";}
    }
}
