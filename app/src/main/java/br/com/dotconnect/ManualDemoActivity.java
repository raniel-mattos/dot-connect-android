package br.com.dotconnect;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.inputmethod.InputMethodManager;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Synthetic, app-owned UI only. No service, global gestures, text injection or screen capture. */
public final class ManualDemoActivity extends Activity {
    private final Handler ui=new Handler(Looper.getMainLooper());
    private ManualDemoGate gate;
    private ManualDemoWire wire;
    private LinearLayout root,form;
    private EditText ip,pin,token;
    private TextView status,counter;
    private Button plus,minus,toggle,start;
    private boolean resumed;
    private int value;
    private boolean selected;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(24,24,24,24);
        root.setFocusableInTouchMode(true);
        TextView explanation=new TextView(this);explanation.setText("Demonstração manual local (2 minutos). Somente os três botões fictícios abaixo. Não controla outros aplicativos nem permite texto. O PC deve ser seu e estar na rede privada. Saída desta tela encerra a sessão.");
        root.addView(explanation);
        status=new TextView(this);status.setText("Sem sessão.");root.addView(status);
        form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);root.addView(form);
        ip=field("IPv4 privado do PC");pin=field("SHA-256 do certificado");token=field("Token único da demonstração");
        token.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        start=button(form,"Autorizar demonstração por 2 minutos",new View.OnClickListener(){public void onClick(View v){start();}});
        start.setFilterTouchesWhenObscured(true);
        Button stop=button(root,"Encerrar imediatamente",new View.OnClickListener(){public void onClick(View v){stop("Encerrado localmente.");}});
        counter=new TextView(this);root.addView(counter);
        plus=button(root,"Somar (fictício)",new View.OnClickListener(){public void onClick(View v){value++;refresh();}});
        minus=button(root,"Subtrair (fictício)",new View.OnClickListener(){public void onClick(View v){value--;refresh();}});
        toggle=button(root,"Alternar (fictício)",new View.OnClickListener(){public void onClick(View v){selected=!selected;refresh();}});
        refresh();setContentView(root);
    }

    private EditText field(String hint){EditText f=new EditText(this);f.setHint(hint);f.setSingleLine(true);form.addView(f);return f;}
    private Button button(LinearLayout parent,String label,View.OnClickListener action){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setOnClickListener(action);parent.addView(b);return b;
    }
    private void refresh(){counter.setText("Contador de teste: "+value+" • seleção "+(selected?"sim":"não"));}
    private boolean eligible(){
        KeyguardManager keyguard=(KeyguardManager)getSystemService(KEYGUARD_SERVICE);
        PowerManager power=(PowerManager)getSystemService(POWER_SERVICE);
        return resumed&&hasWindowFocus()&&!isFinishing()&&keyguard!=null&&!keyguard.isDeviceLocked()&&power!=null&&power.isInteractive()
            &&ProjectionService.state()==SessionGate.State.IDLE;
    }

    private void start(){
        if(gate!=null||!eligible())return;
        final PairingCode pair;
        try{pair=PairingCode.manual(ip.getText().toString().trim(),pin.getText().toString().trim(),token.getText().toString().trim());}
        catch(IllegalArgumentException ex){status.setText("Pareamento inválido.");return;}
        InputMethodManager keyboard=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
        if(keyboard!=null)keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);
        token.setText("");pin.setText("");ip.setText("");form.setVisibility(View.GONE);root.requestFocus();
        final ManualDemoGate local=new ManualDemoGate(SystemClock.elapsedRealtime());
        final ManualDemoWire connection=new ManualDemoWire(pair);
        gate=local;wire=connection;status.setText("● Sessão autorizada nesta tela (máx. 2 minutos).");
        ui.postDelayed(new Runnable(){public void run(){if(gate==local)stop("Tempo encerrado.");}},ManualDemoGate.MAX_MS);
        new Thread(new Runnable(){public void run(){
            try{connection.run(new ManualDemoWire.Sink(){public boolean command(final int sequence,final int operation){
                CountDownLatch completed=new CountDownLatch(1);AtomicBoolean result=new AtomicBoolean(false);
                ui.post(new Runnable(){public void run(){
                    try{result.set(gate==local&&local.authorize(sequence,operation,SystemClock.elapsedRealtime(),eligible(),new ManualDemoGate.Action(){public boolean run(int op){return action(op);}}));}
                    finally{completed.countDown();}
                }});
                try{
                    if(!completed.await(1500,TimeUnit.MILLISECONDS)){local.stop();connection.abort();return false;}
                    return result.get();
                }catch(InterruptedException ex){Thread.currentThread().interrupt();local.stop();connection.abort();return false;}
            }});}catch(Exception ignored){/* No raw network or secret logs. */}
            finally{local.stop();connection.abort();ui.post(new Runnable(){public void run(){if(gate==local)stop("Sessão finalizada. Autorize novo pareamento para continuar.");}});}
        }},"manual-demo-peer").start();
    }
    private boolean action(int operation){
        Button target=operation==ManualDemoGate.INCREMENT?plus:operation==ManualDemoGate.DECREMENT?minus:operation==ManualDemoGate.TOGGLE?toggle:null;
        if(target==null||!eligible()||!target.isShown()||!target.isEnabled()||!target.isClickable())return false;
        // Actions target only the three app-owned accessible Views, never a system/global node.
        return target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK,null);
    }
    private void stop(String reason){
        ManualDemoGate previous=gate;ManualDemoWire connection=wire;gate=null;wire=null;
        if(previous!=null)previous.stop();
        if(connection!=null)connection.abort();
        if(status!=null)status.setText(reason);
        if(form!=null)form.setVisibility(View.VISIBLE);
    }
    @Override protected void onResume(){super.onResume();resumed=true;}
    @Override protected void onPause(){resumed=false;stop("Sessão encerrada ao sair da tela.");super.onPause();}
    @Override public void onWindowFocusChanged(boolean hasFocus){super.onWindowFocusChanged(hasFocus);if(!hasFocus&&gate!=null)stop("Sessão encerrada ao perder foco.");}
    @Override protected void onDestroy(){stop("Sessão encerrada.");ui.removeCallbacksAndMessages(null);super.onDestroy();}
}
