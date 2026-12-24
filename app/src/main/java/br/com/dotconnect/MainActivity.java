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

/** Local-only, consent-based demonstration. No network or remote-control permission. */
public final class MainActivity extends Activity {
    private static final int CAPTURE_REQUEST = 103, NOTIFY_REQUEST = 104;
    private static final int BG = Color.rgb(21,23,25), FG = Color.rgb(242,245,243), MUTED = Color.rgb(180,190,192), GREEN = Color.rgb(187,224,199);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button start, stop, preview;
    private ImageView previewImage; private android.graphics.Bitmap previewBitmap;
    private boolean consentPending = false, previewVisible = false;
    private final Runnable refresh = new Runnable() { public void run() { updateStatus(); handler.postDelayed(this,500); }};
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // This app's own controls should not be visible inside screen captures.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ProjectionService.createChannel(this);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        LinearLayout content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(24),dp(24),dp(24),dp(28));
        scroll.addView(content); setContentView(scroll);
        addText(content,"Dot Connect",32,FG); addText(content,"v0.1 • Comandos e conversa continuam no ChatGPT oficial.",14,MUTED);
        addText(content,"Suporte remoto assistido",22,GREEN);
        addText(content,"Conexão externa não monitorada; aceite no telefone a cada sessão. O Dot Connect não confirma nem controla a sessão remota. Use apenas com a pessoa/dispositivo de confiança.",15,MUTED);
        button(content,"Abrir suporte remoto QuickSupport",new View.OnClickListener(){public void onClick(View v){confirmProvider("TeamViewer QuickSupport","com.teamviewer.quicksupport.market","com.android.vending","https://play.google.com/store/apps/details?id=com.teamviewer.quicksupport.market");}});
        button(content,"Abrir RustDesk oficial",new View.OnClickListener(){public void onClick(View v){confirmProvider("RustDesk","com.carriez.flutter_hbb","org.fdroid.fdroid","https://rustdesk.com/docs/en/client/android/");}});
        addText(content,"Sessão de tela",22,GREEN);
        status=addText(content,"Nenhuma sessão ativa.",17,FG);
        addText(content,"Você escolhe quando iniciar e parar. O Android pedirá autorização a cada sessão. Não digite senhas, códigos ou dados sensíveis durante a sessão. A captura encerra automaticamente ao bloquear a tela ou após 15 minutos.",15,MUTED);
        start=button(content,"Iniciar sessão local",new View.OnClickListener(){public void onClick(View v){requestSession();}});
        stop=button(content,"Encerrar sessão",new View.OnClickListener(){public void onClick(View v){stopService(new Intent(MainActivity.this,ProjectionService.class)); hidePreview(); updateStatus();}});
        preview=button(content,"Ver último quadro em memória",new View.OnClickListener(){public void onClick(View v){if(previewVisible){hidePreview();}else{previewVisible=true;updateStatus();}}});
        previewImage=new ImageView(this); previewImage.setAdjustViewBounds(true); previewImage.setVisibility(View.GONE); content.addView(previewImage,new LinearLayout.LayoutParams(-1,dp(260)));
        addText(content,"Captura local: limitação",22,GREEN); addText(content,"A captura local não transmite imagens nem permite controle por outro dispositivo. Para suporte remoto, use um dos provedores externos acima.",15,MUTED);
        addText(content,"Atalhos",22,GREEN); addText(content,"Abrem o navegador ou aplicativo oficial. O Dot Connect não recebe suas credenciais nem automatiza o login.",15,MUTED);
        button(content,"ChatGPT",new View.OnClickListener(){public void onClick(View v){openWebsite("https://chatgpt.com/");}});
        button(content,"Gmail",new View.OnClickListener(){public void onClick(View v){openWebsite("https://mail.google.com/");}});
        button(content,"Proton Mail",new View.OnClickListener(){public void onClick(View v){openWebsite("https://mail.proton.me/");}});
        addText(content,"Privacidade: nenhum quadro é gravado em disco. Não há permissão de internet no app. Telas protegidas pelo Android permanecem protegidas.",13,MUTED);
        updateStatus();
    }
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){handler.removeCallbacks(refresh);hidePreview();super.onPause();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView addText(LinearLayout l,String s,int sp,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(sp);t.setTextColor(color);t.setPadding(0,dp(10),0,dp(8));l.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;}
    private Button button(LinearLayout l,String s,View.OnClickListener click){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(click);b.setMinHeight(dp(48));l.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;}
    private void requestSession(){
        if(consentPending || ProjectionService.isRunning())return;
        if(((KeyguardManager)getSystemService(KEYGUARD_SERVICE)).isDeviceLocked()){toast("Desbloqueie o aparelho antes de iniciar.");return;}
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY_REQUEST);return;}
        NotificationManager nm=getSystemService(NotificationManager.class);
        if(!ProjectionService.notificationsEnabled(nm)){toast("Ative as notificações do Dot Connect para iniciar com indicador visível.");return;}
        MediaProjectionManager manager=getSystemService(MediaProjectionManager.class);
        consentPending=true;updateStatus();
        startActivityForResult(manager.createScreenCaptureIntent(),CAPTURE_REQUEST);
    }
    @Override public void onRequestPermissionsResult(int r,String[] perms,int[] result){super.onRequestPermissionsResult(r,perms,result);if(r==NOTIFY_REQUEST){toast(result.length>0 && result[0]==PackageManager.PERMISSION_GRANTED?"Notificação autorizada. Toque em iniciar sessão.":"Sessão não iniciada: a notificação é obrigatória.");}}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=CAPTURE_REQUEST)return;consentPending=false;if(result==RESULT_OK&&data!=null){Intent i=new Intent(this,ProjectionService.class).setAction(ProjectionService.ACTION_START);i.putExtra(ProjectionService.EXTRA_CODE,result);i.putExtra(ProjectionService.EXTRA_DATA,data);try{startForegroundService(i);}catch(RuntimeException ex){toast("Não foi possível iniciar a captura. Solicite uma nova autorização.");}}else toast("Autorização cancelada. Nenhuma captura foi iniciada.");updateStatus();}
    private void updateStatus(){boolean running=ProjectionService.isRunning();status.setText(running?"● Captura local ativa • nenhuma imagem é enviada.\nA notificação permite encerrar a sessão.":(consentPending?"Aguardando sua autorização no Android.":"Nenhuma sessão ativa."));start.setEnabled(!running&&!consentPending);stop.setEnabled(running);preview.setEnabled(running);if(!running)hidePreview();else if(previewVisible){android.graphics.Bitmap frame=ProjectionService.copyPreview();if(frame!=null){if(previewBitmap!=null){previewImage.setImageDrawable(null);previewBitmap.recycle();}previewBitmap=frame;previewImage.setImageBitmap(frame);previewImage.setVisibility(View.VISIBLE);}preview.setText("Ocultar quadro");}}
    private void hidePreview(){previewVisible=false;if(previewImage!=null){previewImage.setImageDrawable(null);previewImage.setVisibility(View.GONE);}if(previewBitmap!=null){previewBitmap.recycle();previewBitmap=null;}if(preview!=null)preview.setText("Ver último quadro em memória");}
    private void confirmProvider(final String label,final String packageId,final String expectedInstaller,final String officialUrl){
        new android.app.AlertDialog.Builder(this).setTitle("Abrir "+label+"?")
            .setMessage("A conexão será realizada no aplicativo externo, não pelo Dot Connect. Confirme cada sessão no telefone e não compartilhe senhas, códigos, telas financeiras ou transferências de arquivos. Encerre a sessão dentro do provedor. Não ative acesso desassistido.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Abrir",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){openProvider(packageId,expectedInstaller,officialUrl);}}).show();
    }
    private void openProvider(String packageId,String expectedInstaller,String officialUrl){
        stopService(new Intent(this,ProjectionService.class));hidePreview();
        try{
            android.content.pm.PackageManager pm=getPackageManager();
            String installer=Build.VERSION.SDK_INT>=30?pm.getInstallSourceInfo(packageId).getInstallingPackageName():pm.getInstallerPackageName(packageId);
            Intent launch=pm.getLaunchIntentForPackage(packageId);
            if(expectedInstaller.equals(installer)&&launch!=null){startActivity(launch);return;}
        }catch(android.content.pm.PackageManager.NameNotFoundException|ActivityNotFoundException|SecurityException ignored){}
        // Unknown provenance or not installed: offer only the official source, never sideload automatically.
        openWebsite(officialUrl);
    }
    private void openWebsite(String url){stopService(new Intent(this,ProjectionService.class));hidePreview();try{startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));}catch(ActivityNotFoundException ex){toast("Nenhum navegador disponível.");}}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
}
