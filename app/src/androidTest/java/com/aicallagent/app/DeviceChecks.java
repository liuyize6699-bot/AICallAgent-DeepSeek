package com.aicallagent.app;
import android.app.Instrumentation;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import com.aicallagent.app.cloud.TelephoneReplyPolicy;
import com.aicallagent.app.model.CallConversation.Message;
import com.aicallagent.app.model.QuickPhrase;
import java.util.List;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Isolated synthetic configuration only. Never reads or overwrites real profile/key files. */
public final class DeviceChecks extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args);start(); }
    @Override public void onStart() {
        Bundle out=new Bundle(); File dir=new File(getTargetContext().getCacheDir(),"config-check-"+UUID.randomUUID());
        try {
            if(!dir.mkdir())throw new IllegalStateException();
            String historyPrefs="reply-history-check-"+UUID.randomUUID();
            Context isolated=new ContextWrapper(getTargetContext()) {
                @Override public File getNoBackupFilesDir(){return dir;}
                @Override public Context getApplicationContext(){return this;}
                @Override public SharedPreferences getSharedPreferences(String name,int mode){return super.getSharedPreferences(historyPrefs,mode);}
            };
            AssistantConfig config=new AssistantConfig();config.key="synthetic-not-a-real-api-key";config.persona="合成测试人设12345";
            config.ttsKey="sk-api-synthetic-voice-check";config.ttsVoiceId="synthetic-voice-id";config.ttsSpeed=1.35;config.ownVoice=true;
            config.save(isolated);AssistantConfig loaded=AssistantConfig.load(isolated);
            if(!config.key.equals(loaded.key)||!config.persona.equals(loaded.persona))throw new IllegalStateException();
            if(!config.ttsKey.equals(loaded.ttsKey)||!config.ttsVoiceId.equals(loaded.ttsVoiceId)||config.ttsSpeed!=loaded.ttsSpeed||!loaded.ownVoice)throw new IllegalStateException();
            byte[] bytes=Files.readAllBytes(new File(dir,"assistant.enc").toPath());
            String raw=new String(bytes,StandardCharsets.UTF_8);
            if(raw.contains(config.key)||raw.contains(config.persona))throw new IllegalStateException();
            if(raw.contains(config.ttsKey)||raw.contains(config.ttsVoiceId))throw new IllegalStateException();
            out.putString("encryptedConfig","PASS");
            out.putString("encryptedVoiceConfig","PASS");out.putString("voiceSpeedRoundTrip","PASS");
            String sample="SYNTHETIC-REPLY-CHECK-123456";
            ReplyHistory.append(isolated,123,456,sample,false);
            ReplyHistory.append(isolated,123,457,"SYNTHETIC-SECOND",true);
            CountDownLatch read=new CountDownLatch(1);AtomicReference<ReplyHistory.Result> history=new AtomicReference<>();
            ReplyHistory.read(isolated,r->{history.set(r);read.countDown();});
            if(!read.await(10,TimeUnit.SECONDS)||history.get().readFailed||history.get().writeFailed
                    ||history.get().entries.size()!=2||!sample.equals(history.get().entries.get(0).text)
                    ||!history.get().entries.get(1).interrupted)throw new IllegalStateException("HISTORY_CHECK");
            byte[] historyBytes=Files.readAllBytes(new File(dir,"replies.enc").toPath());
            if(new String(historyBytes,StandardCharsets.UTF_8).contains(sample))throw new IllegalStateException("HISTORY_PLAINTEXT");
            CountDownLatch cleared=new CountDownLatch(1);AtomicReference<Boolean> deleted=new AtomicReference<>(false);
            ReplyHistory.clear(isolated,ok->{deleted.set(ok);cleared.countDown();});
            if(!cleared.await(10,TimeUnit.SECONDS)||!deleted.get()||new File(dir,"replies.enc").exists())throw new IllegalStateException("HISTORY_CLEAR");
            getTargetContext().deleteSharedPreferences(historyPrefs);
            out.putString("encryptedReplyHistory","PASS");out.putString("historyDelete","PASS");
            checkTelephoneReplies();
            out.putString("telephoneReplyPolicy","PASS");
            if(QuickPhrase.stableMillis("喂，您好！")!=320||QuickPhrase.stableMillis("喂，您好，我想咨询。")!=700
                    ||QuickPhrase.match("聽得到嗎？")!=QuickPhrase.HEARING)throw new IllegalStateException();
            out.putString("quickPhraseTiming","PASS");
            out.putString("deepseekKeyConfigured","NOT_TESTED");
            finish(Activity.RESULT_OK,out);
        } catch(Exception e){out.putString("encryptedConfig","FAIL");finish(Activity.RESULT_CANCELED,out);}
        finally { for(String n:new String[]{"assistant.enc","assistant.enc.bak","assistant.enc.new","replies.enc","replies.enc.bak","replies.enc.new"})new File(dir,n).delete();dir.delete(); }
    }
    private static void checkTelephoneReplies() throws Exception {
        String intro="您好，这里是 AI 自动代接服务。请问您有什么事？";
        String normal="您说一下具体要求吧。";
        var business=List.of(new Message("user","您好，我是快递员，这件需要本人签收。"));
        if(!"UNSOLICITED_INTRO".equals(TelephoneReplyPolicy.apply(intro,business).code)
                ||!normal.equals(TelephoneReplyPolicy.apply(normal,business).text))throw new IllegalStateException();
        var repeat=List.of(new Message("user","喂"),new Message("assistant","喂？"),new Message("user","你好？"));
        if(!"听得见。".equals(TelephoneReplyPolicy.apply(intro,repeat).text))throw new IllegalStateException();
        String[][] cases={{"喂，您好！","喂，你好。"},{"聽得到嗎？","听得见。"},{"喂","喂？"},{"你好","你好。"},
                {"是李明本人吗？","不是本人。"},{"你是不是AI？","我是 AI。"}};
        for(String[] example:cases){
            var history=List.of(new Message("user",example[0]));
            if(!example[1].equals(TelephoneReplyPolicy.apply(intro,history).text))throw new IllegalStateException();
        }
    }
}
