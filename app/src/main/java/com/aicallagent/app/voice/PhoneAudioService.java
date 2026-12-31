package com.aicallagent.app.voice;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.AttributionSource;
import android.media.*;
import android.os.*;
import android.os.Process;
import android.telephony.TelephonyManager;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;
import com.aicallagent.app.control.OwnedAccessibility;

/** Shizuku shell service. Bounded PCM plus restoration of this app's own accessibility component. */
public final class PhoneAudioService extends Binder {
    public static final String DESCRIPTOR="com.aicallagent.app.voice.PhoneAudio";
    public static final int PING=1,PLAY=2,CANCEL=3,STREAM=4,RESTORE_ACCESSIBILITY=5;
    private final Context context;
    private final int appUid;
    private final AtomicLong epoch=new AtomicLong();
    private final AtomicLong cancelledThrough=new AtomicLong();
    private volatile long activeJob,lastAccepted;
    private volatile AudioTrack active;
    public PhoneAudioService(Context base)throws Exception{
        if(Process.myUid()!=2000)throw new SecurityException("SHELL_REQUIRED");
        appUid=base.getPackageManager().getApplicationInfo("com.aicallagent.app",0).uid;
        context=new ContextWrapper(base){
            private final AttributionSource source=new AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build();
            @Override public String getPackageName(){return "com.android.shell";}
            @Override public String getOpPackageName(){return "com.android.shell";}
            @Override public AttributionSource getAttributionSource(){return source;}
            @Override public Context getApplicationContext(){return this;}
            @Override public int getDeviceId(){return 0;}
        };
        attachInterface(null,DESCRIPTOR);
    }
    @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException{
        int uid=Binder.getCallingUid();
        if(code==16777115&&(uid==2000||uid==appUid)){cancel(Long.MAX_VALUE);System.exit(0);return true;}
        if(uid!=appUid)throw new SecurityException("CALLER");
        if(code==INTERFACE_TRANSACTION){reply.writeString(DESCRIPTOR);return true;}
        data.enforceInterface(DESCRIPTOR);
        if(code==PING){reply.writeNoException();reply.writeInt(1);return true;}
        if(code==CANCEL){cancel(data.readLong());reply.writeNoException();return true;}
        if(code==RESTORE_ACCESSIBILITY){reply.writeNoException();reply.writeInt(restoreAccessibility());return true;}
        if(code==PLAY){
            long job=data.readLong();byte[] pcm=data.createByteArray();
            int result=play(job,pcm);reply.writeNoException();reply.writeInt(result);return true;
        }
        if(code==STREAM){
            long job=data.readLong();ParcelFileDescriptor input=data.readTypedObject(ParcelFileDescriptor.CREATOR);
            int result=stream(job,input);reply.writeNoException();reply.writeInt(result);return true;
        }
        return super.onTransact(code,data,reply,flags);
    }
    private int restoreAccessibility(){
        long identity=Binder.clearCallingIdentity();
        try{
            if(context.getSystemService(TelephonyManager.class).getCallState()!=TelephonyManager.CALL_STATE_IDLE)return 2;
            // Use the shell's fixed settings client so provider attribution belongs to
            // the shell rather than the app context supplied to this user service.
            String key="enabled_accessibility_services";
            String previous=secureSetting("get",key,null);
            if(OwnedAccessibility.contains(previous)){
                secureSetting("put",key,OwnedAccessibility.withoutSelf(previous));
                SystemClock.sleep(300);
            }
            // Read again after the reconnect delay, preserving any unrelated concurrent update.
            String current=secureSetting("get",key,null);
            if(context.getSystemService(TelephonyManager.class).getCallState()!=TelephonyManager.CALL_STATE_IDLE)return 2;
            secureSetting("put",key,OwnedAccessibility.withSelf(current));
            secureSetting("put","accessibility_enabled","1");
            return OwnedAccessibility.contains(secureSetting("get",key,null))?0:4;
        }catch(Exception ignored){return 4;}
        finally{Binder.restoreCallingIdentity(identity);}
    }
    /** Fixed internal arguments only; no command, key or value comes from the Binder caller. */
    private static String secureSetting(String operation,String key,String value)throws Exception{
        ProcessBuilder command=value==null?new ProcessBuilder("/system/bin/settings",operation,"secure",key)
                :new ProcessBuilder("/system/bin/settings",operation,"secure",key,value);
        java.lang.Process process=command.redirectErrorStream(true).start();
        try{
            if(!process.waitFor(3,TimeUnit.SECONDS)||process.exitValue()!=0)throw new IllegalStateException("SETTINGS");
            try(InputStream input=process.getInputStream()){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[1024];int count;
                while((count=input.read(buffer))!=-1){
                    if(bytes.size()+count>32768)throw new IllegalStateException("SETTINGS_SIZE");
                    bytes.write(buffer,0,count);
                }
                String result=new String(bytes.toByteArray(),StandardCharsets.UTF_8).trim();
                if(value!=null&&!result.isEmpty())throw new IllegalStateException("SETTINGS_RESULT");
                return "null".equals(result)?"":result;
            }
        }finally{process.destroy();}
    }
    private boolean inCall(){
        return context.getSystemService(AudioManager.class).getMode()==AudioManager.MODE_IN_CALL
                &&context.getSystemService(TelephonyManager.class).getCallState()==TelephonyManager.CALL_STATE_OFFHOOK;
    }
    private void cancel(long fence){
        cancelledThrough.accumulateAndGet(fence,Math::max);
        if(activeJob<=fence){epoch.incrementAndGet();AudioTrack track=active;if(track!=null)try{track.pause();track.flush();}catch(Exception ignored){}}
    }
    private synchronized int play(long job,byte[] pcm){
        if(job<=cancelledThrough.get()||job<=lastAccepted)return 1;
        if(pcm==null||pcm.length<1600||pcm.length>VoicePcm.MAX_BYTES||pcm.length%2!=0)return 3;
        if(!inCall())return 2;
        lastAccepted=job;activeJob=job;
        long token=epoch.incrementAndGet();AudioTrack track=null;
        try{
            track=createTrack();active=track;
            if(track==null)return 4;
            long deadline=SystemClock.elapsedRealtime()+pcm.length/32+5000;
            track.play();int written=0;
            while(written<pcm.length&&epoch.get()==token&&inCall()&&SystemClock.elapsedRealtime()<deadline){
                int count=track.write(pcm,written,Math.min(640,pcm.length-written),AudioTrack.WRITE_NON_BLOCKING);
                if(count<0)return 4;written+=count;if(count==0)SystemClock.sleep(10);
            }
            while(track.getPlaybackHeadPosition()*2L<written&&epoch.get()==token&&inCall()&&SystemClock.elapsedRealtime()<deadline)
                SystemClock.sleep(20);
            return epoch.get()!=token?1:!inCall()?2:written==pcm.length&&track.getPlaybackHeadPosition()*2L>=written?0:4;
        }catch(Exception ignored){return 4;}
        finally{cleanup(track);}
    }
    private AudioTrack createTrack()throws Exception{
        AudioTrack track=null;
        try{
            AudioFormat format=new AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
            int minimum=AudioTrack.getMinBufferSize(16000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(minimum<=0)return null;
            AudioTrack.Builder builder=new AudioTrack.Builder().setAudioFormat(format).setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setBufferSizeInBytes(Math.max(minimum,6400)).setTransferMode(AudioTrack.MODE_STREAM);
            AudioTrack.Builder.class.getMethod("setContext",Context.class).invoke(builder,context);
            track=builder.build();
            AudioDeviceInfo tx=null;
            for(AudioDeviceInfo device:context.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS))
                if(device.getType()==AudioDeviceInfo.TYPE_TELEPHONY){tx=device;break;}
            if(tx==null||!track.setPreferredDevice(tx)||track.getState()!=AudioTrack.STATE_INITIALIZED){track.release();return null;}
            return track;
        }catch(Exception failure){if(track!=null)track.release();throw failure;}
    }
    /** The producer sends PCM through a bounded OS pipe, not unbounded Binder messages. */
    private synchronized int stream(long job,ParcelFileDescriptor pipe){
        AudioTrack track=null;
        try(ParcelFileDescriptor owned=pipe){
            if(owned==null||!owned.canDetectErrors())return 3;
            if(job<=cancelledThrough.get()||job<=lastAccepted)return 1;
            if(!inCall())return 2;
            lastAccepted=job;activeJob=job;long token=epoch.incrementAndGet();
            track=createTrack();active=track;if(track==null)return 4;
            long deadline=SystemClock.elapsedRealtime()+50000;int total=0,carry=0;boolean started=false,ended=false;
            StructPollfd poll=new StructPollfd();poll.fd=owned.getFileDescriptor();poll.events=(short)(OsConstants.POLLIN|OsConstants.POLLHUP);
            InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(owned);byte[] buffer=new byte[4096];
            while(epoch.get()==token&&inCall()&&SystemClock.elapsedRealtime()<deadline){
                if(Os.poll(new StructPollfd[]{poll},100)==0)continue;
                if((poll.revents&(OsConstants.POLLERR|OsConstants.POLLNVAL))!=0)return 5;
                int n=input.read(buffer,carry,buffer.length-carry);
                if(n<0){owned.checkError();ended=true;break;}
                n+=carry;int length=n&~1;carry=n-length;int offset=0;
                if(total+length>VoicePcm.MAX_BYTES)return 3;
                if(length>0&&!started){track.play();started=true;}
                while(offset<length&&epoch.get()==token&&inCall()&&SystemClock.elapsedRealtime()<deadline){
                    int count=track.write(buffer,offset,Math.min(640,length-offset),AudioTrack.WRITE_NON_BLOCKING);
                    if(count<0)return 4;offset+=count;if(count==0)SystemClock.sleep(10);
                }
                total+=offset;if(carry!=0)buffer[0]=buffer[length];
            }
            if(epoch.get()!=token)return 1;if(!inCall())return 2;
            if(!ended||carry!=0||total<1600)return 5;
            while(track.getPlaybackHeadPosition()*2L<total&&epoch.get()==token&&inCall()&&SystemClock.elapsedRealtime()<deadline)
                SystemClock.sleep(20);
            return epoch.get()!=token?1:!inCall()?2:track.getPlaybackHeadPosition()*2L>=total?0:4;
        }catch(Exception ignored){return 5;}
        finally{cleanup(track);}
    }
    private void cleanup(AudioTrack track){
        active=null;activeJob=0;
        if(track!=null){try{track.stop();}catch(Exception ignored){}track.release();}
    }
}
