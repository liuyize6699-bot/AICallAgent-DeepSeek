package com.aicallagent.app.voice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/** Bounded MiniMax SSE decoder. Status 2 audio is the aggregate, never another fragment. */
public final class VoiceStream {
    private static final int MAX_EVENT=VoicePcm.MAX_BYTES*2+16384,MAX_WIRE=MAX_EVENT*2+65536;
    public interface Sink { void accept(byte[] pcm)throws Exception; }
    private VoiceStream(){}
    public static int read(InputStream input,BooleanSupplier cancelled,Sink sink)throws Exception{
        Reader reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8));
        StringBuilder line=new StringBuilder(),event=new StringBuilder();int wire=0,total=0;
        while(true){
            if(cancelled.getAsBoolean())throw new IllegalStateException("CANCELLED");
            int ch=reader.read();
            if(ch<0){
                if(line.length()>0)append(line.toString(),event);
                if(event.length()>0){int n=event(event.toString(),total,sink);if(n<0)return total;}
                throw new EOFException();
            }
            if(++wire>MAX_WIRE)throw new IllegalArgumentException("VOICE_SIZE");
            if(ch=='\n'){
                String value=line.toString();line.setLength(0);
                if(value.endsWith("\r"))value=value.substring(0,value.length()-1);
                if(value.isEmpty()){
                    if(event.length()>0){int n=event(event.toString(),total,sink);if(n<0)return total;total+=n;event.setLength(0);}
                }else append(value,event);
            }else{
                if(line.length()>=MAX_EVENT)throw new IllegalArgumentException("VOICE_SIZE");
                line.append((char)ch);
            }
        }
    }
    private static void append(String line,StringBuilder event){
        if(line.startsWith("data:")){
            if(event.length()+line.length()>MAX_EVENT)throw new IllegalArgumentException("VOICE_SIZE");
            if(event.length()>0)event.append('\n');event.append(line.substring(5).trim());
        }else if(line.startsWith("{")){ // Some HTTP 200 errors are JSON, not SSE.
            if(event.length()!=0)throw new IllegalArgumentException("VOICE_FORMAT");
            event.append(line);
        }
    }
    private static int event(String value,int total,Sink sink)throws Exception{
        if("[DONE]".equals(value))throw new IllegalArgumentException("VOICE_FORMAT");
        JSONObject root=new JSONObject(value);
        int code=root.getJSONObject("base_resp").getInt("status_code");
        if(code!=0)throw new IllegalArgumentException(code>0&&code<10000?"VOICE_API_"+code:"VOICE_API");
        JSONObject data=root.getJSONObject("data");int status=data.getInt("status");
        JSONObject info=root.optJSONObject("extra_info");
        if(info!=null)validateFormat(info);
        if(status==2){
            if(info==null||total<1600||info.has("audio_size")&&info.getLong("audio_size")!=total)
                throw new IllegalArgumentException("VOICE_FORMAT");
            // Even if the server ignores exclude_aggregated_audio, do not replay the full clip.
            return -1;
        }
        if(status!=1)throw new IllegalArgumentException("VOICE_FORMAT");
        String hex=data.optString("audio","");if(hex.isEmpty())return 0;
        byte[] bytes=VoicePcm.decode(hex,0,VoicePcm.MAX_BYTES-total);
        sink.accept(bytes);return bytes.length;
    }
    private static void validateFormat(JSONObject info)throws Exception{
        if(info.getInt("audio_sample_rate")!=16000||info.optInt("audio_channel",1)!=1
                ||!"pcm".equals(info.getString("audio_format")))throw new IllegalArgumentException("VOICE_FORMAT");
    }
}
