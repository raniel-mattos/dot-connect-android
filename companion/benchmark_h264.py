"""CPU-only synthetic benchmark; no real screen or files, not a hardware latency measurement."""
from fractions import Fraction
from time import perf_counter,process_time
from statistics import median,quantiles
from h264_decoder import _load_av,Decoder,split_nals,CONFIG,KEY,DELTA
import resource

def main(n=120):
    av=_load_av()
    width,height=400,720
    enc=av.CodecContext.create("libx264","w")
    enc.width=width;enc.height=height;enc.pix_fmt="yuv420p"
    enc.time_base=Fraction(1,20);enc.framerate=Fraction(20,1)
    enc.options={"preset":"ultrafast","tune":"zerolatency","profile":"baseline","x264-params":"keyint=20:min-keyint=20:scenecut=0:repeat-headers=1"}
    enc.open()
    d=Decoder(av); decode_ms=[];sizes=[];frames=0; decode_cpu=0.0
    rss0=resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    elapsed=perf_counter()
    for i in range(n):
        frame=av.VideoFrame(width,height,"yuv420p"); frame.pts=i
        # Synthetic scrolling grid, text-like high-frequency strokes and gradient.
        y=frame.planes[0]; raw=bytearray(y.buffer_size)
        for row in range(height):
            for col in range(width):
                line=((row+i*5)%43 in (0,1,2)) or (col%27 in (0,1))
                raw[row*y.line_size+col]=24 if line else 96+((row//24+col//32+i//6)%6)*20
        y.update(raw)
        for plane in frame.planes[1:]:plane.update(bytes([128])*plane.buffer_size)
        for packet in enc.encode(frame):
            data=bytes(packet);sizes.append(len(data))
            start=perf_counter(); cpu=process_time()
            if packet.is_keyframe:
                cfg=b"".join(b"\0\0\0\1"+x for x in split_nals(data) if x[0]&31 in (7,8))
                d.process(CONFIG,0,cfg)
            ppm=d.process(KEY if packet.is_keyframe else DELTA,i*50000,data)
            decode_ms.append((perf_counter()-start)*1000);decode_cpu+=process_time()-cpu
            if ppm:frames+=1
    elapsed=perf_counter()-elapsed
    rss1=resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    print("SYNTHETIC_CPU_ONLY", "resolution",f"{width}x{height}","frames",frames,
          "median_decode_ppm_ms",round(median(decode_ms),3),
          "p95_decode_ppm_ms",round(quantiles(decode_ms,n=20)[18],3),
          "decode_cpu_seconds",round(decode_cpu,3),"max_packet_bytes",max(sizes),
          "total_mbps_at_20fps",round(sum(sizes)*8/(n/20)/1e6,3),
          "peak_rss_delta_kib",rss1-rss0,"elapsed_generation_and_encode_seconds",round(elapsed,3))
    assert frames==n
if __name__=="__main__":main()
