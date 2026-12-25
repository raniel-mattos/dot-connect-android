package br.com.dotconnect;
public final class CrashSummaryTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        RuntimeException error=new RuntimeException("PRIVATE TOKEN never include");
        error.setStackTrace(new StackTraceElement[]{
            new StackTraceElement("external.Library","secretMethod","sensitive-file",5),
            new StackTraceElement("br.com.dotconnect.ProjectionService","endSession","secret-file",12),
            new StackTraceElement("br.com.dotconnect.MainActivity","stopCapture","private-file",99),
            new StackTraceElement("br.com.dotconnect.DotApplication","bad method data","private-file",100),
            new StackTraceElement("br.com.dotconnect.Fourth","discard","x",101)
        });
        String summary=CrashSummary.ownFrames(error);
        check(CrashSummary.exceptionClass(error).equals("java.lang.RuntimeException"));
        check(summary.contains("br.com.dotconnect.ProjectionService.endSession:12"));
        check(summary.contains("br.com.dotconnect.MainActivity.stopCapture:99"));
        check(summary.contains("desconhecido:100"));
        check(!summary.contains("external")&&!summary.contains("PRIVATE")&&!summary.contains("secret")&&!summary.contains("private")&&!summary.contains("Fourth"));
        System.out.println("PASS diagnostic sanitizer: class + max 3 own frames only; no message, filename or external/private data");
    }
}
