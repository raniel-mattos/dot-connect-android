package br.com.dotconnect;

/** Strict offline pairing payload; not a URL to open. */
final class PairingCode {
    final String ip,pin,token;
    private PairingCode(String ip,String pin,String token){this.ip=ip;this.pin=pin;this.token=token;}
    static boolean privateIp(String ip){
        if(ip==null)return false;
        String[] p=ip.split("\\.",-1);
        if(p.length!=4)return false;
        int[] n=new int[4];
        for(int i=0;i<4;i++){if(!p[i].matches("0|[1-9][0-9]{0,2}"))return false;n[i]=Integer.parseInt(p[i]);if(n[i]>255)return false;}
        return n[0]==10||(n[0]==172&&n[1]>=16&&n[1]<=31)||(n[0]==192&&n[1]==168);
    }
    static PairingCode manual(String ip,String pin,String token){
        if(!privateIp(ip)||pin==null||token==null||!pin.matches("[0-9a-fA-F]{64}")||!token.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Pareamento inválido");
        return new PairingCode(ip,pin.toLowerCase(java.util.Locale.ROOT),token);
    }
    static PairingCode parse(String payload){
        if(payload==null||payload.length()>160)throw new IllegalArgumentException("QR inválido");
        String[] parts=payload.split(":",-1);
        if(parts.length!=5||!"dotconnect".equals(parts[0])||!"1".equals(parts[1]))
            throw new IllegalArgumentException("QR inválido");
        return manual(parts[2],parts[3],parts[4]);
    }
}
