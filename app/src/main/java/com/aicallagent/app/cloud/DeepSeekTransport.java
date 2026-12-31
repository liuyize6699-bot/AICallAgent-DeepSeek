package com.aicallagent.app.cloud;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URL;
import javax.net.ssl.SSLException;
import org.json.JSONException;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import com.aicallagent.app.model.CallConversation;
import java.util.List;

/** Fixed official HTTPS endpoint; no redirects, raw error bodies, reasoning fallback or tool calls. */
public final class DeepSeekTransport {
    public static final String ENDPOINT = "https://api.deepseek.com/chat/completions";
    public static final class Failure extends Exception {
        public final String code;
        public Failure(String code) { super(code); this.code = code; }
    }
    /** Fixed categories only. Exception messages may contain credentials or caller data. */
    public static String failureCode(Exception failure) {
        if (failure instanceof Failure) return ((Failure) failure).code;
        // HTTP libraries may wrap a more specific socket or TLS failure.
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 8; depth++, cause = cause.getCause()) {
            if (cause instanceof UnknownHostException) return "NETWORK_DNS";
            if (cause instanceof SocketTimeoutException) return "NETWORK_TIMEOUT";
            if (cause instanceof SSLException) return "NETWORK_TLS";
            if (cause instanceof ConnectException) return "NETWORK_CONNECT";
        }
        if (failure instanceof JSONException) return "INVALID_RESPONSE";
        if (failure instanceof IOException) return "NETWORK_IO";
        if (failure instanceof IllegalArgumentException) return "INVALID_REQUEST";
        return "INTERNAL";
    }
    public static JSONObject payload(String model, String system, List<CallConversation.Message> history) throws Exception {
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "system").put("content", system));
        for (CallConversation.Message m : history) messages.put(new JSONObject().put("role", m.role).put("content", m.content));
        return new JSONObject().put("model", model).put("messages", messages).put("stream", false)
                .put("max_tokens", 256).put("thinking", new JSONObject().put("type", "disabled"));
    }
    public static String parse(String body) throws Exception {
        JSONObject result = new JSONObject(body).getJSONArray("choices").getJSONObject(0);
        if (!"stop".equals(result.optString("finish_reason"))) throw new Failure("INCOMPLETE_RESPONSE");
        JSONObject message = result.getJSONObject("message");
        if (message.has("tool_calls") && message.optJSONArray("tool_calls") != null
                && message.getJSONArray("tool_calls").length() != 0) throw new Failure("INVALID_RESPONSE");
        Object content = message.opt("content");
        if (!(content instanceof String)) throw new Failure("INVALID_RESPONSE");
        String reply = ((String) content).trim();
        if (reply.isEmpty() || reply.length() > 300 || reply.contains("<think>") || reply.contains("</think>"))
            throw new Failure("INVALID_RESPONSE");
        // Short telephone turns. Preserve complete sentences where possible.
        if (reply.codePointCount(0, reply.length()) > 100) {
            int end = reply.offsetByCodePoints(0, 100); int boundary = -1;
            for (int i = 0; i < end; i++) if ("。！？!?".indexOf(reply.charAt(i)) >= 0) boundary = i + 1;
            reply = boundary >= 20 ? reply.substring(0, boundary) : reply.substring(0, end) + "。";
        }
        return reply;
    }
    public static String call(String key, JSONObject payload, BooleanSupplier cancelled,
                              Consumer<HttpURLConnection> connection) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(ENDPOINT).openConnection(); connection.accept(conn);
        String phase="CONNECT";int[] received={0};
        try {
            conn.setInstanceFollowRedirects(false); conn.setConnectTimeout(6000); conn.setReadTimeout(12000);
            conn.setRequestMethod("POST"); conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setRequestProperty("Connection", "close");
            byte[] input = payload.toString().getBytes(StandardCharsets.UTF_8); conn.setFixedLengthStreamingMode(input.length);
            if (cancelled.getAsBoolean()) throw new Failure("CANCELLED");
            try (var out = conn.getOutputStream()) { phase="WRITE";out.write(input); }
            phase="RESPONSE";
            int status = conn.getResponseCode();
            if (status != 200) throw new Failure(status == 401 || status == 403 ? "AUTH" : status == 402 ? "BALANCE"
                    : status == 429 ? "RATE_LIMIT" : "HTTP_" + status);
            phase="READ";InputStream in=conn.getInputStream();
            try{return readResponse(in,cancelled,received);}
            finally{try{in.close();}catch(IOException ignored){}}
        } catch(IOException failure){
            android.util.Log.i("CallAccessibility","CloudTransportError phase="+phase+" type="+TransportFailure.kind(failure)+" received_bytes="+received[0]);
            throw failure;
        } finally { conn.disconnect(); connection.accept(null); }
    }
    /** A validated complete reply is sufficient; do not wait for another socket read/HTTP close. */
    public static String readResponse(InputStream in,BooleanSupplier cancelled,int[] received)throws Exception{
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();byte[] chunk=new byte[4096];int n;
        while(true){
            if(cancelled.getAsBoolean())throw new Failure("CANCELLED");
            n=in.read(chunk);if(n<0)break;
            if(buffer.size()+n>128000)throw new Failure("RESPONSE_LIMIT");
            buffer.write(chunk,0,n);received[0]=buffer.size();
            if(cancelled.getAsBoolean())throw new Failure("CANCELLED");
            String body=new String(buffer.toByteArray(),StandardCharsets.UTF_8);
            if(body.trim().endsWith("}")){
                try{return parse(body);}catch(JSONException partial){/* The outer object may still be incomplete. */}
            }
        }
        if(cancelled.getAsBoolean())throw new Failure("CANCELLED");
        return parse(new String(buffer.toByteArray(),StandardCharsets.UTF_8));
    }
    public static String withRetry(String key,JSONObject payload,BooleanSupplier cancelled,
                                   Consumer<HttpURLConnection> connection)throws Exception{
        long start=System.nanoTime();
        try{return call(key,payload,cancelled,connection);}
        catch(Exception failure){
            String code=failureCode(failure);long elapsed=(System.nanoTime()-start)/1_000_000;
            if(cancelled.getAsBoolean()||!TransportFailure.retryFast(code,elapsed))throw failure;
            android.util.Log.i("CallAccessibility","CloudRetry code="+code);
            Thread.sleep(150);
            if(cancelled.getAsBoolean())throw new Failure("CANCELLED");
            return call(key,payload,cancelled,connection);
        }
    }
}
