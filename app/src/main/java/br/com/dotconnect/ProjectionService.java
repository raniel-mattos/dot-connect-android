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
import java.nio.ByteBuffer;

/** Never writes images to disk; optional paired TLS viewer. Consent result is held only in process memory. */
public final class ProjectionService extends Service {
    static final String ACTION_START="br.com.dotconnect.START", ACTION_STOP="br.com.dotconnect.STOP", EXTRA_CODE="code", EXTRA_DATA="data", EXTRA_IP="viewer_ip", EXTRA_PIN="viewer_pin", EXTRA_TOKEN="viewer_token";
    private static final String CHANNEL="active_projection";
    private static final int NOTIFICATION_ID=71;
    private static final long MAX_SESSION_MS=15*60*1000L, FRAME_INTERVAL_MS=1000L;
    private static final FrameSlot<Bitmap> FRAMES=new FrameSlot<Bitmap>(new FrameSlot.Disposer<Bitmap>(){
        public void dispose(Bitmap b){if(!b.isRecycled())b.recycle();}
    });
    private static final FrameSlot.Copier<Bitmap> COPY_FRAME=new FrameSlot.Copier<Bitmap>(){
        public Bitmap copy(Bitmap b){return b.isRecycled()?null:b.copy(Bitmap.Config.ARGB_8888,false);}
    };
    private static volatile boolean running=false;
    private static final SessionGate GATE=new SessionGate();
    static SessionGate.State state(){return GATE.state();}
    static boolean prepareStart(){return CameraSafety.clear()&&GATE.begin();}
    static void cancelBeforeDispatch(){GATE.cancelledBeforeDispatch();}
    static boolean requestStop(){return GATE.stop();}
    private volatile long generation;
    private MediaProjection projection; private VirtualDisplay display; private ImageReader reader;
    private Handler main; private HandlerThread worker; private boolean receiverRegistered; private volatile boolean finishing;
    private long lastFrame; private volatile RemoteViewer viewer; private static volatile boolean remoteConnected;
    static boolean isRemoteConnected(){return remoteConnected;}
    private static volatile boolean remoteRequested;
    static boolean isRemoteRequested(){return remoteRequested;}
    private final Runnable expiry=new Runnable(){public void run(){endSession();}};
    private final Runnable monitor=new Runnable(){public void run(){if(!running)return;NotificationManager nm=getSystemService(NotificationManager.class);KeyguardManager km=getSystemService(KeyguardManager.class);if(!notificationsEnabled(nm)||km.isDeviceLocked()||(viewer!=null&&viewer.expired())){endSession();return;}main.postDelayed(this,2000);}};
    private final BroadcastReceiver screenOff=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){if(Intent.ACTION_SCREEN_OFF.equals(i.getAction()))endSession();}};
    private final MediaProjection.Callback callback=new MediaProjection.Callback(){@Override public void onStop(){endSession();}};
    static boolean isRunning(){return state()!=SessionGate.State.IDLE;}
    static Bitmap copyPreview(){return state()==SessionGate.State.ACTIVE?FRAMES.copyActive(COPY_FRAME):null;}
    static void createChannel(Context context){NotificationManager n=context.getSystemService(NotificationManager.class);if(n.getNotificationChannel(CHANNEL)==null){NotificationChannel c=new NotificationChannel(CHANNEL,"Sessão de tela ativa",NotificationManager.IMPORTANCE_LOW);c.setDescription("Indicador persistente e botão de encerramento do compartilhamento.");c.setShowBadge(false);n.createNotificationChannel(c);}}
    static boolean notificationsEnabled(NotificationManager n){NotificationChannel c=n.getNotificationChannel(CHANNEL);return n.areNotificationsEnabled()&&c!=null&&c.getImportance()!=NotificationManager.IMPORTANCE_NONE;}
    @Override public void onCreate(){super.onCreate();main=new Handler(Looper.getMainLooper());createChannel(this);}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||ACTION_STOP.equals(intent.getAction())){endSession();return START_NOT_STICKY;}
        if(!ACTION_START.equals(intent.getAction())||running||finishing){return START_NOT_STICKY;}
        if(state()!=SessionGate.State.STARTING||!CameraSafety.clear()){endSession();return START_NOT_STICKY;}
        Intent data=intent.getParcelableExtra(EXTRA_DATA);int result=intent.getIntExtra(EXTRA_CODE,Activity.RESULT_CANCELED);
        if(result!=Activity.RESULT_OK||data==null||!notificationsEnabled(getSystemService(NotificationManager.class))||getSystemService(KeyguardManager.class).isDeviceLocked()){endSession();return START_NOT_STICKY;}
        try{
            String ip=intent.getStringExtra(EXTRA_IP);
            remoteConnected=false;
            if(ip!=null){viewer=new RemoteViewer(ip,intent.getStringExtra(EXTRA_PIN),intent.getStringExtra(EXTRA_TOKEN));remoteRequested=true;}
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);else startForeground(NOTIFICATION_ID,notification());
            MediaProjectionManager pm=getSystemService(MediaProjectionManager.class);projection=pm.getMediaProjection(result,data);if(projection==null){endSession();return START_NOT_STICKY;}
            projection.registerCallback(callback,main);
            DisplayMetrics m=getResources().getDisplayMetrics();int w=Math.max(1,m.widthPixels),h=Math.max(1,m.heightPixels);float ratio=Math.min(1f,720f/Math.max(w,h));w=Math.max(2,Math.round(w*ratio));h=Math.max(2,Math.round(h*ratio));
            worker=new HandlerThread("local-preview");worker.start();Handler handler=new Handler(worker.getLooper());
            generation=FRAMES.begin();
            running=true;
            if(viewer!=null){final RemoteViewer connection=viewer;handler.post(new Runnable(){public void run(){try{connection.connect();main.post(new Runnable(){public void run(){if(running&&!finishing&&state()==SessionGate.State.ACTIVE)remoteConnected=true;}});}catch(Exception e){main.post(new Runnable(){public void run(){endSession();}});}}});}
            reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2);reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener(){public void onImageAvailable(ImageReader source){onFrame(source);}},handler);
            display=projection.createVirtualDisplay("Dot Connect local",w,h,m.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,main);
            if(display==null){endSession();return START_NOT_STICKY;}
            IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);if(Build.VERSION.SDK_INT>=33)registerReceiver(screenOff,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(screenOff,filter);receiverRegistered=true;
            if(!GATE.activate()){endSession();return START_NOT_STICKY;}
            main.postDelayed(expiry,MAX_SESSION_MS);main.postDelayed(monitor,2000);
        }catch(RuntimeException ex){endSession();}
        return START_NOT_STICKY;
    }
    private Notification notification(){PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,ProjectionService.class).setAction(ACTION_STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);return new Notification.Builder(this,CHANNEL).setContentTitle(viewer==null?"Dot Connect • captura local":"Dot Connect • compartilhamento remoto").setContentText(viewer==null?"Nenhuma imagem enviada. Encerrar para parar.":"Visualizador pareado: "+viewer.ip+" • Encerrar para parar.").setSmallIcon(android.R.drawable.ic_menu_camera).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(open).addAction(new Notification.Action.Builder(null,"Encerrar",stop).build()).build();}
    private void onFrame(ImageReader source){
        try(Image image=source.acquireLatestImage()){
            if(image==null||!running||finishing||!FRAMES.isCurrent(generation))return;long now=SystemClock.elapsedRealtime();if(now-lastFrame<FRAME_INTERVAL_MS)return;lastFrame=now;
            Image.Plane plane=image.getPlanes()[0];ByteBuffer buffer=plane.getBuffer();int width=image.getWidth(),height=image.getHeight();int rowStride=plane.getRowStride(),pixelStride=plane.getPixelStride();
            if(pixelStride!=4||rowStride<width*4)return;
            ByteBuffer contiguous=ByteBuffer.allocateDirect(width*height*4);byte[] row=new byte[width*4];
            for(int y=0;y<height;y++){int start=y*rowStride;if(start+row.length>buffer.limit())return;buffer.position(start);buffer.get(row);contiguous.put(row);}contiguous.rewind();
            Bitmap b=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);b.copyPixelsFromBuffer(contiguous);
            // The instance flag and generation-aware synchronized slot both reject a callback
            // left queued by quitSafely() from an earlier service instance.
            if(finishing||!running){b.recycle();return;}
            if(!FRAMES.publish(generation,b))return;
            RemoteViewer connection=viewer;
            if(connection!=null&&remoteConnected&&running&&!finishing&&FRAMES.isCurrent(generation)){
                Bitmap frame=FRAMES.copy(generation,COPY_FRAME);
                if(frame!=null){try{
                    if(!finishing&&running&&FRAMES.isCurrent(generation))connection.send(frame);
                }catch(Exception e){main.post(new Runnable(){public void run(){endSession();}});}
                finally{frame.recycle();}}
            }
        }catch(RuntimeException ignored){/* An invalid or damaged frame is never persisted or transmitted. */}
    }
    private void endSession(){if(finishing)return;finishing=true;GATE.stop();cleanup();stopSelf();}
    private boolean cleanup(){
        running=false;FRAMES.end(generation);remoteConnected=false;remoteRequested=false;
        boolean complete=true;
        RemoteViewer c=viewer;if(c!=null){if(c.close())viewer=null;else complete=false;}
        if(main!=null){main.removeCallbacks(expiry);main.removeCallbacks(monitor);}
        if(receiverRegistered){try{unregisterReceiver(screenOff);receiverRegistered=false;}catch(IllegalArgumentException ignored){receiverRegistered=false;}}
        if(display!=null){try{display.release();display=null;}catch(RuntimeException e){complete=false;}}
        if(reader!=null){try{reader.setOnImageAvailableListener(null,null);reader.close();reader=null;}catch(RuntimeException e){complete=false;}}
        if(worker!=null){worker.quitSafely();worker=null;}
        if(projection!=null){try{projection.unregisterCallback(callback);projection.stop();projection=null;}catch(RuntimeException e){complete=false;}}
        if(complete)stopForeground(STOP_FOREGROUND_REMOVE);
        return complete;
    }
    @Override public void onDestroy(){finishing=true;GATE.stop();boolean complete=cleanup();super.onDestroy();GATE.completed(complete);}
    @Override public void onTaskRemoved(Intent root){endSession();super.onTaskRemoved(root);}
    @Override public IBinder onBind(Intent i){return null;}
}
