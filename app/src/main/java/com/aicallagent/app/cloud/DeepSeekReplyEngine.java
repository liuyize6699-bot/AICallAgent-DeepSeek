package com.aicallagent.app.cloud;

import com.aicallagent.app.AssistantConfig;
import com.aicallagent.app.local.ReplyEngine;
import com.aicallagent.app.local.ReplyRequest;
import java.net.HttpURLConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Per-session snapshot. Cancellation disconnects the socket and discards stale results. */
public final class DeepSeekReplyEngine implements ReplyEngine {
    // One spare worker lets a corrected turn proceed while a cancelled socket drains.
    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final AssistantConfig config;
    private final boolean test;
    private volatile boolean released, busy;
    private volatile long epoch;
    private volatile HttpURLConnection connection;
    public DeepSeekReplyEngine(AssistantConfig config, boolean test) { this.config = config; this.test = test; }
    public boolean isReady(Object owner) { return !released && (test || config.ready()); }
    public synchronized boolean generate(Object owner, ReplyRequest request, Callback callback) {
        if (busy || !isReady(owner)) return false;
        busy = true; long token = ++epoch;
        worker.execute(() -> {
            if (released || token != epoch) return;
            long begin=System.nanoTime();
            String answer = null, error = "";
            try {
                TelephoneReplyPolicy.Result local = test ? null : TelephoneReplyPolicy.local(request.history);
                if (test) answer = "您好，这是通话测试，您请讲。";
                else if (local != null) {
                    answer = local.text;
                    android.util.Log.i("CallAccessibility","LocalReply code="+local.code);
                } else {
                    answer = DeepSeekTransport.withRetry(config.key,
                        DeepSeekTransport.payload(config.model, TelephonePrompt.forCall(config.persona, config.knowledge), request.history),
                        () -> released || token != epoch, value -> setConnection(token,value));
                    TelephoneReplyPolicy.Result checked=TelephoneReplyPolicy.apply(answer,request.history);
                    answer=checked.text;
                    if(!checked.code.isEmpty())android.util.Log.i("CallAccessibility","ReplyAdjusted code="+checked.code);
                }
            } catch (Exception failure) { error = DeepSeekTransport.failureCode(failure); }
            finally { synchronized (this) { if(token==epoch)busy=false; } }
            if (!released && token == epoch) {
                android.util.Log.i("CallAccessibility","ReplyLatency ms="+((System.nanoTime()-begin)/1_000_000));
                callback.complete(answer, error);
            }
        });
        return true;
    }
    private synchronized void setConnection(long token,HttpURLConnection value){
        if(!released && token==epoch) connection=value;
        else if(value!=null)value.disconnect();
    }
    public synchronized void cancel(Object owner) {
        epoch++; busy=false; HttpURLConnection current = connection; connection = null;
        if (current != null) current.disconnect();
    }
    public synchronized void release(Object owner) { released = true; cancel(owner); worker.shutdownNow(); }
}
