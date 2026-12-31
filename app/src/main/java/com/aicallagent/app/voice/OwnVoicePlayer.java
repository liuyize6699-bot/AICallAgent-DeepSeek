package com.aicallagent.app.voice;

import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import com.aicallagent.app.AssistantConfig;
import com.aicallagent.app.cloud.TelephonePrompt;
import com.aicallagent.app.model.QuickPhrase;
import java.net.HttpURLConnection;
import java.io.OutputStream;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import rikka.shizuku.Shizuku;

public final class OwnVoicePlayer {
    public static final String RECOVERY_NOTICE=com.aicallagent.app.model.AutoReplyFlow.REPEAT;
    private static final AtomicLong JOBS=new AtomicLong(SystemClock.elapsedRealtimeNanos());
    private static volatile IBinder binder;
    private static boolean binding;
    private static long bindingAt;
    private static final ServiceConnection CONNECTION=new ServiceConnection(){
        public void onServiceConnected(ComponentName name,IBinder service){binder=service;binding=false;}
        public void onServiceDisconnected(ComponentName name){binder=null;binding=false;}
    };
    public static boolean ready(){
        try{IBinder value=binder;return value!=null&&value.isBinderAlive()&&Shizuku.pingBinder();}
        catch(RuntimeException ignored){return false;}
    }
    /** Non-audio round trip through the same Binder endpoint as PLAY. Worker only. */
    public static boolean probe(){
        IBinder service=binder;
        if(service==null||!ready())return false;
        Parcel in=Parcel.obtain(),out=Parcel.obtain();
        try{
            in.writeInterfaceToken(PhoneAudioService.DESCRIPTOR);
            if(!service.transact(PhoneAudioService.PING,in,out,0))return false;
            out.readException();return out.readInt()==1 && service==binder && ready();
        }catch(Exception ignored){return false;}
        finally{in.recycle();out.recycle();}
    }
    public static boolean connect(Context context,boolean request){
        try{
            if(!Shizuku.pingBinder())return false;
            if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){if(request)Shizuku.requestPermission(703);return false;}
            if(!ready()&&(!binding||SystemClock.elapsedRealtime()-bindingAt>10000)){
                binding=true;bindingAt=SystemClock.elapsedRealtime();
                Shizuku.bindUserService(new Shizuku.UserServiceArgs(new ComponentName(context,PhoneAudioService.class))
                        .daemon(true).processNameSuffix("ownvoice").tag("own-voice-audio").version(6).debuggable(false),CONNECTION);
            }
            return ready();
        }catch(Exception ignored){binding=false;return false;}
    }
    /** Call from a worker: only the app's own service is restored, through its existing Shizuku grant. */
    public static int restoreAccessibility(){
        IBinder service=binder;if(!ready()||service==null)return 4;
        Parcel in=Parcel.obtain(),out=Parcel.obtain();
        try{
            in.writeInterfaceToken(PhoneAudioService.DESCRIPTOR);
            if(!service.transact(PhoneAudioService.RESTORE_ACCESSIBILITY,in,out,0))return 4;
            out.readException();return out.readInt();
        }catch(Exception ignored){return 4;}
        finally{in.recycle();out.recycle();}
    }
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ExecutorService control=Executors.newSingleThreadExecutor();
    private final ExecutorService playback=Executors.newSingleThreadExecutor();
    private final AtomicLong epoch=new AtomicLong();
    private final AssistantConfig config;
    private volatile HttpURLConnection connection;
    private volatile HttpURLConnection warming;
    private final QuickVoiceClips quickClips = new QuickVoiceClips();
    private volatile boolean released;
    private volatile long lastJob;
    private volatile PipePlayback activePipe;
    private byte[] greeting,recovery;
    public interface Callback{void complete(boolean played,String code);}
    public interface DeliveryCallback{void complete(boolean played,String code,String spoken);}
    public OwnVoicePlayer(AssistantConfig config){this.config=config;}
    /** Prepare the constant greeting before arming, while the setup activity is visible. */
    public void prepare(Callback callback){
        long ticket=epoch.incrementAndGet();
        worker.execute(()->{
            boolean prepared=false;String code="";
            try{
                greeting=MiniMaxSpeech.withRetry(config,TelephonePrompt.SILENCE_GREETING,
                        ()->released||epoch.get()!=ticket,c->{connection=c;if(c!=null&&(released||epoch.get()!=ticket))c.disconnect();});
                recovery=MiniMaxSpeech.withRetry(config,RECOVERY_NOTICE,
                        ()->released||epoch.get()!=ticket,c->{connection=c;if(c!=null&&(released||epoch.get()!=ticket))c.disconnect();});
                prepared=true;
            }catch(Exception failure){code=MiniMaxSpeech.failureCode(failure);}
            if(!released&&epoch.get()==ticket){
                callback.complete(prepared,code);
                // Best effort, after arming. Never occupy the live playback or cancellation workers.
                if(prepared&&!released)new Thread(()->warmQuickClips(ticket),"prepare-quick-voice").start();
            }
        });
    }
    private void warmQuickClips(long ticket){
        // Precompute only high-frequency turns. Rare follow-ups use normal streaming.
        for(QuickPhrase phrase:new QuickPhrase[]{QuickPhrase.PICKUP, QuickPhrase.GREETING, QuickPhrase.HEARING,
                QuickPhrase.CAR_OWNER, QuickPhrase.CAR_DETAIL, QuickPhrase.CAR_SHOP, QuickPhrase.PURPOSE,
                QuickPhrase.LISTENING, QuickPhrase.DELIVERY, QuickPhrase.SHOP_AGAIN}){
            if(released||epoch.get()!=ticket)return;
            boolean ready=false;
            try{
                byte[] pcm=MiniMaxSpeech.synthesize(config,phrase.reply,()->released||epoch.get()!=ticket,
                        c->{warming=c;if(c!=null&&(released||epoch.get()!=ticket))c.disconnect();});
                if(released||epoch.get()!=ticket)return;
                ready=quickClips.put(phrase,pcm);
            }catch(Exception ignored){
                // A miss falls back to normal streaming. Don't fail or rearm the assistant.
            }finally{warming=null;}
            android.util.Log.i("CallAccessibility","QuickClip kind="+phrase.name()+" ready="+ready);
        }
    }
    public void play(String text,DeliveryCallback callback){
        long ticket=epoch.incrementAndGet();
        long recoveryJob=JOBS.addAndGet(2),job=recoveryJob-1;lastJob=recoveryJob;
        worker.execute(()->{
            if(released||epoch.get()!=ticket)return;
            long started=SystemClock.elapsedRealtime();
            boolean played=false;String code="",spoken=text;
            PipePlayback pipe=new PipePlayback(job,ticket,started);activePipe=pipe;
            try{
                if(!ready())throw new IllegalStateException();
                int result;
                byte[] local=TelephonePrompt.SILENCE_GREETING.equals(text)?greeting:
                        RECOVERY_NOTICE.equals(text)?recovery:quickClips.get(text);
                if(local!=null){
                    android.util.Log.i("CallAccessibility","VoiceLatency first_chunk_ms="+(SystemClock.elapsedRealtime()-started)
                            +" cached=true audio_ms="+local.length/32);
                    result=playClip(job,local);
                }else{
                    MiniMaxSpeech.stream(config,text,()->released||epoch.get()!=ticket,c->{
                        connection=c;if(c!=null&&(released||epoch.get()!=ticket))c.disconnect();
                    },pipe::write);
                    pipe.finish();result=pipe.await();
                    android.util.Log.i("CallAccessibility","VoiceStreamComplete audio_ms="+pipe.bytes/32);
                }
                played=result==0;if(!played)code=playbackCode(result);
            }catch(Exception failure){
                code=ready()?MiniMaxSpeech.failureCode(failure):"VOICE_SERVICE";
                pipe.abort();cancelRemote(job);pipe.awaitQuietly();
                if(released||epoch.get()!=ticket)return;
                if(recovery!=null&&ready()){
                    // A failed partial stream is stopped first. Never restart the same sentence.
                    spoken=RECOVERY_NOTICE;
                    try{int result=playClip(recoveryJob,recovery);played=result==0;if(!played)code=playbackCode(result);}
                    catch(Exception ignored){code="VOICE_RPC";}
                }
            }finally{pipe.abort();if(activePipe==pipe)activePipe=null;}
            if(!released&&epoch.get()==ticket)callback.complete(played,code,spoken);
        });
    }
    private static String playbackCode(int result){return result>=1&&result<=5?"VOICE_PLAYBACK_"+result:"VOICE_PLAYBACK";}
    private static int playClip(long job,byte[] pcm)throws Exception{
        IBinder service=binder;if(service==null)throw new IllegalStateException();
        Parcel in=Parcel.obtain(),out=Parcel.obtain();
        try{
            in.writeInterfaceToken(PhoneAudioService.DESCRIPTOR);in.writeLong(job);in.writeByteArray(pcm);
            if(!service.transact(PhoneAudioService.PLAY,in,out,0))throw new IllegalStateException();
            out.readException();return out.readInt();
        }finally{in.recycle();out.recycle();}
    }
    private static void cancelRemote(long fence){
        IBinder service=binder;if(service==null||!service.isBinderAlive())return;
        Parcel in=Parcel.obtain(),out=Parcel.obtain();
        try{in.writeInterfaceToken(PhoneAudioService.DESCRIPTOR);in.writeLong(fence);service.transact(PhoneAudioService.CANCEL,in,out,0);out.readException();}
        catch(Exception ignored){}finally{in.recycle();out.recycle();}
    }
    private final class PipePlayback{
        private final long job,ticket,started;
        private volatile ParcelFileDescriptor writer;
        private OutputStream output;
        private Future<Integer> result;
        private int bytes;
        PipePlayback(long job,long ticket,long started){this.job=job;this.ticket=ticket;this.started=started;}
        void write(byte[] chunk)throws Exception{
            if(released||epoch.get()!=ticket)throw new IllegalStateException("CANCELLED");
            if(result==null){
                ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createReliablePipe();
                writer=pipe[1];output=new ParcelFileDescriptor.AutoCloseOutputStream(writer);
                result=playback.submit(()->{
                    Parcel in=Parcel.obtain(),out=Parcel.obtain();
                    try(ParcelFileDescriptor reader=pipe[0]){
                        IBinder service=binder;if(service==null)throw new IllegalStateException();
                        in.writeInterfaceToken(PhoneAudioService.DESCRIPTOR);in.writeLong(job);
                        in.writeTypedObject(reader,0);
                        if(!service.transact(PhoneAudioService.STREAM,in,out,0))throw new IllegalStateException();
                        out.readException();return out.readInt();
                    }finally{in.recycle();out.recycle();}
                });
                android.util.Log.i("CallAccessibility","VoiceLatency first_chunk_ms="+(SystemClock.elapsedRealtime()-started)+" cached=false");
            }
            if(released||epoch.get()!=ticket){abort();throw new IllegalStateException("CANCELLED");}
            output.write(chunk);bytes+=chunk.length;
        }
        void finish()throws Exception{if(output==null)throw new IllegalArgumentException("VOICE_FORMAT");output.close();writer=null;}
        int await()throws Exception{
            if(result==null)throw new IllegalArgumentException("VOICE_FORMAT");
            long deadline=SystemClock.elapsedRealtime()+50000;
            while(!released&&epoch.get()==ticket&&SystemClock.elapsedRealtime()<deadline){
                try{return result.get(100,TimeUnit.MILLISECONDS);}catch(TimeoutException ignored){}
            }
            abort();throw new IllegalStateException("CANCELLED");
        }
        void abort(){ParcelFileDescriptor fd=writer;writer=null;if(fd!=null)try{fd.closeWithError("STREAM_ABORTED");}catch(Exception ignored){}}
        void awaitQuietly(){if(result!=null)try{result.get(3,TimeUnit.SECONDS);}catch(Exception ignored){}}
    }
    public void cancel(){
        epoch.incrementAndGet();long fence=lastJob;HttpURLConnection conn=connection;if(conn!=null)conn.disconnect();
        PipePlayback pipe=activePipe;if(pipe!=null)pipe.abort();
        if(!control.isShutdown())control.execute(()->cancelRemote(fence));
    }
    public void release(){
        released=true;quickClips.release();
        HttpURLConnection c=warming;if(c!=null)c.disconnect();
        cancel();worker.shutdownNow();control.shutdown();playback.shutdownNow();
    }
}
