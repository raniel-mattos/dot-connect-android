package br.com.dotconnect;

/** Aggregate current-session numbers only; no image, payload, IP, token or persistent telemetry. */
final class VideoStats {
    private long started,encoded,sent,bytes,ageSum,ackSum,drops;
    private String encoder="AVC hardware ainda não confirmado";
    private int width,height,fps,bitrate;
    synchronized void reset(long now){started=now;encoded=sent=bytes=ageSum=ackSum=drops=0;encoder="AVC hardware ainda não confirmado";width=height=fps=bitrate=0;}
    synchronized void configure(String codec,int w,int h,int rate,int br){encoder=codec;width=w;height=h;fps=rate;bitrate=br;}
    synchronized void encoded(){encoded++;}
    synchronized void dropped(long count){drops=count;}
    synchronized void bitrate(int br){bitrate=br;}
    synchronized void sent(long size,long age,long ack){sent++;bytes+=size;ageSum+=Math.max(0,age);ackSum+=Math.max(0,ack);}
    synchronized String dimensions(){return width>0&&height>0?width+"×"+height:"preparando";}
    synchronized String summary(long now){
        if(started==0)return "Nenhuma sessão de vídeo registrada.";
        long duration=Math.max(1,now-started);
        return encoder+" • "+width+"×"+height+" • alvo "+fps+"fps • "+bitrate/1000+" kbps"+
            "\nCodificados: "+encoded+" | enviados: "+sent+" | descartes: "+drops+
            "\nTaxa média: "+(sent*1000/duration)+" fps | "+(bytes*8/duration)+" kbps"+
            "\nFila média: "+(sent==0?0:ageSum/sent)+" ms | envio/ACK: "+(sent==0?0:ackSum/sent)+" ms"+
            "\nMétricas locais; não são a latência tela-a-tela.";
    }
}
