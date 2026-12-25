package br.com.dotconnect;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.ByteBuffer;

/** Consent-based H.264 hardware Surface capture. No raw screen pixels in app memory. */
public final class ProjectionService extends Service {
    static final String ACTION_START="br.com.dotconnect.START", ACTION_STOP="br.com.dotconnect.STOP", EXTRA_CODE="code", EXTRA_DATA="data", EXTRA_IP="viewer_ip", EXTRA_PIN="viewer_pin", EXTRA_TOKEN="viewer_token", EXTRA_DURATION="duration_mode", EXTRA_QUALITY="quality_mode";
    private static final String CHANNEL="active_projection", TAG="DotConnectSession";
    private static final int NOTIFICATION_ID=71;
    private static final byte[] NO_PAYLOAD=new byte[0];
    private static final VideoQueue VIDEO=new VideoQueue();
    private static final VideoStats STATS=new VideoStats();
    static String streamStats(){return STATS.summary(SystemClock.elapsedRealtime());}
    private static final SessionGate GATE=new SessionGate();
    private static volatile boolean running,remoteRequested,remoteConnected;
    private static volatile ProjectionService activeService;
    private static volatile String lastStopReason="Nenhuma sessão encerrada neste processo.";
    static String lastStopReason(){return lastStopReason;}
    static SessionGate.State state(){return GATE.state();}
    static boolean prepareStart(){return CameraSafety.clear()&&GATE.begin();}
    static void cancelBeforeDispatch(){GATE.cancelledBeforeDispatch();}
    static boolean canStop(){
        ProjectionService s=activeService;
        SessionGate.State state=GATE.state();
        return s!=null&&s.foregroundStarted&&(state==SessionGate.State.STARTING||state==SessionGate.State.ACTIVE);
    }
    static boolean requestStop(){
        ProjectionService s=activeService;
        if(s==null||!s.foregroundStarted||!GATE.stop())return false;
        lastStopReason="Encerrada pelo usuário";
        if(s!=null){
            s.revokeImmediately();
            Handler h=s.main;if(h!=null)h.post(new Runnable(){public void run(){s.endSession("Encerrada pelo usuário");}});
        }
        return true;
    }
    static boolean isRunning(){return state()!=SessionGate.State.IDLE;}
    static boolean isRemoteRequested(){return remoteRequested;}
    static boolean isRemoteConnected(){return remoteConnected;}
    private volatile long generation,deadline;
    private volatile int durationMode=DurationMode.FINITE;
    private final QualityPolicy quality=new QualityPolicy();
    private volatile int captureQuality=QualityPolicy.BALANCED;
    private volatile long recentAckMs,recentQueueMs,recentSampleAt;
    private long lastQualityDrops,lastQualityCheck;
    static int selectedQuality(){ProjectionService s=activeService;return s==null?QualityPolicy.BALANCED:s.quality.preferred();}
    static String qualityLabel(){ProjectionService s=activeService;
        if(s==null||state()==SessionGate.State.IDLE)return "";
        String selected=QualityPolicy.label(s.quality.preferred()),effective=QualityPolicy.label(s.quality.effective());
        return selected+(selected.equals(effective)?"":" • automático: "+effective)+" • "+STATS.dimensions();
    }
    // Called only by the local Activity on main, not by remote data or protocol.
    static boolean requestQuality(int q){
        ProjectionService s=activeService;
        if(s==null||!QualityPolicy.valid(q)||!s.shareAllowed())return false;
        int thermal=s.thermalStatus();if(thermal>=4){s.endSession("Temperatura crítica: vídeo encerrado para proteger o aparelho");return false;}
        if(s.quality.choose(q,SystemClock.elapsedRealtime(),thermal))s.queueResize(s.requestedShape);
        return true;
    }
    private int thermalStatus(){
        if(Build.VERSION.SDK_INT<29)return -1;
        try{return getSystemService(PowerManager.class).getCurrentThermalStatus();}catch(RuntimeException ignored){return -1;}
    }
    private void monitorQuality(){
        int thermal=thermalStatus();
        if(thermal>=4){endSession("Temperatura crítica: vídeo encerrado para proteger o aparelho");return;}
        long now=SystemClock.elapsedRealtime();
        if(resizeQueued.get()||now-lastQualityCheck<QualityPolicy.SAMPLE_MS)return;
        long drops=VIDEO.dropped(generation),delta=Math.max(0,drops-lastQualityDrops);
        lastQualityDrops=drops;lastQualityCheck=now;
        boolean fresh=recentSampleAt>0&&now-recentSampleAt<6000;
        if(quality.sample(now,thermal,fresh,delta,recentAckMs,recentQueueMs,VIDEO.size()))queueResize(requestedShape);
    }
    static String durationLabel(){ProjectionService s=activeService;return DurationMode.label(s==null?DurationMode.FINITE:s.durationMode);}
    private final ShareGuard.Permit permit=new ShareGuard.Permit(){public boolean allowed(){return shareAllowed();}};
    private volatile boolean finishing;
    private MediaProjection projection;
    private VirtualDisplay display;
    private HardwareAvc encoder;
    private Handler main, captureHandler, transportHandler;
    private HandlerThread captureWorker,transportWorker;
    private boolean receiverRegistered,displayListenerRegistered;
    // Size callbacks run on main; encoder/display changes ONLY on capture owner.
    private static final class Shape {
        final int width,height,density;
        Shape(int w,int h,int d){width=w;height=h;density=d;}
        boolean valid(){return width>0&&height>0&&width<=16384&&height<=16384&&density>0;}
        boolean same(Shape o){return o!=null&&width==o.width&&height==o.height&&density==o.density;}
    }
    private static final class Resize {final Shape shape;final long epoch;final int quality;Resize(Shape s,long e,int q){shape=s;epoch=e;quality=q;}}
    private volatile Shape captureShape,requestedShape;
    private volatile long captureEpoch;
    private final AtomicReference<Resize> pendingResize=new AtomicReference<>();
    private final AtomicBoolean resizeQueued=new AtomicBoolean();
    private final Runnable resizeTask=new Runnable(){public void run(){applyResize();}};
    private final DisplayManager.DisplayListener displayListener=new DisplayManager.DisplayListener(){
        public void onDisplayAdded(int id){} public void onDisplayRemoved(int id){}
        public void onDisplayChanged(int id){if(id==Display.DEFAULT_DISPLAY&&Build.VERSION.SDK_INT<34){try{requestShape(realShape());}catch(RuntimeException e){endSession("Falha ao atualizar tamanho da tela");}}}
    };
    private Shape realShape(){
        Display d=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if(d==null)throw new IllegalStateException("Tela indisponível");
        DisplayMetrics m=new DisplayMetrics();d.getRealMetrics(m);return new Shape(m.widthPixels,m.heightPixels,m.densityDpi);
    }
    private void requestShape(Shape shape){
        if(shape==null||!shape.valid()||finishing||activeService!=this)return;
        Shape previous=requestedShape;requestedShape=shape;
        if(state()==SessionGate.State.ACTIVE&&!shape.same(previous)&&(!shape.same(captureShape)||resizeQueued.get()))queueResize(shape);
    }
    private void queueResize(Shape shape){
        if(shape==null||!shape.valid()||!shareAllowed())return;
        long epoch=VIDEO.resetStream(generation,permit);if(epoch==0)return;
        pendingResize.set(new Resize(shape,epoch,quality.effective()));
        if(resizeQueued.compareAndSet(false,true)){
            Handler h=captureHandler;if(h==null||!h.post(resizeTask))endSession("Falha ao solicitar redimensionamento");
        }
    }
    private void applyResize(){
        try{
            Handler h=captureHandler;if(h!=null)h.removeCallbacks(drain);
            Resize resize;
            while((resize=pendingResize.getAndSet(null))!=null&&shareAllowed()){
                if(!VIDEO.current(generation,resize.epoch))continue;
                // Detach before retiring the encoder; keep the SINGLE VirtualDisplay and consent.
                display.setSurface(null);
                if(!encoder.close())throw new IllegalStateException("Encoder anterior não liberado");
                encoder=new HardwareAvc();
                if(!shareAllowed())return;
                encoder.open(resize.shape.width,resize.shape.height,resize.quality,permit);
                if(!shareAllowed())return;
                display.resize(encoder.width,encoder.height,resize.shape.density);
                display.setSurface(encoder.surface);
                // Never reuse old SPS/PPS, framing, timestamps or queued GOP after size change.
                if(codecConfig!=null){java.util.Arrays.fill(codecConfig,(byte)0);codecConfig=null;}
                framing=AvcBitstream.Framing.UNKNOWN;nalLengthSize=4;ptsOffset=lastPts<0?0:lastPts+1;basePts=-1;
                everIdr=false;lastIdr=SystemClock.elapsedRealtime();lastSyncRequest=0;lastAdapt=0;
                initialBitrate=encoder.bitrate;lastDropCount=VIDEO.dropped(generation);adaptation=true;
                captureShape=resize.shape;captureEpoch=resize.epoch;captureQuality=resize.quality;recentSampleAt=0;
                STATS.configure(encoder.name,encoder.width,encoder.height,encoder.fps,encoder.bitrate);
            }
            if(shareAllowed()&&VIDEO.current(generation,captureEpoch)&&h!=null)h.post(drain);
        }catch(Exception e){fail("Falha ao redimensionar vídeo",e);}
        catch(OutOfMemoryError e){fail("Memória insuficiente ao redimensionar vídeo",e);}
        finally{
            resizeQueued.set(false);
            if(pendingResize.get()!=null&&shareAllowed()&&resizeQueued.compareAndSet(false,true)){
                Handler h=captureHandler;if(h==null||!h.post(resizeTask))revokeFromWorker("Falha ao solicitar redimensionamento");
            }
        }
    }
    private long basePts=-1,lastPts=-1,ptsOffset,lastIdr,lastSyncRequest,lastAdapt,lastDropCount,lastSend;
    private int initialBitrate,nalLengthSize=4;
    private AvcBitstream.Framing framing=AvcBitstream.Framing.UNKNOWN;
    private byte[] codecConfig;
    private boolean adaptation=true,everIdr,videoDelivered;
    private long activatedAt;
    private final MediaCodec.BufferInfo bufferInfo=new MediaCodec.BufferInfo();
    private volatile RemoteViewer viewer;
    private final TeardownBarrier teardown=new TeardownBarrier();
    private boolean foregroundStarted,selfStopIssued,destroying,destroyed,ownsSession,foregroundRemovalFailed;
    private String stopRequestedReason;
    private final Runnable teardownWarning=new Runnable(){public void run(){
        if(!teardown.ready())warnTeardown("Encerramento ainda não confirmado. Se persistir, force a parada do Dot Connect.");
    }};

    private final Runnable startupTimeout=new Runnable(){public void run(){if(state()==SessionGate.State.STARTING)endSession("Encoder não iniciou dentro do prazo");}};
    private final Runnable expiry=new Runnable(){public void run(){endSession("Limite de 15 minutos");}};
    private final Runnable monitor=new Runnable(){public void run(){
        if(!running||finishing)return;
        if(!shareAllowed()){endSession("Sessão não autorizada: bloqueio, suspensão, notificação ou prazo");return;}
        RemoteViewer current=viewer;
        if(current!=null&&current.expired()){endSession("Visualizador deixou de responder");return;}
        monitorQuality();
        if(shareAllowed())main.postDelayed(this,2000);
    }};
    private final BroadcastReceiver screenOff=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){if(Intent.ACTION_SCREEN_OFF.equals(i.getAction()))endSession("Tela desligada");}};
    private final MediaProjection.Callback callback=new MediaProjection.Callback(){
        @Override public void onStop(){endSession("Captura revogada pelo Android");}
        // API 34 callback; no @Override because this pilot compiles against API 33.
        public void onCapturedContentResize(int width,int height){
            if(Build.VERSION.SDK_INT>=34)requestShape(new Shape(width,height,getResources().getDisplayMetrics().densityDpi));
        }
    };
    private final Runnable drain=new Runnable(){public void run(){drainEncoder();}};
    private final Runnable sendTick=new Runnable(){public void run(){
        final RemoteViewer connection=viewer;
        if(connection==null||finishing)return;
        VideoQueue.Unit unit=null;
        try{
            if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para envio");return;}
            if(!videoDelivered&&SystemClock.elapsedRealtime()-activatedAt>10000){revokeFromWorker("Nenhum IDR confirmado pelo PC");return;}
            unit=VIDEO.poll(generation,SystemClock.elapsedRealtime(),permit);
            if(unit!=null){
                if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para envio");return;}
                final long started=SystemClock.elapsedRealtime();
                final long epoch=unit.epoch;
                boolean delivered=VideoDispatch.dispatch(unit,new VideoDispatch.Clock(){public long now(){return SystemClock.elapsedRealtime();}},
                    new VideoDispatch.Sink(){public void send(int kind,long pts,byte[] payload)throws java.io.IOException{
                        connection.send(kind,pts,payload,permit);lastSend=SystemClock.elapsedRealtime();
                    }},
                    new VideoDispatch.Resync(){public void drop(){VIDEO.resync(generation,epoch,permit);}},
                    new VideoDispatch.Current(){public boolean allowed(){return shareAllowed()&&VIDEO.current(generation,epoch);}});
                if(delivered){
                    STATS.sent(unit.bytes(),started-unit.queuedAt,lastSend-started);
                    if(VIDEO.current(generation,epoch)){recentQueueMs=Math.max(0,started-unit.queuedAt);recentAckMs=Math.max(0,lastSend-started);recentSampleAt=lastSend;}
                    if(unit.key&&!videoDelivered){
                        videoDelivered=true;
                        main.post(new Runnable(){public void run(){if(shareAllowed())remoteConnected=true;}});
                    }
                }
            }else if(SystemClock.elapsedRealtime()-lastSend>=1000){
                connection.send(VideoTransport.HEARTBEAT,0,NO_PAYLOAD,permit);lastSend=SystemClock.elapsedRealtime();
            }
        }catch(java.io.EOFException e){revokeFromWorker("Conexão encerrada pelo PC ou rede");return;}
        catch(Exception e){fail("Falha no vídeo",e);return;}
        catch(OutOfMemoryError e){fail("Memória insuficiente no transporte",e);return;}
        finally{if(unit!=null)unit.dispose();}
        Handler handler=transportHandler;
        if(shareAllowed()&&handler!=null)handler.postDelayed(this,unit==null?25:0);
        else revokeFromWorker("Sessão não autorizada para envio");
    }};

    private boolean shareAllowed(){
        if(activeService!=this||state()!=SessionGate.State.ACTIVE||!running||finishing||!VIDEO.current(generation))return false;
        try{
            PowerManager power=getSystemService(PowerManager.class);
            KeyguardManager keyguard=getSystemService(KeyguardManager.class);
            boolean interactive=power.isInteractive(),unlocked=!keyguard.isDeviceLocked();
            boolean indicator=notificationsEnabled(getSystemService(NotificationManager.class));
            // Read lifecycle/generation/deadline after system calls, just before allowing the operation.
            return ShareGuard.allowed(state(),running,finishing,VIDEO.current(generation),
                interactive,unlocked,indicator,SystemClock.elapsedRealtime(),deadline);
        }catch(RuntimeException e){return false;}
    }
    private void revokeImmediately(){
        if(activeService==this)running=false;
        RemoteViewer c=viewer;if(c!=null)c.abort(); // close raw socket first, no TLS/ACK wait
        try{VIDEO.end(generation);}catch(RuntimeException e){Log.w(TAG,"Falha ao invalidar quadro: "+e.getClass().getSimpleName());} // revoke guard already denies all frames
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
            if(ip==null){endSession("Pareie o visualizador v0.4 primeiro");return START_NOT_STICKY;}
            durationMode=intent.getIntExtra(EXTRA_DURATION,DurationMode.FINITE);
            if(!DurationMode.valid(durationMode)){endSession("Duração inválida");return START_NOT_STICKY;}
            int chosenQuality=intent.getIntExtra(EXTRA_QUALITY,QualityPolicy.BALANCED);
            if(!QualityPolicy.valid(chosenQuality)){endSession("Qualidade inválida");return START_NOT_STICKY;}
            quality.choose(chosenQuality,SystemClock.elapsedRealtime(),thermalStatus());
            viewer=new RemoteViewer(ip,intent.getStringExtra(EXTRA_PIN),intent.getStringExtra(EXTRA_TOKEN),durationMode);remoteRequested=true;
            // Promote immediately, before resource/worker allocation.
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(NOTIFICATION_ID,notification());
            foregroundStarted=true;
            if(thermalStatus()>=4){endSession("Temperatura crítica: vídeo não iniciado");return START_NOT_STICKY;}
            if(!notificationsEnabled(getSystemService(NotificationManager.class))||getSystemService(KeyguardManager.class).isDeviceLocked()){endSession("Notificação ou desbloqueio indisponível");return START_NOT_STICKY;}
            MediaProjectionManager pm=getSystemService(MediaProjectionManager.class);
            projection=pm.getMediaProjection(result,data);
            if(projection==null){endSession("Captura indisponível");return START_NOT_STICKY;}
            projection.registerCallback(callback,main);
            final Shape metrics=realShape();
            if(requestedShape==null)requestedShape=metrics;
            captureWorker=new HandlerThread("avc-encoder");captureWorker.start();
            captureHandler=new Handler(captureWorker.getLooper());
            generation=VIDEO.begin(durationMode);captureEpoch=VIDEO.epoch(generation);deadline=DurationMode.deadline(SystemClock.elapsedRealtime(),durationMode);running=true;
            STATS.reset(SystemClock.elapsedRealtime());
            if(!captureHandler.post(new Runnable(){public void run(){setupEncoder(metrics);}})){endSession("Encoder não iniciou");return START_NOT_STICKY;}
            main.postDelayed(startupTimeout,10000);
        }catch(RuntimeException e){endSession("Falha no início: "+e.getClass().getSimpleName());}
        catch(OutOfMemoryError e){endSession("Memória insuficiente no início");}
        return START_NOT_STICKY;
    }
    private boolean startingAllowed(){
        if(activeService!=this||state()!=SessionGate.State.STARTING||!running||finishing||!VIDEO.current(generation)||SystemClock.elapsedRealtime()>=deadline)return false;
        try{return getSystemService(PowerManager.class).isInteractive()&&!getSystemService(KeyguardManager.class).isDeviceLocked()
            &&notificationsEnabled(getSystemService(NotificationManager.class));}catch(RuntimeException e){return false;}
    }
    private void setupEncoder(Shape metrics){
        try{
            if(!startingAllowed()){revokeFromWorker("Sessão não autorizada para criar encoder");return;}
            encoder=new HardwareAvc();
            int initialQuality=quality.effective();
            encoder.open(metrics.width,metrics.height,initialQuality,new ShareGuard.Permit(){public boolean allowed(){return startingAllowed();}});
            initialBitrate=encoder.bitrate;
            if(!startingAllowed()){revokeFromWorker("Sessão não autorizada antes do display");return;}
            display=projection.createVirtualDisplay("Dot Connect AVC",encoder.width,encoder.height,metrics.density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,encoder.surface,null,main);
            if(display==null){revokeFromWorker("Display de vídeo indisponível");return;}
            captureShape=metrics;captureQuality=initialQuality;
            STATS.configure(encoder.name,encoder.width,encoder.height,encoder.fps,encoder.bitrate);
            main.post(new Runnable(){public void run(){activateVideo();}});
        }catch(Exception e){fail("Falha no encoder hardware",e);}
        catch(OutOfMemoryError e){fail("Memória insuficiente no encoder",e);}
    }
    private void activateVideo(){
        main.removeCallbacks(startupTimeout);
        if(!startingAllowed()){endSession("Sessão não autorizada para ativar vídeo");return;}
        try{
            IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if(Build.VERSION.SDK_INT>=33)registerReceiver(screenOff,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(screenOff,filter);
            receiverRegistered=true;
            if(Build.VERSION.SDK_INT<34){
                getSystemService(DisplayManager.class).registerDisplayListener(displayListener,main);displayListenerRegistered=true;
                requestedShape=realShape();
            }
            if(!GATE.activate()){endSession("Estado de sessão inválido");return;}
            lastIdr=SystemClock.elapsedRealtime();activatedAt=lastIdr;
            if(!shareAllowed()){endSession("Sessão não autorizada para captura");return;}
            if(requestedShape!=null&&(!requestedShape.same(captureShape)||quality.effective()!=captureQuality))queueResize(requestedShape);
            else if(!captureHandler.post(drain)){endSession("Encoder não iniciou drenagem");return;}
            startTransport(viewer);
            if(durationMode==DurationMode.FINITE)main.postDelayed(expiry,Math.max(0,deadline-SystemClock.elapsedRealtime()));
            main.postDelayed(monitor,2000);
        }catch(RuntimeException e){endSession("Falha ao ativar vídeo: "+e.getClass().getSimpleName());}
    }
    private void updateConfig(byte[] bytes){
        AvcBitstream.Config parsed=AvcBitstream.parseConfig(bytes);
        if(parsed.framing==AvcBitstream.Framing.LENGTH_PREFIXED){
            if(framing!=AvcBitstream.Framing.UNKNOWN&&framing!=parsed.framing)throw new IllegalArgumentException("Framing AVC mudou");
            framing=parsed.framing;nalLengthSize=parsed.lengthSize;
        }
        byte[] merged=AvcBitstream.mergeConfig(codecConfig,parsed.bytes);
        if(codecConfig!=null)java.util.Arrays.fill(codecConfig,(byte)0);
        codecConfig=merged;java.util.Arrays.fill(parsed.bytes,(byte)0);
        if(AvcBitstream.completeConfig(codecConfig)&&shareAllowed())VIDEO.config(generation,captureEpoch,codecConfig,permit);
    }
    private void readFormat(MediaFormat format){
        for(String name:new String[]{"csd-0","csd-1","csd-2"}){
            if(!format.containsKey(name))continue;
            ByteBuffer buffer=format.getByteBuffer(name);if(buffer==null)continue;
            ByteBuffer copy=buffer.duplicate();if(copy.remaining()>AvcBitstream.MAX_CONFIG)throw new IllegalArgumentException("Configuração AVC grande");
            byte[] bytes=new byte[copy.remaining()];copy.get(bytes);
            if(bytes.length>0)try{updateConfig(bytes);}finally{java.util.Arrays.fill(bytes,(byte)0);}
        }
    }
    private void drainEncoder(){
        if(!VIDEO.current(generation,captureEpoch))return;
        if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para encoder");return;}
        try{
            long now=SystemClock.elapsedRealtime();
            if(now-lastSyncRequest>=500&&VIDEO.takeSyncRequest(generation,permit)){encoder.requestKey();lastSyncRequest=now;}
            if(!everIdr&&now-lastIdr>8000){revokeFromWorker("Encoder não produziu IDR inicial");return;}
            for(int count=0;count<6&&shareAllowed()&&VIDEO.current(generation,captureEpoch);count++){
                int index=encoder.codec.dequeueOutputBuffer(bufferInfo,count==0?20000:0);
                if(index==MediaCodec.INFO_TRY_AGAIN_LATER)break;
                if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){readFormat(encoder.codec.getOutputFormat());continue;}
                if(index<0)continue;
                byte[] raw=null;
                int flags=bufferInfo.flags;long pts=bufferInfo.presentationTimeUs;
                try{
                    int size=bufferInfo.size;
                    if(size<0||size>AvcBitstream.MAX_PACKET)throw new IllegalArgumentException("Acesso AVC grande");
                    if(size>0&&shareAllowed()&&VIDEO.current(generation,captureEpoch)){
                        ByteBuffer output=encoder.codec.getOutputBuffer(index);
                        if(output==null||bufferInfo.offset<0||bufferInfo.offset+(long)size>output.capacity())throw new IllegalArgumentException("Buffer AVC inválido");
                        ByteBuffer copy=output.duplicate();copy.clear();copy.position(bufferInfo.offset);copy.limit(bufferInfo.offset+size);
                        raw=new byte[size];copy.get(raw);
                    }
                }finally{encoder.codec.releaseOutputBuffer(index,false);}
                if(raw!=null)try{
                    if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para quadro AVC");return;}
                    if(!VIDEO.current(generation,captureEpoch))return;
                    if((flags&MediaCodec.BUFFER_FLAG_PARTIAL_FRAME)!=0)throw new IllegalArgumentException("Encoder forneceu quadro parcial");
                    if((flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)updateConfig(raw);
                    else processAccessUnit(raw,pts);
                }finally{java.util.Arrays.fill(raw,(byte)0);}
                if((flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0){revokeFromWorker("Encoder encerrou o vídeo");return;}
            }
            adaptBitrate(now);
            STATS.dropped(VIDEO.dropped(generation));
        }catch(Exception e){fail("Falha no encoder",e);return;}
        catch(OutOfMemoryError e){fail("Memória insuficiente no encoder",e);return;}
        Handler handler=captureHandler;
        if(shareAllowed()&&handler!=null){if(VIDEO.current(generation,captureEpoch))handler.postDelayed(drain,5);}
        else revokeFromWorker("Sessão não autorizada para encoder");
    }
    private void processAccessUnit(byte[] raw,long sourcePts){
        AvcBitstream.AccessUnit normalized=AvcBitstream.normalize(raw,framing,nalLengthSize);
        framing=normalized.framing;byte[] annex=normalized.bytes;
        boolean transferred=false;
        try{
            boolean key=AvcBitstream.hasType(annex,5);
            boolean delta=AvcBitstream.hasType(annex,1);
            if(key||AvcBitstream.hasType(annex,7)||AvcBitstream.hasType(annex,8)){
                byte[] extra=AvcBitstream.selectConfig(annex);
                try{if(extra.length>0)updateConfig(extra);}finally{java.util.Arrays.fill(extra,(byte)0);}
            }
            if(!key&&!delta)return;
            if(!key&&(AvcBitstream.hasType(annex,7)||AvcBitstream.hasType(annex,8))){
                byte[] stripped=AvcBitstream.withoutConfig(annex);java.util.Arrays.fill(annex,(byte)0);annex=stripped;
            }
            if(basePts<0)basePts=sourcePts;
            long pts=ptsOffset+sourcePts-basePts;
            if(pts<0||pts>DurationMode.maxPts(durationMode))throw new IllegalArgumentException("PTS AVC inválido");
            if(lastPts>=0&&pts<=lastPts){VIDEO.resync(generation,captureEpoch,permit);return;}
            lastPts=pts;STATS.encoded();
            if(!shareAllowed()){revokeFromWorker("Sessão não autorizada para enfileirar vídeo");return;}
            boolean accepted=VIDEO.offer(generation,captureEpoch,annex,key,pts,SystemClock.elapsedRealtime(),permit);
            if(key&&accepted){everIdr=true;lastIdr=SystemClock.elapsedRealtime();}
            transferred=true; // queue takes ownership and zeroes dropped payloads
        }finally{if(!transferred)java.util.Arrays.fill(annex,(byte)0);}
    }
    private void adaptBitrate(long now){
        if(!adaptation||!shareAllowed()||now-lastAdapt<3000)return;
        lastAdapt=now;long drops=VIDEO.dropped(generation);
        int target=encoder.bitrate;
        if(drops-lastDropCount>=2)target=Math.max(350000,(encoder.bitrate*80)/100);
        else if(drops==lastDropCount&&encoder.bitrate<initialBitrate)target=Math.min(initialBitrate,encoder.bitrate+initialBitrate/10);
        lastDropCount=drops;
        if(target!=encoder.bitrate){if(encoder.adjustBitrate(target))STATS.bitrate(encoder.bitrate);else adaptation=false;}
    }
    private void startTransport(final RemoteViewer connection){
        transportWorker=new HandlerThread("screen-transport");transportWorker.start();
        transportHandler=new Handler(transportWorker.getLooper());
        transportHandler.post(new Runnable(){public void run(){
            try{
                connection.connect(permit);
                if(!shareAllowed()){revokeFromWorker("Sessão não autorizada após conexão");return;}
                sendTick.run();
            }catch(Exception e){fail("Falha de conexão",e);}
            catch(OutOfMemoryError e){fail("Memória insuficiente na conexão",e);}
        }});
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,ProjectionService.class).setAction(ACTION_STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setContentTitle(viewer==null?"Dot Connect • preparando vídeo":"Dot Connect • vídeo H.264").setContentText(viewer==null?"Pareamento necessário. Encerrar para parar.":"Visualizador pareado: "+viewer.ip+" • "+DurationMode.label(durationMode)+" • Encerrar para parar.").setSmallIcon(android.R.drawable.ic_menu_camera).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(open).addAction(new Notification.Action.Builder(null,"Encerrar",stop).build()).build();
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
        if(main!=null){main.removeCallbacks(startupTimeout);main.removeCallbacks(expiry);main.removeCallbacks(monitor);}
        pendingResize.set(null);
        if(displayListenerRegistered){try{getSystemService(DisplayManager.class).unregisterDisplayListener(displayListener);}catch(RuntimeException e){Log.w(TAG,"Falha ao remover listener");}displayListenerRegistered=false;}
        if(receiverRegistered){
            try{unregisterReceiver(screenOff);receiverRegistered=false;}
            catch(RuntimeException e){receiverRegistered=false;Log.w(TAG,"Falha ao remover indicador: "+e.getClass().getSimpleName());}
        }
        // Never stopService or close TLS/encoder on the UI thread while owners are working.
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
            // No encoder or display is created without its capture handler; failed startup has no codec in flight.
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
        boolean ok=true;
        if(display!=null){try{display.release();display=null;}catch(RuntimeException e){ok=false;}}
        if(encoder!=null){try{if(encoder.close())encoder=null;else ok=false;}catch(RuntimeException e){ok=false;}}
        if(codecConfig!=null){java.util.Arrays.fill(codecConfig,(byte)0);codecConfig=null;}
        return ok;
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
