package br.com.dotconnect;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.List;

/** Explicit, local scanner. Camera buffers are decoded only in RAM, never persisted or transmitted. */
@SuppressWarnings("deprecation")
public final class ScannerActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {
    static final String EXTRA_PAYLOAD="pairing_payload";
    private static final int CAMERA_REQUEST=50;
    private Camera camera;
    private SurfaceHolder holder;
    private TextView status;
    private final ScanGate gate=new ScanGate();
    private long lastDecode;
    private int width,height;
    private final QRCodeReader decoder=new QRCodeReader();
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(ProjectionService.state()!=SessionGate.State.IDLE||!CameraSafety.clear()){setResult(RESULT_CANCELED);finish();return;}
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setBackgroundColor(Color.rgb(21,23,25));
        status=new TextView(this);status.setTextColor(Color.WHITE);status.setTextSize(18);status.setPadding(20,20,20,20);status.setText("Aponte para o QR do seu próprio PC.");layout.addView(status);
        SurfaceView view=new SurfaceView(this);holder=view.getHolder();holder.addCallback(this);layout.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        Button cancel=new Button(this);cancel.setText("Cancelar");cancel.setOnClickListener(new android.view.View.OnClickListener(){public void onClick(android.view.View v){cancelScan();}});layout.addView(cancel);setContentView(layout);
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA_REQUEST);
    }
    @Override protected void onResume(){super.onResume();gate.resume();startCamera();}
    @Override protected void onPause(){gate.pause();releaseCamera();super.onPause();}
    @Override protected void onStop(){releaseCamera();super.onStop();}
    @Override protected void onDestroy(){releaseCamera();super.onDestroy();}
    @Override public void surfaceCreated(SurfaceHolder h){gate.surfaceReady();startCamera();}
    @Override public void surfaceChanged(SurfaceHolder h,int f,int w,int height){}
    @Override public void surfaceDestroyed(SurfaceHolder h){gate.surfaceGone();releaseCamera();}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grant){
        super.onRequestPermissionsResult(r,p,grant);
        if(r!=CAMERA_REQUEST)return;
        if(grant.length==0||grant[0]!=PackageManager.PERMISSION_GRANTED){android.widget.Toast.makeText(this,"Câmera não autorizada. Use pareamento manual.",android.widget.Toast.LENGTH_LONG).show();cancelScan();return;}
        startCamera();
    }
    private void startCamera(){
        if(camera!=null||!gate.eligible(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED))return;
        if(ProjectionService.state()!=SessionGate.State.IDLE){cancelScan();return;}
        if(!CameraSafety.acquire()){status.setText("Câmera ainda não liberada. Encerre o aplicativo.");return;}
        try{
            int rear=-1,orientation=90;Camera.CameraInfo info=new Camera.CameraInfo();
            for(int i=0;i<Camera.getNumberOfCameras();i++){Camera.getCameraInfo(i,info);if(info.facing==Camera.CameraInfo.CAMERA_FACING_BACK){rear=i;orientation=info.orientation;break;}}
            if(rear<0)throw new IllegalStateException("no rear camera");
            camera=Camera.open(rear);Camera.Parameters p=camera.getParameters();
            if(!p.getSupportedPreviewFormats().contains(ImageFormat.NV21))throw new IllegalStateException("NV21 unavailable");
            p.setPreviewFormat(ImageFormat.NV21);
            List<Camera.Size> sizes=p.getSupportedPreviewSizes();Camera.Size best=null;long score=Long.MAX_VALUE;
            for(Camera.Size size:sizes){long pixels=(long)size.width*size.height;long diff=Math.abs(pixels-480000L);if(diff<score){score=diff;best=size;}}
            if(best!=null)p.setPreviewSize(best.width,best.height);
            if(p.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            camera.setParameters(p);Camera.Size actual=camera.getParameters().getPreviewSize();width=actual.width;height=actual.height;
            int rotation=getWindowManager().getDefaultDisplay().getRotation();int degrees=rotation==1?90:rotation==2?180:rotation==3?270:0;
            camera.setDisplayOrientation((orientation-degrees+360)%360);
            camera.setPreviewDisplay(holder);camera.setPreviewCallback(this);camera.startPreview();
        }catch(Exception e){
            if(camera==null)CameraSafety.cleanup(true); // Camera.open did not return a handle.
            boolean closed=releaseCamera();
            if(status!=null)status.setText(closed?"Câmera indisponível. Cancele e use pareamento manual.":"Câmera não liberada. Encerre o aplicativo.");
        }
    }
    private boolean releaseCamera(){
        Camera c=camera;
        if(c==null)return CameraSafety.clear();
        try{c.setPreviewCallback(null);}catch(RuntimeException ignored){}
        try{c.stopPreview();}catch(RuntimeException ignored){}
        try{c.release();camera=null;CameraSafety.cleanup(true);return true;}
        catch(RuntimeException e){CameraSafety.cleanup(false);return false;}
    }
    private void cancelScan(){gate.finish();releaseCamera();setResult(RESULT_CANCELED);finish();}
    @Override public void onPreviewFrame(byte[] data,Camera source){
        if(!gate.eligible(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)||camera!=source||data==null)return;
        long now=SystemClock.elapsedRealtime();if(now-lastDecode<300)return;lastDecode=now;
        if(width<1||height<1||(long)width*height>data.length)return;
        try{
            PlanarYUVLuminanceSource image=new PlanarYUVLuminanceSource(data,width,height,0,0,width,height,false);
            Result decoded=decoder.decode(new BinaryBitmap(new HybridBinarizer(image)));
            String payload=decoded.getText();PairingCode.parse(payload);
            gate.finish();
            if(!releaseCamera()){
                setResult(RESULT_CANCELED);
                android.widget.Toast.makeText(this,"Câmera não liberada. Compartilhamento bloqueado.",android.widget.Toast.LENGTH_LONG).show();
                finish();return;
            }
            setResult(RESULT_OK,new Intent().putExtra(EXTRA_PAYLOAD,payload));finish();
        }catch(NotFoundException|ChecksumException|FormatException ignored){}
        catch(IllegalArgumentException e){status.setText("QR não reconhecido. Use o QR do Dot Connect.");}
        finally{decoder.reset();}
    }
}
