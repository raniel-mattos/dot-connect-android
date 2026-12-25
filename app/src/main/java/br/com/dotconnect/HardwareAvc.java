package br.com.dotconnect;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.view.Surface;

/** Select only an AVC hardware Surface encoder confirmed by platform CodecInfo (API 29+). */
final class HardwareAvc {
    static final String MIME="video/avc";
    MediaCodec codec;
    Surface surface;
    boolean started;
    String name;
    int width,height,fps,bitrate,minBitrate;
    void open(int screenWidth,int screenHeight,int quality,ShareGuard.Permit permit)throws Exception{
        if(Build.VERSION.SDK_INT<29)throw new IllegalStateException("Identificação de encoder hardware exige Android 10+");
        MediaCodecInfo[] infos=new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        for(MediaCodecInfo info:infos){
            if(!info.isEncoder()||!info.isHardwareAccelerated()||info.isSoftwareOnly()||info.isAlias())continue;
            boolean avc=false;for(String type:info.getSupportedTypes())if(MIME.equalsIgnoreCase(type))avc=true;
            if(!avc)continue;
            MediaCodecInfo.CodecCapabilities caps;
            try{caps=info.getCapabilitiesForType(MIME);}catch(RuntimeException e){continue;}
            boolean input=false;int baseline=0;
            for(int color:caps.colorFormats)if(color==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)input=true;
            for(MediaCodecInfo.CodecProfileLevel level:caps.profileLevels){if(level.profile==MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)baseline=level.profile;else if(baseline==0&&level.profile==MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline)baseline=level.profile;}
            if(!input||baseline==0)continue;
            MediaCodecInfo.VideoCapabilities video=caps.getVideoCapabilities();
            if(video==null)continue;
            // Select hardware-capable tier or a lower supported fallback; no CPU resize.
            for(int max:new int[]{1080,960,720,640,540,480}){
                if(max>QualityPolicy.maxSide(quality))continue;
                float ratio=Math.min(1f,max/(float)Math.max(screenWidth,screenHeight));
                int w=(Math.max(video.getWidthAlignment(),Math.round(screenWidth*ratio))/video.getWidthAlignment())*video.getWidthAlignment();
                int h=(Math.max(video.getHeightAlignment(),Math.round(screenHeight*ratio))/video.getHeightAlignment())*video.getHeightAlignment();
                for(int rate:new int[]{15,12,10}){
                    if(!permit.allowed())throw new IllegalStateException("Sessão encerrada");
                    try{if(!video.areSizeAndRateSupported(w,h,rate))continue;}catch(RuntimeException e){continue;}
                    if(video.getBitrateRange().getLower()>QualityPolicy.bitrateCap(max))continue;
                    int target=Math.min(QualityPolicy.bitrateCap(max),Math.max(400000,(int)(w*(long)h*rate*0.40)));
                    target=video.getBitrateRange().clamp(target);
                    try{
                        MediaFormat format=MediaFormat.createVideoFormat(MIME,w,h);
                        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                        format.setInteger(MediaFormat.KEY_BIT_RATE,target);
                        format.setInteger(MediaFormat.KEY_FRAME_RATE,rate);
                        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
                        format.setInteger(MediaFormat.KEY_PROFILE,baseline);
                        format.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
                        format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER,rate);
                        MediaCodecInfo.EncoderCapabilities encoder=caps.getEncoderCapabilities();
                        if(encoder!=null&&encoder.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR))
                            format.setInteger(MediaFormat.KEY_BITRATE_MODE,MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
                        codec=MediaCodec.createByCodecName(info.getName());
                        codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                        surface=codec.createInputSurface();codec.start();started=true;
                        if(!permit.allowed())throw new IllegalStateException("Sessão encerrada");
                        name=info.getName();width=w;height=h;fps=rate;bitrate=target;minBitrate=video.getBitrateRange().getLower();return;
                    }catch(Exception e){
                        if(!close())throw new IllegalStateException("Encoder anterior não liberado",e);
                        if(!permit.allowed())throw new IllegalStateException("Sessão encerrada");
                    }
                }
            }
        }
        throw new IllegalStateException("Nenhum encoder AVC hardware Surface compatível");
    }
    boolean requestKey(){
        try{Bundle b=new Bundle();b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);codec.setParameters(b);return true;}
        catch(RuntimeException e){return false;}
    }
    boolean adjustBitrate(int value){
        value=Math.max(value,minBitrate);if(value==bitrate)return true;
        try{Bundle b=new Bundle();b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE,value);codec.setParameters(b);bitrate=value;return true;}
        catch(RuntimeException e){return false;}
    }
    boolean close(){
        boolean ok=true;
        if(codec!=null){
            if(started){try{codec.stop();started=false;}catch(RuntimeException ignored){/* release below is authoritative */}}
            try{codec.release();codec=null;started=false;}catch(RuntimeException e){ok=false;}
        }
        if(surface!=null){try{surface.release();surface=null;}catch(RuntimeException e){ok=false;}}
        return ok;
    }
}
