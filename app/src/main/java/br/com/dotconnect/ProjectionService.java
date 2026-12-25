package br.com.dotconnect;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.DisplayMetrics;
import android.util.Log;
import java.nio.ByteBuffer;

/** Consent-based screen capture. Native Image lifetimes never overlap image-reader teardown. */
public final class ProjectionService extends Service {
    static final String ACTION_START="br.com.dotconnect.START", ACTION_STOP="br.com.dotconnect.STOP", EXTRA_CODE="code", EXTRA_DATA="data", EXTRA_IP="viewer_ip", EXTRA_PIN="viewer_pin", EXTRA_TOKEN="viewer_token";
    private static final String CHANNEL="active_projection", TAG="DotConnectSession";
    private static final int NOTIFICATION_ID=71;
    private static final long MAX_SESSION_MS=15*60*1000L, FRAME_INTERVAL_MS=1000L, SEND_INTERVAL_MS=1000L;
    private static final FrameSlot<Bitmap> FRAMES=new FrameSlot<Bitmap>(new FrameSlot.Disposer<Bitmap>(){
        public void dispose(Bitmap b){if(!b.isRecycled())b.recycle();}
    });
    private static final FrameSlot.Copier<Bitmap> COPY_FRAME=new FrameSlot.Copier<Bitmap>(){
        public Bitmap copy(Bitmap b){return b.isRecycled()?null:b.copy(Bitmap.Config.ARGB_8888,false);}
    };
    private static final SessionGate GATE=new SessionGate();
    private static volatile boolean running,remoteRequested,remoteConnected;
    private static volatile ProjectionService activeService;
    private static volatile String lastStopReason="Nenhuma sessão encerrada neste processo.";
    static String lastStopReason(){return lastStopReason;}
    static SessionGate.State state(){return GATE.state();}
    static boolean prepareStart(){return CameraSafety.clear()&&GATE.begin();}
    static void cancelBeforeDispatch(){GATE.cancelledBeforeDispatch();}
    static boolean requestStop(){
        if(!GATE.stop())return false;
        lastStopReason="Encerrada pelo usuário";
        ProjectionService s=activeService;
        if(s!=null){
            s.revokeImmediately();
            Handler h=s.main;if(h!=null)h.post(new Runnable(){public void run(){s.endSession("Encerrada pelo usuário");}});
        }
        return true;
    }
    static boolean isRunning(){return state()!=SessionGate.State.IDLE;}
    static boolean isRemoteRequested(){return remoteRequested;}
    static boolean isRemoteConnected(){return remoteConnected;}
    static Bitmap copyPreview(){
        ProjectionService s=activeService;
        return s!=null&&s.shareAllowed()?FRAMES.copy(s.generation,COPY_FRAME,s.permit):null;
    }

    private final CaptureGate capture=new CaptureGate();
    private volatile long generation,deadline;
    private final ShareGuard.Permit permit=new ShareGuard.Permit(){public boolean allowed(){return shareAllowed();}};
    private volatile boolean finishing;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private Handler main, captureHandler, transportHandler;
    private HandlerThread captureWorker,transportWorker;
    private boolean receiverRegistered;
    private long lastFrame;
    private ByteBuffer contiguous;
    private byte[] row;
    private volatile RemoteViewer viewer;
    private final TeardownBarrier teardown=new TeardownBarrier();
    private boolean foregroundStarted,selfStopIssued,destroying,destroyed,ownsSession,foregroundRemovalFailed;
    private String stopRequestedReason;
    private final Runnable teardownWarning=new Runnable(){public void run(){
        if(!teardown.ready())warnTeardown("Encerramento ainda não confirmado. Se persistir, force a parada do Dot Connect.");
    }};

    private final Runnable expiry=new Runnable(){public void run(){endSession("Limite de 15 minutos");}};
    private final Runnable monitor=new Runnable(){public void run(){
        if(!running||finishing)return;
        if(!shareAllowed()){endSession("Sessão não autorizada: bloqueio, suspensão, notificação ou prazo");return;}
        RemoteViewer current=viewer;
        if(current!=null&&current.expired()){endSession("Visualizador deixou de responder");return;}
        main.postDelayed(this,2000);
    }};
    private final BroadcastReceiver screenOff=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){if(Intent.ACTION_SCREEN_OFF.equals(i.getAction()))endSession("Tela desligada");}};
    private final MediaProjection.Callback callback=new MediaProjection.Callback(){@Override public void onStop(){endSession("Captura revogada pelo Android");}};
    private final Runnable sendTick=new Runnable(){public void run(){
        final RemoteViewer connection=viewer;
        if(connection==null||finishing)return;
        Bitmap frame=null;
        try{
            if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para envio");return;}
            frame=FRAMES.copy(generation,COPY_FRAME,permit);
            if(frame!=null){
                if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para envio");return;}
                connection.send(frame,permit);
            }
        }catch(Exception e){fail("Falha no envio",e);return;}
        catch(OutOfMemoryError e){fail("Memória insuficiente no envio",e);return;}
        finally{if(frame!=null&&!frame.isRecycled())frame.recycle();}
        Handler handler=transportHandler;
        if(shareAllowed()&&handler!=null)handler.postDelayed(this,frame==null?200:SEND_INTERVAL_MS);
        else revokeFromWorker("Sessão não autorizada para envio");
    }};

    private boolean shareAllowed(){
        if(activeService!=this||state()!=SessionGate.State.ACTIVE||!running||finishing||!FRAMES.isCurrent(generation))return false;
        try{
            PowerManager power=getSystemService(PowerManager.class);
            KeyguardManager keyguard=getSystemService(KeyguardManager.class);
            boolean interactive=power.isInteractive(),unlocked=!keyguard.isDeviceLocked();
            boolean indicator=notificationsEnabled(getSystemService(NotificationManager.class));
            // Read lifecycle/generation/deadline after system calls, just before allowing the operation.
            return ShareGuard.allowed(state(),running,finishing,FRAMES.isCurrent(generation),
                interactive,unlocked,indicator,SystemClock.elapsedRealtime(),deadline);
        }catch(RuntimeException e){return false;}
    }
    private void revokeImmediately(){
        if(activeService==this)running=false;
        RemoteViewer c=viewer;if(c!=null)c.abort(); // close raw socket first, no TLS/ACK wait
        try{FRAMES.end(generation);}catch(RuntimeException e){Log.w(TAG,"Falha ao invalidar quadro: "+e.getClass().getSimpleName());} // revoke guard already denies all frames
    }
    private void revokeFromWorker(final String reason){
        if(activeService!=this||finishing)return;
        // A user stop has already invalidated the gate and closed the socket. Do not replace its reason.
        if(!GATE.stop())return;
        lastStopReason=reason;revokeImmediately();
        Handler h=main;if(h!=null)h.post(new Runnable(){public void run(){endSession(reason);}});
    }

    static void createChannel(Context context){
        NotificationManager n=context.getSystemService(NotificationManager.class);
        if(n.getNotificationChannel(CHANNEL)==null){
            NotificationChannel c=new NotificationChannel(CHANNEL,"Sessão de tela ativa",NotificationManager.IMPORTANCE_LOW);
            c.setDescription("Indicador persistente e botão de encerramento do compartilhamento.");
            c.setShowBadge(false);n.createNotificationChannel(c);
        }
    }
    static boolean notificationsEnabled(NotificationManager n){
        NotificationChannel c=n.getNotificationChannel(CHANNEL);
        return n.areNotificationsEnabled()&&c!=null&&c.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    @Override public void onCreate(){
        super.onCreate();main=new Handler(Looper.getMainLooper());
        // A stale notification may start another service after Android destroys the previous one.
        // Never let that instance acknowledge or complete the previous session's teardown.
        if(activeService==null&&state()==SessionGate.State.STARTING){activeService=this;ownsSession=true;}
        createChannel(this);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(!ownsSession){stopSelf();return START_NOT_STICKY;}
        if(intent==null||ACTION_STOP.equals(intent.getAction())){endSession("Encerrada pelo usuário");return START_NOT_STICKY;}
        if(!ACTION_START.equals(intent.getAction())||running||finishing)return START_NOT_STICKY;
        if(state()!=SessionGate.State.STARTING||!CameraSafety.clear()){endSession("Estado de início inválido");return START_NOT_STICKY;}
        Intent data=intent.getParcelableExtra(EXTRA_DATA);
        int result=intent.getIntExtra(EXTRA_CODE,Activity.RESULT_CANCELED);
        if(result!=Activity.RESULT_OK||data==null){endSession("Consentimento ausente");return START_NOT_STICKY;}
        try{
            String ip=intent.getStringExtra(EXTRA_IP);
            remoteConnected=false;
            if(ip!=null){viewer=new RemoteViewer(ip,intent.getStringExtra(EXTRA_PIN),intent.getStringExtra(EXTRA_TOKEN));remoteRequested=true;}
            // Promote immediately, before resource/worker allocation.
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(NOTIFICATION_ID,notification());
            foregroundStarted=true;
            if(!notificationsEnabled(getSystemService(NotificationManager.class))||getSystemService(KeyguardManager.class).isDeviceLocked()){endSession("Notificação ou desbloqueio indisponível");return START_NOT_STICKY;}
            MediaProjectionManager pm=getSystemService(MediaProjectionManager.class);
            projection=pm.getMediaProjection(result,data);
            if(projection==null){endSession("Captura indisponível");return START_NOT_STICKY;}
            projection.registerCallback(callback,main);
            DisplayMetrics metrics=getResources().getDisplayMetrics();
            int w=Math.max(1,metrics.widthPixels),h=Math.max(1,metrics.heightPixels);
            float ratio=Math.min(1f,720f/Math.max(w,h));
            w=Math.max(2,Math.round(w*ratio));h=Math.max(2,Math.round(h*ratio));
            captureWorker=new HandlerThread("screen-capture");captureWorker.start();
            captureHandler=new Handler(captureWorker.getLooper());
            reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener(){public void onImageAvailable(ImageReader source){onFrame(source);}},captureHandler);
            generation=FRAMES.begin();deadline=SystemClock.elapsedRealtime()+MAX_SESSION_MS;capture.enable();running=true;
            display=projection.createVirtualDisplay("Dot Connect",w,h,metrics.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,main);
            if(display==null){endSession("Display indisponível");return START_NOT_STICKY;}
            IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if(Build.VERSION.SDK_INT>=33)registerReceiver(screenOff,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(screenOff,filter);
            receiverRegistered=true;
            if(!GATE.activate()){endSession("Estado de sessão inválido");return START_NOT_STICKY;}
            final ImageReader initialReader=reader;
            captureHandler.post(new Runnable(){public void run(){onFrame(initialReader);}});
            if(viewer!=null)startTransport(viewer);
            main.postDelayed(expiry,MAX_SESSION_MS);main.postDelayed(monitor,2000);
        }catch(RuntimeException e){endSession("Falha no início: "+e.getClass().getSimpleName());}
        catch(OutOfMemoryError e){endSession("Memória insuficiente no início");}
        return START_NOT_STICKY;
    }
    private void startTransport(final RemoteViewer connection){
        transportWorker=new HandlerThread("screen-transport");transportWorker.start();
        transportHandler=new Handler(transportWorker.getLooper());
        transportHandler.post(new Runnable(){public void run(){
            try{
                connection.connect(permit);
                if(!shareAllowed()){revokeFromWorker("Sessão não autorizada após conexão");return;}
                main.post(new Runnable(){public void run(){if(running&&!finishing&&state()==SessionGate.State.ACTIVE)remoteConnected=true;}});
                sendTick.run();
            }catch(Exception e){fail("Falha de conexão",e);}
            catch(OutOfMemoryError e){fail("Memória insuficiente na conexão",e);}
        }});
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,ProjectionService.class).setAction(ACTION_STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setContentTitle(viewer==null?"Dot Connect • captura local":"Dot Connect • compartilhamento remoto").setContentText(viewer==null?"Nenhuma imagem enviada. Encerrar para parar.":"Visualizador pareado: "+viewer.ip+" • Encerrar para parar.").setSmallIcon(android.R.drawable.ic_menu_camera).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(open).addAction(new Notification.Action.Builder(null,"Encerrar",stop).build()).build();
    }
    private void onFrame(final ImageReader source){
        if(state()!=SessionGate.State.ACTIVE||finishing)return;
        if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para captura");return;}
        try{
            // readAndClose is the ONLY place that accesses the native image/plane. The lock
            // excludes ImageReader.close() and is released before frame publication/network.
            Bitmap b=capture.read(new CaptureGate.Read<Bitmap>(){public Bitmap read(){return readAndClose(source);}});
            if(b==null)return;
            if(!shareAllowed()){b.recycle();revokeFromWorker("Sessão não autorizada para publicar quadro");return;}
            if(!FRAMES.publish(generation,b,permit))revokeFromWorker("Sessão não autorizada para publicar quadro");
        }catch(RuntimeException e){fail("Falha na leitura de tela",e);}
        catch(OutOfMemoryError e){fail("Memória insuficiente na captura",e);}
    }
    private Bitmap readAndClose(ImageReader source){
        if(!running||finishing||source!=reader)return null;
        try(Image image=source.acquireLatestImage()){
            if(image==null||!running||finishing)return null;
            long now=SystemClock.elapsedRealtime();
            if(now-lastFrame<FRAME_INTERVAL_MS)return null;
            lastFrame=now;
            Image.Plane plane=image.getPlanes()[0];ByteBuffer buffer=plane.getBuffer();
            int width=image.getWidth(),height=image.getHeight(),rowStride=plane.getRowStride(),pixelStride=plane.getPixelStride();
            if(width<1||height<1||width>720||height>720||pixelStride!=4||rowStride<width*4)return null;
            int bytes=width*height*4;
            if(contiguous==null||contiguous.capacity()!=bytes)contiguous=ByteBuffer.allocateDirect(bytes);
            if(row==null||row.length!=width*4)row=new byte[width*4];
            contiguous.clear();
            for(int y=0;y<height;y++){
                long start=(long)y*rowStride;
                if(start+row.length>buffer.limit())return null;
                buffer.position((int)start);buffer.get(row);contiguous.put(row);
            }
            contiguous.flip();
            Bitmap b=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            try{b.copyPixelsFromBuffer(contiguous);return b;}
            catch(RuntimeException e){b.recycle();throw e;}
            catch(OutOfMemoryError e){b.recycle();throw e;}
        }
    }
    private void fail(final String stage,final Throwable error){
        // Never include exception text, addresses, tokens, frame data or stack traces.
        final String reason=stage+": "+error.getClass().getSimpleName();
        revokeFromWorker(reason);
    }
    private void endSession(String reason){
        if(finishing)return;
        finishing=true;stopRequestedReason=reason;lastStopReason=reason;Log.i(TAG,reason);
        GATE.stop();revokeImmediately();
        remoteConnected=false;remoteRequested=false;
        if(main!=null){main.removeCallbacks(expiry);main.removeCallbacks(monitor);}
        if(receiverRegistered){
            try{unregisterReceiver(screenOff);receiverRegistered=false;}
            catch(RuntimeException e){receiverRegistered=false;Log.w(TAG,"Falha ao remover indicador: "+e.getClass().getSimpleName());}
        }
        // Never stopService or close TLS/ImageReader on the UI thread while owners are working.
        // Both workers acknowledge their own resource cleanup; no blocking join on main.
        updateStoppingNotification("Encerrando compartilhamento…");
        if(main!=null)main.postDelayed(teardownWarning,5000);
        closeCaptureOnOwner();
        closeTransportOnOwner();
    }
    private void updateStoppingNotification(String detail){
        if(!foregroundStarted||destroying||destroyed)return;
        try{
            Notification n=new Notification.Builder(this,CHANNEL).setContentTitle("Dot Connect • encerrando")
                .setContentText(detail).setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true).setOnlyAlertOnce(true).build();
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,n);
        }catch(RuntimeException e){Log.w(TAG,"Falha no indicador: "+e.getClass().getSimpleName());}
    }
    private void warnTeardown(String reason){
        lastStopReason=reason;Log.w(TAG,reason);updateStoppingNotification(reason);
    }
    private void closeCaptureOnOwner(){
        final Handler handler=captureHandler;
        final HandlerThread worker=captureWorker;
        if(handler==null){
            // No callback was ever installed without a handler; failed startup has no reader in flight.
            captureClosed(releaseCaptureResources());return;
        }
        try{handler.removeCallbacksAndMessages(null);}catch(RuntimeException e){Log.w(TAG,"Falha ao cancelar captura: "+e.getClass().getSimpleName());}
        try{
            if(!handler.post(new Runnable(){public void run(){
                boolean ok=releaseCaptureResources();
                try{if(worker!=null)worker.quitSafely();}catch(RuntimeException e){ok=false;}
                final boolean result=ok;
                main.post(new Runnable(){public void run(){captureClosed(result);}});
            }}))captureClosed(false);
        }catch(RuntimeException e){captureClosed(false);}
    }
    private boolean releaseCaptureResources(){
        try{
            return capture.close(new CaptureGate.Close(){public boolean close(){
                boolean ok=true;
                if(display!=null){try{display.release();display=null;}catch(RuntimeException e){ok=false;}}
                if(reader!=null){
                    try{reader.setOnImageAvailableListener(null,null);}catch(RuntimeException e){Log.w(TAG,"Falha ao remover listener: "+e.getClass().getSimpleName());}
                    try{reader.close();reader=null;}catch(RuntimeException e){ok=false;}
                }
                if(contiguous!=null){contiguous.clear();while(contiguous.remaining()>=8)contiguous.putLong(0L);while(contiguous.hasRemaining())contiguous.put((byte)0);contiguous=null;}
                if(row!=null){java.util.Arrays.fill(row,(byte)0);row=null;}
                return ok;
            }});
        }catch(RuntimeException e){Log.w(TAG,"Falha ao liberar captura: "+e.getClass().getSimpleName());return false;}
    }
    private void captureClosed(boolean result){
        captureHandler=null;captureWorker=null;
        teardown.acknowledge(TeardownBarrier.Resource.CAPTURE,result);
        // Only a confirmed closure permits stopping projection; if the owner post failed,
        // native resources may still be in flight. Do not touch projection in that case.
        if(!result||!teardown.mayStopProjection()){
            teardown.acknowledge(TeardownBarrier.Resource.PROJECTION,false);
            maybeCompleteTeardown();return;
        }
        boolean projectionClosed=true;
        if(projection!=null){
            try{projection.unregisterCallback(callback);}catch(RuntimeException e){Log.w(TAG,"Falha ao remover callback: "+e.getClass().getSimpleName());}
            try{projection.stop();projection=null;}catch(RuntimeException e){projectionClosed=false;}
        }
        teardown.acknowledge(TeardownBarrier.Resource.PROJECTION,projectionClosed);
        maybeCompleteTeardown();
    }
    private void closeTransportOnOwner(){
        final Handler handler=transportHandler;
        final HandlerThread worker=transportWorker;
        final RemoteViewer connection=viewer;
        if(handler==null){
            // No transport runnable was started. No TLS handshake/ACK can be in flight.
            boolean ok=true;try{if(connection!=null)ok=connection.close();}catch(RuntimeException e){ok=false;}
            transportClosed(ok);return;
        }
        try{handler.removeCallbacksAndMessages(null);}catch(RuntimeException e){Log.w(TAG,"Falha ao cancelar transporte: "+e.getClass().getSimpleName());}
        try{
            if(!handler.post(new Runnable(){public void run(){
                boolean ok=true;
                try{if(connection!=null)ok=connection.close();}catch(RuntimeException e){ok=false;}
                try{if(worker!=null)worker.quitSafely();}catch(RuntimeException e){ok=false;}
                final boolean result=ok;
                main.post(new Runnable(){public void run(){transportClosed(result);}});
            }}))transportClosed(false);
        }catch(RuntimeException e){transportClosed(false);}
    }
    private void transportClosed(boolean result){
        transportHandler=null;transportWorker=null;
        if(result)viewer=null;
        teardown.acknowledge(TeardownBarrier.Resource.TRANSPORT,result);
        maybeCompleteTeardown();
    }
    private void maybeCompleteTeardown(){
        if(teardown.failed()){
            warnTeardown("Encerramento não confirmado. Force a parada do Dot Connect se persistir.");
            return;
        }
        if(!teardown.ready())return;
        if(main!=null)main.removeCallbacks(teardownWarning);
        if(destroyed){
            lastStopReason=foregroundRemovalFailed?"Recursos liberados; remoção explícita do indicador falhou; serviço encerrado.":stopRequestedReason+" (recursos liberados)";
            if(activeService==this)activeService=null;
            GATE.completed(true);return;
        }
        if(destroying||selfStopIssued)return;
        selfStopIssued=true;
        try{
            if(foregroundStarted){stopForeground(STOP_FOREGROUND_REMOVE);foregroundStarted=false;}
        }catch(RuntimeException e){foregroundRemovalFailed=true;lastStopReason="Recursos liberados; Android não confirmou remoção explícita do indicador.";Log.w(TAG,"Falha ao remover foreground: "+e.getClass().getSimpleName());}
        try{stopSelf();}catch(RuntimeException e){warnTeardown("Recursos liberados, mas Android não confirmou encerramento do serviço.");}
    }
    @Override public void onDestroy(){
        if(!ownsSession){super.onDestroy();return;}
        destroying=true;
        try{
            if(!finishing)endSession("Serviço encerrado pelo Android ou pela tela de recentes");
        }finally{
            try{super.onDestroy();}finally{destroyed=true;maybeCompleteTeardown();}
        }
    }
    @Override public void onTaskRemoved(Intent root){if(ownsSession)endSession("Tarefa removida");super.onTaskRemoved(root);}
    @Override public IBinder onBind(Intent i){return null;}
}
