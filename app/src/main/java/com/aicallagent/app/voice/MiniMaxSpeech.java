package com.aicallagent.app.voice;

import com.aicallagent.app.AssistantConfig;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class MiniMaxSpeech {
    private MiniMaxSpeech(){}
    public static boolean retryable(String code){
        return code!=null&&(code.matches("VOICE_NETWORK_(DNS|CONNECT|TIMEOUT|IO)(_(CONNECT|WRITE|RESPONSE|READ))?")
                ||code.matches("VOICE_HTTP_(429|500|502|503|504)")||code.matches("VOICE_API_(1001|1002|1013)"));
    }
    public static byte[] withRetry(AssistantConfig config,String text,BooleanSupplier cancelled,
                                   Consumer<HttpURLConnection> connection)throws Exception{
        try{return synthesize(config,text,cancelled,connection);}
        catch(Exception failure){
            if(cancelled.getAsBoolean()||!retryable(failureCode(failure)))throw failure;
            android.util.Log.i("CallAccessibility","VoiceRetry code="+failureCode(failure));
            Thread.sleep(750);
            if(cancelled.getAsBoolean())throw new IllegalStateException("CANCELLED");
            return synthesize(config,text,cancelled,connection);
        }
    }
    public static final class Failure extends Exception{
        public final String code;
        public Failure(String code,Exception cause){super(code,cause);this.code=code;}
    }
    private static final class SinkFailure extends Exception{SinkFailure(Exception cause){super(cause);}}
    public static String failureCode(Exception failure){
        if(failure instanceof Failure)return ((Failure)failure).code;
        String value=failure.getMessage();
        if(value!=null&&value.matches("VOICE_(API(_[0-9]{1,4})?|FORMAT|SIZE|TEXT|HOST|HTTP(_[0-9]{3})?|KEY_TYPE)"))return value;
        String network=com.aicallagent.app.cloud.DeepSeekTransport.failureCode(failure);
        if(network.startsWith("NETWORK_"))return "VOICE_"+network;
        return "VOICE_GENERATION";
    }
    public static byte[] synthesize(AssistantConfig config,String text,BooleanSupplier cancelled,
                                    Consumer<HttpURLConnection> connection)throws Exception{
        return request(config,text,cancelled,connection,null);
    }
    /** Retry only before any audio has been handed off; a partial sentence must never be repeated. */
    public static void stream(AssistantConfig config,String text,BooleanSupplier cancelled,
                              Consumer<HttpURLConnection> connection,VoiceStream.Sink sink)throws Exception{
        long started=System.nanoTime();
        boolean[] emitted={false};
        VoiceStream.Sink guarded=bytes->{emitted[0]=true;sink.accept(bytes);};
        try{request(config,text,cancelled,connection,guarded);}
        catch(Exception failure){
            if(emitted[0]||cancelled.getAsBoolean()||!retryable(failureCode(failure))||(System.nanoTime()-started)>3_000_000_000L)throw failure;
            android.util.Log.i("CallAccessibility","VoiceRetry code="+failureCode(failure));
            Thread.sleep(300);
            if(cancelled.getAsBoolean())throw new IllegalStateException("CANCELLED");
            request(config,text,cancelled,connection,guarded);
        }
    }
    private static byte[] request(AssistantConfig config,String text,BooleanSupplier cancelled,
                                  Consumer<HttpURLConnection> connection,VoiceStream.Sink sink)throws Exception{
        if(!VoiceKeyPolicy.usable(config.ttsKey))throw new IllegalArgumentException("VOICE_KEY_TYPE");
        if(!java.util.Set.of("https://api.minimax.chat","https://api.minimax.cn","https://api.minimax.io","https://api.minimaxi.com").contains(config.ttsHost))
            throw new IllegalArgumentException("VOICE_HOST");
        JSONObject payload=new JSONObject().put("model",config.ttsModel).put("text",VoicePcm.text(text))
                .put("stream",sink!=null).put("output_format","hex")
                .put("voice_setting",new JSONObject().put("voice_id",config.ttsVoiceId).put("speed",config.ttsSpeed).put("vol",1).put("pitch",0))
                .put("audio_setting",new JSONObject().put("sample_rate",16000).put("channel",1).put("format","pcm"));
        if(sink!=null)payload.put("stream_options",new JSONObject().put("exclude_aggregated_audio",true));
        String endpoint=config.ttsHost+"/v1/t2a_v2"+(config.ttsGroupId.isEmpty()?"":"?GroupId="+URLEncoder.encode(config.ttsGroupId,"UTF-8"));
        HttpURLConnection conn=(HttpURLConnection)new URL(endpoint).openConnection();connection.accept(conn);
        String phase="CONNECT";
        try{
            conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(sink==null?6000:3500);conn.setReadTimeout(sink==null?20000:5500);
            conn.setRequestMethod("POST");conn.setDoOutput(true);
            conn.setRequestProperty("Authorization","Bearer "+config.ttsKey);conn.setRequestProperty("Content-Type","application/json");
            conn.setRequestProperty("Connection","close");
            byte[] input=payload.toString().getBytes(StandardCharsets.UTF_8);conn.setFixedLengthStreamingMode(input.length);
            if(cancelled.getAsBoolean())throw new IllegalStateException("CANCELLED");
            try(var out=conn.getOutputStream()){phase="WRITE";out.write(input);}
            phase="RESPONSE";int status=conn.getResponseCode();
            if(status!=200)throw new IllegalStateException(status>=100&&status<=599?"VOICE_HTTP_"+status:"VOICE_HTTP");
            phase="READ";
            if(sink!=null){
                var in=conn.getInputStream();try{
                    VoiceStream.read(in,cancelled,pcm->{try{sink.accept(pcm);}catch(Exception failure){throw new SinkFailure(failure);}});
                }finally{try{in.close();}catch(java.io.IOException ignored){}}
                return null;
            }
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(var in=conn.getInputStream()){
                byte[] buffer=new byte[4096];int count;
                while((count=in.read(buffer))!=-1){
                    if(cancelled.getAsBoolean())throw new IllegalStateException("CANCELLED");
                    if(bytes.size()+count>1800000)throw new IllegalArgumentException("VOICE_SIZE");
                    bytes.write(buffer,0,count);
                }
            }
            if(cancelled.getAsBoolean())throw new IllegalStateException("CANCELLED");
            return VoicePcm.parse(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
        }catch(Exception failure){
            String code=failure instanceof SinkFailure?"VOICE_PIPE":failureCode(failure);
            if(code.startsWith("VOICE_NETWORK_"))android.util.Log.i("CallAccessibility","VoiceTransportError phase="+phase
                    +" type="+com.aicallagent.app.cloud.TransportFailure.kind(failure));
            throw new Failure(code.startsWith("VOICE_NETWORK_")?code+"_"+phase:code,failure);
        }finally{conn.disconnect();connection.accept(null);}
    }
}
