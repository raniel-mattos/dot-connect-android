package br.com.dotconnect;

/** Duration policy is chosen once per paired session; no saved preference or automatic consent. */
final class DurationMode {
    static final int FINITE=0, UNLIMITED=1;
    static final long FINITE_MS=15L*60*1000, FINITE_MAX_PTS=901000000L, UNLIMITED_MAX_PTS=9007199254740991L;
    static boolean valid(int mode){return mode==FINITE||mode==UNLIMITED;}
    static int parse(String mode){if("0".equals(mode))return FINITE;if("1".equals(mode))return UNLIMITED;throw new IllegalArgumentException("Duração inválida");}
    static long deadline(long now,int mode){
        if(!valid(mode)||now<0||now>Long.MAX_VALUE-FINITE_MS)throw new IllegalArgumentException("Duração inválida");
        return mode==UNLIMITED?Long.MAX_VALUE:now+FINITE_MS;
    }
    static long maxPts(int mode){if(!valid(mode))throw new IllegalArgumentException("Duração inválida");return mode==UNLIMITED?UNLIMITED_MAX_PTS:FINITE_MAX_PTS;}
    static String label(int mode){return mode==UNLIMITED?"Sem limite de duração":"15 min";}
}
