package br.com.dotconnect;

/** Sanitized diagnostic summary only: no exception message, causes, external frames or content. */
final class CrashSummary {
    static String safeName(String value){
        if(value==null||value.length()>160||!value.matches("[A-Za-z0-9_.$<>]+"))return "desconhecido";
        return value;
    }
    static String exceptionClass(Throwable error){return safeName(error.getClass().getName());}
    static String ownFrames(Throwable error){
        StringBuilder result=new StringBuilder();
        int count=0;
        for(StackTraceElement frame:error.getStackTrace()){
            if(!frame.getClassName().startsWith("br.com.dotconnect."))continue;
            if(count++>=3)break;
            if(result.length()>0)result.append("\n");
            result.append(safeName(frame.getClassName())).append(".").append(safeName(frame.getMethodName()));
            if(frame.getLineNumber()>0)result.append(":").append(frame.getLineNumber());
        }
        return result.toString();
    }
}
