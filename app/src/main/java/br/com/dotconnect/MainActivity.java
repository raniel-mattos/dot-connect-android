package br.com.dotconnect;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Consent-based local or private-network viewing. No remote-control permission. */
public final class MainActivity extends Activity {
    private static final int CAPTURE_REQUEST = 103, NOTIFY_REQUEST = 104, SCAN_REQUEST = 105;
    private static final int BG = Color.rgb(21,23,25), FG = Color.rgb(242,245,243), MUTED = Color.rgb(180,190,192), GREEN = Color.rgb(187,224,199);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button start, remote, manual, stop, preview;
    private String remoteIp, remotePin, remoteToken;
    private ImageView previewImage; private android.graphics.Bitmap previewBitmap;
    private boolean consentPending = false, scannerPending=false, previewVisible = false, transitionPending=false, visible=false;
    private final Runnable refresh = new Runnable() { public void run() { updateStatus(); handler.postDelayed(this,500); }};
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // This app's own controls should not be visible inside screen captures.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ProjectionService.createChannel(this);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        LinearLayout content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(24),dp(24),dp(24),dp(28));
        scroll.addView(content); setContentView(scroll);
        addText(content,"Dot Connect",32,FG); addText(content,"v0.3.2 • Compartilhamento de tela",14,MUTED);
        addText(content,"Sessão de tela",22,GREEN);
        status=addText(content,"Nenhuma sessão ativa.",17,FG);
        addText(content,"Aceite cada sessão no Android. Não mostre senhas nem dados sensíveis. Limite: 15 min.",15,MUTED);
        start=button(content,"Iniciar sessão local",new View.OnClickListener(){public void onClick(View v){requestSession(false);}});
        remote=button(content,"Escanear QR do PC",new View.OnClickListener(){public void onClick(View v){startScanner();}});
        manual=button(content,"Pareamento manual",new View.OnClickListener(){public void onClick(View v){pairViewer();}});
        stop=button(content,"Encerrar sessão",new View.OnClickListener(){public void onClick(View v){stopCapture(); hidePreview(); updateStatus();}});
        preview=button(content,"Ver último quadro em memória",new View.OnClickListener(){public void onClick(View v){if(previewVisible){hidePreview();}else{previewVisible=true;updateStatus();}}});
        previewImage=new ImageView(this); previewImage.setAdjustViewBounds(true); previewImage.setVisibility(View.GONE); content.addView(previewImage,new LinearLayout.LayoutParams(-1,dp(260)));
        addText(content,"Suporte externo",19,GREEN);
        button(content,"QuickSupport",new View.OnClickListener(){public void onClick(View v){confirmProvider("TeamViewer QuickSupport","com.teamviewer.quicksupport.market","com.android.vending","https://play.google.com/store/apps/details?id=com.teamviewer.quicksupport.market");}});
        button(content,"RustDesk",new View.OnClickListener(){public void onClick(View v){confirmProvider("RustDesk","com.carriez.flutter_hbb","org.fdroid.fdroid","https://rustdesk.com/docs/en/client/android/");}});
        button(content,"ChatGPT",new View.OnClickListener(){public void onClick(View v){openOfficialApp("ChatGPT","com.openai.chatgpt","https://chatgpt.com/");}});
        button(content,"Gmail",new View.OnClickListener(){public void onClick(View v){openOfficialApp("Gmail","com.google.android.gm","https://mail.google.com/");}});
        button(content,"Proton Mail",new View.OnClickListener(){public void onClick(View v){openOfficialApp("Proton Mail","ch.protonmail.android","https://mail.proton.me/");}});
        button(content,"Diagnóstico da última sessão",new View.OnClickListener(){public void onClick(View v){showDiagnostics();}});
        updateStatus();
    }
    @Override protected void onResume(){super.onResume();visible=true;handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){visible=false;handler.removeCallbacks(refresh);hidePreview();super.onPause();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView addText(LinearLayout l,String s,int sp,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(sp);t.setTextColor(color);t.setPadding(0,dp(10),0,dp(8));l.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;}
    private Button button(LinearLayout l,String s,View.OnClickListener click){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(click);b.setMinHeight(dp(48));l.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;}
    private void startScanner(){
        if(!CameraSafety.clear()){toast("Câmera não liberada. Feche o aplicativo e tente novamente.");return;}
        if(consentPending||scannerPending||transitionPending||ProjectionService.isRunning())return;
        scannerPending=true;updateStatus();
        try{startActivityForResult(new Intent(this,ScannerActivity.class),SCAN_REQUEST);}
        catch(RuntimeException e){scannerPending=false;updateStatus();toast("Scanner indisponível. Use pareamento manual.");}
    }
    private void confirmScanned(final PairingCode code){
        if(consentPending||scannerPending||transitionPending||ProjectionService.isRunning())return;
        new android.app.AlertDialog.Builder(this).setTitle("Compartilhar com PC "+code.ip+"?")
            .setMessage("Confirme que o QR veio do seu próprio PC. Não mostre senhas nem dados sensíveis.")
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Autorizar",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){
                remoteIp=code.ip;remotePin=code.pin;remoteToken=code.token;requestSession(true);
            }}).show();
    }
    private void pairViewer(){
        if(!CameraSafety.clear()){toast("Câmera não liberada. Feche o aplicativo e tente novamente.");return;}
        if(consentPending||scannerPending||transitionPending||ProjectionService.isRunning())return;
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(16),0,dp(16),0);
        android.widget.EditText ip=new android.widget.EditText(this), pin=new android.widget.EditText(this), token=new android.widget.EditText(this);
        ip.setHint("IP privado do PC");pin.setHint("Certificado SHA-256 (64 caracteres)");token.setHint("Código de sessão (64 caracteres)");
        for(android.widget.EditText field:new android.widget.EditText[]{ip,pin,token}){field.setSingleLine(true);field.setSaveEnabled(false);fields.addView(field);}
        token.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new android.app.AlertDialog.Builder(this).setTitle("Parear visualizador")
            .setMessage("Apenas o PC de confiança na rede privada receberá a tela ao vivo. Compare o certificado e código apresentados no próprio PC. Não compartilhe senhas, OTP ou dados financeiros. Encerrar interrompe o envio. Sem controle de toque.")
            .setView(fields).setNegativeButton("Cancelar",null).setPositiveButton("Autorizar",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){
                String i=ip.getText().toString().trim(), p=pin.getText().toString().trim(), t=token.getText().toString().trim();
                try{PairingCode code=PairingCode.manual(i,p,t);remoteIp=code.ip;remotePin=code.pin;remoteToken=code.token;requestSession(true);}catch(IllegalArgumentException e){toast("Dados de pareamento inválidos.");}
                token.setText("");
            }}).show();
    }
    private void clearPair(){remoteIp=null;remotePin=null;remoteToken=null;}
    private void requestSession(boolean sharing){
        if(!CameraSafety.clear()){clearPair();toast("Câmera não liberada. Compartilhamento bloqueado.");return;}
        if(consentPending || scannerPending || transitionPending || ProjectionService.isRunning())return;
        if(!sharing)clearPair();
        if(((KeyguardManager)getSystemService(KEYGUARD_SERVICE)).isDeviceLocked()){clearPair();toast("Desbloqueie o aparelho antes de iniciar.");return;}
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){clearPair();requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY_REQUEST);return;}
        NotificationManager nm=getSystemService(NotificationManager.class);
        if(!ProjectionService.notificationsEnabled(nm)){clearPair();toast("Ative as notificações do Dot Connect para iniciar com indicador visível.");return;}
        MediaProjectionManager manager=getSystemService(MediaProjectionManager.class);
        consentPending=true;updateStatus();
        startActivityForResult(manager.createScreenCaptureIntent(),CAPTURE_REQUEST);
    }
    @Override public void onRequestPermissionsResult(int r,String[] perms,int[] result){super.onRequestPermissionsResult(r,perms,result);if(r==NOTIFY_REQUEST){toast(result.length>0 && result[0]==PackageManager.PERMISSION_GRANTED?"Notificação autorizada. Toque em iniciar sessão.":"Sessão não iniciada: a notificação é obrigatória.");}}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);
        if(request==SCAN_REQUEST){
            if(!scannerPending)return;
            scannerPending=false;updateStatus();
            if(!CameraSafety.clear()){toast("Câmera não liberada. Compartilhamento bloqueado.");return;}
            if(result==RESULT_OK&&data!=null){try{confirmScanned(PairingCode.parse(data.getStringExtra(ScannerActivity.EXTRA_PAYLOAD)));}catch(IllegalArgumentException e){toast("QR inválido.");}}
            return;
        }
        if(request!=CAPTURE_REQUEST)return;if(!consentPending){clearPair();return;}consentPending=false;if(result==RESULT_OK&&data!=null){Intent i=new Intent(this,ProjectionService.class).setAction(ProjectionService.ACTION_START);i.putExtra(ProjectionService.EXTRA_CODE,result);i.putExtra(ProjectionService.EXTRA_DATA,data);if(remoteIp!=null){i.putExtra(ProjectionService.EXTRA_IP,remoteIp);i.putExtra(ProjectionService.EXTRA_PIN,remotePin);i.putExtra(ProjectionService.EXTRA_TOKEN,remoteToken);}if(!ProjectionService.prepareStart()){clearPair();updateStatus();return;}try{startForegroundService(i);}catch(RuntimeException ex){ProjectionService.cancelBeforeDispatch();toast("Não foi possível iniciar a captura. Solicite uma nova autorização.");}}else toast("Autorização cancelada. Nenhuma captura foi iniciada.");clearPair();updateStatus();}
    private void updateStatus(){
        SessionGate.State state=ProjectionService.state();boolean active=state==SessionGate.State.ACTIVE;boolean idle=state==SessionGate.State.IDLE;boolean canStart=idle&&CameraSafety.clear();
        status.setText(!CameraSafety.clear()&&!scannerPending?"Câmera não liberada. Feche o aplicativo.":state==SessionGate.State.STARTING?"Iniciando sessão…":state==SessionGate.State.STOPPING?(ProjectionService.lastStopReason().startsWith("Encerramento")?ProjectionService.lastStopReason():"Encerrando sessão…"):active?(ProjectionService.isRemoteConnected()?"● Compartilhando com PC":ProjectionService.isRemoteRequested()?"● Conectando ao PC":"● Captura local ativa"):(consentPending?"Aguardando sua autorização no Android.":"Nenhuma sessão ativa."));
        start.setEnabled(canStart&&!consentPending&&!scannerPending&&!transitionPending);remote.setEnabled(canStart&&!consentPending&&!scannerPending&&!transitionPending);manual.setEnabled(canStart&&!consentPending&&!scannerPending&&!transitionPending);stop.setEnabled(active&&!transitionPending);preview.setEnabled(active&&!transitionPending);
        if(!active)hidePreview();else if(previewVisible){android.graphics.Bitmap frame=ProjectionService.copyPreview();if(frame!=null){if(previewBitmap!=null){previewImage.setImageDrawable(null);previewBitmap.recycle();}previewBitmap=frame;previewImage.setImageBitmap(frame);previewImage.setVisibility(View.VISIBLE);}preview.setText("Ocultar quadro");}
    }
    private void hidePreview(){previewVisible=false;if(previewImage!=null){previewImage.setImageDrawable(null);previewImage.setVisibility(View.GONE);}if(previewBitmap!=null){previewBitmap.recycle();previewBitmap=null;}if(preview!=null)preview.setText("Ver último quadro em memória");}
    private void confirmProvider(final String label,final String packageId,final String expectedInstaller,final String officialUrl){
        if(!canOpenShortcut())return;
        new android.app.AlertDialog.Builder(this).setTitle("Abrir "+label+"?")
            .setMessage("A conexão será realizada no aplicativo externo, não pelo Dot Connect. Confirme cada sessão no telefone e não compartilhe senhas, códigos, telas financeiras ou transferências de arquivos. Encerre a sessão dentro do provedor. Não ative acesso desassistido.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Abrir",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){openProvider(packageId,expectedInstaller,officialUrl);}}).show();
    }
    private boolean canOpenShortcut(){
        SessionGate.State state=ProjectionService.state();
        if(consentPending||scannerPending||transitionPending||state==SessionGate.State.STARTING||state==SessionGate.State.STOPPING){toast("Aguarde o encerramento ou início da sessão.");return false;}
        return visible&&!isFinishing()&&!isDestroyed();
    }
    private void stopCapture(){
        if(ProjectionService.state()==SessionGate.State.ACTIVE)ProjectionService.requestStop();
    }
    /** One common gate for all app and browser destinations; timeout fails closed. */
    private void afterCaptureStopped(final Runnable action){
        if(!canOpenShortcut())return;
        transitionPending=true;stopCapture();hidePreview();updateStatus();
        final long started=android.os.SystemClock.elapsedRealtime();
        handler.post(new Runnable(){public void run(){
            if(!visible||isFinishing()||isDestroyed()){transitionPending=false;return;}
            if(ProjectionService.state()!=SessionGate.State.IDLE){
                if(android.os.SystemClock.elapsedRealtime()-started<5000L)handler.postDelayed(this,100);
                else{transitionPending=false;updateStatus();toast("Captura ainda não encerrada. Destino não aberto.");}
                return;
            }
            transitionPending=false;updateStatus();action.run();
        }});
    }
    private boolean knownOrigin(String packageId,String expectedInstaller,boolean allowPreinstalled)throws PackageManager.NameNotFoundException{
        PackageManager pm=getPackageManager();
        String installer=Build.VERSION.SDK_INT>=30?pm.getInstallSourceInfo(packageId).getInstallingPackageName():pm.getInstallerPackageName(packageId);
        int flags=pm.getApplicationInfo(packageId,0).flags;
        return expectedInstaller.equals(installer)||(allowPreinstalled&&(flags&(android.content.pm.ApplicationInfo.FLAG_SYSTEM|android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0);
    }
    private void openProvider(final String packageId,final String expectedInstaller,final String officialUrl){
        afterCaptureStopped(new Runnable(){public void run(){launchKnownApp("Suporte remoto",packageId,expectedInstaller,false,officialUrl);}});
    }
    private void openOfficialApp(final String label,final String packageId,final String officialUrl){
        afterCaptureStopped(new Runnable(){public void run(){launchKnownApp(label,packageId,"com.android.vending",true,officialUrl);}});
    }
    private void launchKnownApp(String label,String packageId,String expectedInstaller,boolean allowPreinstalled,final String officialUrl){
        try{
            Intent launch=getPackageManager().getLaunchIntentForPackage(packageId);
            if(launch!=null&&knownOrigin(packageId,expectedInstaller,allowPreinstalled)){
                launch.setPackage(packageId);startActivity(launch);return;
            }
        }catch(PackageManager.NameNotFoundException|ActivityNotFoundException|SecurityException ignored){}
        // Package and installer information are not cryptographic publisher authentication.
        new android.app.AlertDialog.Builder(MainActivity.this).setTitle(label+" não disponível")
            .setMessage("Origem não reconhecida ou aplicativo indisponível. Abrir o site oficial?")
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Abrir site oficial",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){openWebsite(officialUrl);}}).show();
    }
    private void openWebsite(final String url){
        afterCaptureStopped(new Runnable(){public void run(){try{startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));}catch(ActivityNotFoundException ex){toast("Nenhum navegador disponível.");}}});
    }
    private void showDiagnostics(){
        String info="Última sessão neste processo: "+ProjectionService.lastStopReason();
        if(Build.VERSION.SDK_INT>=30){
            try{
                android.app.ActivityManager manager=getSystemService(android.app.ActivityManager.class);
                java.util.List<android.app.ApplicationExitInfo> exits=manager.getHistoricalProcessExitReasons(getPackageName(),0,8);
                for(android.app.ApplicationExitInfo exit:exits){
                    if(!getPackageName().equals(exit.getProcessName()))continue;
                    int reason=exit.getReason();String label=null;
                    switch(reason){
                        case android.app.ApplicationExitInfo.REASON_CRASH:label="Falha Java";break;
                        case android.app.ApplicationExitInfo.REASON_CRASH_NATIVE:label="Falha nativa";break;
                        case android.app.ApplicationExitInfo.REASON_ANR:label="Aplicativo não respondeu (ANR)";break;
                        case android.app.ApplicationExitInfo.REASON_LOW_MEMORY:label="Memória insuficiente";break;
                        case android.app.ApplicationExitInfo.REASON_SIGNALED:label="Processo encerrado por sinal";break;
                        case android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:label="Uso excessivo de recursos";break;
                    }
                    if(label!=null){
                        info+="\n\nÚltima saída relevante registrada pelo Android (pode ser da versão anterior): "+label+
                            ", código "+reason+", status "+exit.getStatus()+", "+java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(exit.getTimestamp()));
                        break;
                    }
                }
            }catch(RuntimeException e){info+="\nHistórico de saídas indisponível neste aparelho.";}
        }
        info+="\n\n"+CrashDiagnostics.report();
        final boolean enabled=CrashDiagnostics.enabled();
        new android.app.AlertDialog.Builder(this).setTitle("Diagnóstico local").setMessage(info)
            .setPositiveButton("Fechar",null)
            .setNeutralButton(enabled?"Desativar e apagar":"Ativar registro local",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){
                if(enabled){
                    toast(CrashDiagnostics.setEnabled(false)?"Registro desativado e apagado.":"Não foi possível confirmar a exclusão.");
                }else{
                    new android.app.AlertDialog.Builder(MainActivity.this).setTitle("Ativar diagnóstico opcional?")
                        .setMessage("Se ocorrer outra falha Java, salvar somente a classe da exceção, data e até três pontos do código do Dot Connect, neste aparelho. Nenhuma mensagem de erro, tela, senha, endereço ou envio automático. Você pode desativar e apagar quando quiser.")
                        .setNegativeButton("Não",null)
                        .setPositiveButton("Ativar",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface dialog,int which){
                            toast(CrashDiagnostics.setEnabled(true)?"Registro local ativado.":"Não foi possível ativar o registro.");
                        }}).show();
                }
            }}).show();
    }
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
}
