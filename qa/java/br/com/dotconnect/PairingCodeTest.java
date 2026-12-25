package br.com.dotconnect;
import java.io.*;
import java.util.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

public final class PairingCodeTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    static String repeat(String s){StringBuilder b=new StringBuilder();for(int i=0;i<64;i++)b.append(s);return b.toString();}
    static void reject(String s){try{PairingCode.parse(s);throw new AssertionError("accepted malformed QR");}catch(IllegalArgumentException expected){}}
    public static void main(String[] args)throws Exception{
        String pin=repeat("a"),token=repeat("b"),prefix="dotconnect:3:0:";
        PairingCode code=PairingCode.parse(prefix+"192.168.1.236:"+pin+":"+token);
        check(code.ip.equals("192.168.1.236")&&code.pin.equals(pin)&&code.token.equals(token)&&code.mode==DurationMode.FINITE);
        check(PairingCode.manual("10.0.0.1",repeat("A"),token).pin.equals(pin));
        for(String ip:new String[]{"8.8.8.8","127.0.0.1","example.com","192.168.001.2","172.32.1.1","192.168.1.256","192.168.1.2%20","192.168.1.2/path","::1"})reject(prefix+ip+":"+pin+":"+token);
        reject("https://"+prefix+"192.168.1.1:"+pin+":"+token);reject(prefix+"192.168.1.1:"+pin+":"+token+":extra");
        reject(prefix+"192.168.1.1:"+pin+":"+repeat("B"));reject(prefix+"192.168.1.1:"+pin.substring(1)+":"+token);
        reject("dotconnect:1:192.168.1.1:"+pin+":"+token);reject("dotconnect:2:192.168.1.1:"+pin+":"+token);reject(null);
        check(PairingCode.parse("dotconnect:3:1:192.168.1.1:"+pin+":"+token).mode==DurationMode.UNLIMITED);
        reject("dotconnect:3:2:192.168.1.1:"+pin+":"+token);reject("dotconnect:3:01:192.168.1.1:"+pin+":"+token);reject("dotconnect:3:192.168.1.1:"+pin+":"+token);
        ScanGate gate=new ScanGate();check(!gate.eligible(true));gate.resume();check(!gate.eligible(true));gate.surfaceReady();check(!gate.eligible(false));check(gate.eligible(true));
        gate.pause();check(!gate.eligible(true));gate.resume();check(gate.eligible(true));gate.surfaceGone();check(!gate.eligible(true));gate.surfaceReady();gate.finish();check(!gate.eligible(true));
        check(CameraSafety.clear());check(CameraSafety.acquire());check(!CameraSafety.clear());check(!CameraSafety.acquire());
        CameraSafety.cleanup(false);check(!CameraSafety.clear());check(!CameraSafety.acquire()); // release failure blocks scanner and sharing
        CameraSafety.cleanup(true);check(CameraSafety.clear());check(CameraSafety.acquire());CameraSafety.cleanup(true);check(CameraSafety.clear());
        // Read a real QR matrix produced by the independently packaged Python qrcode library.
        BufferedReader reader=new BufferedReader(new InputStreamReader(System.in));
        ArrayList<String> rows=new ArrayList<String>();String line;
        while((line=reader.readLine())!=null)rows.add(line);
        int n=rows.size(),scale=6;check(n>21&&n<180);int[] pixels=new int[n*n*scale*scale];
        for(int y=0;y<n;y++){check(rows.get(y).length()==n);for(int x=0;x<n;x++){
            int value=rows.get(y).charAt(x)=='1'?0xff000000:0xffffffff;
            for(int dy=0;dy<scale;dy++)for(int dx=0;dx<scale;dx++)pixels[(y*scale+dy)*(n*scale)+x*scale+dx]=value;
        }}
        Result result=new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(n*scale,n*scale,pixels))));
        PairingCode decoded=PairingCode.parse(result.getText());
        check(decoded.ip.equals(code.ip)&&decoded.pin.equals(pin)&&decoded.token.equals(token)&&decoded.mode==(args.length>0?DurationMode.parse(args[0]):DurationMode.FINITE));
        System.out.println("PASS strict pairing parser, scan lifecycle gate, actual Python QR to ZXing roundtrip");
    }
}
