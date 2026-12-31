package com.aicallagent.app.model;

import com.aicallagent.app.cloud.TelephoneReplyPolicy;
import java.util.List;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.aicallagent.app.model.AutoReplyFlow.Action.*;
import static com.aicallagent.app.model.AutoReplyFlow.Stage.*;

public class ConversationalVoiceTest {
    private final AutoReplyFlow f=new AutoReplyFlow();
    private final AutoReplyFlow.Snapshot s=new AutoReplyFlow.Snapshot();
    public ConversationalVoiceTest(){
        f.setExternalVoice(true);
        s.allowedWindow=true;
        f.enable(s,0);
        s.incoming=true;
        assertEquals(ANSWER,f.step(s,0));
        f.actionResult(true,0);
        s.incoming=false; s.connected=s.textCall=s.inputReady=true;
        f.step(s,1);
    }
    private void rows(boolean identified,String... turns){
        s.remoteMessages.clear();s.remoteIdentities.clear();
        s.remoteMessages.addAll(Arrays.asList(turns));
        s.remoteCount=turns.length;s.remoteText=turns[turns.length-1];
        if(identified)for(int i=0;i<turns.length;i++)s.remoteIdentities.add("row:"+i);
    }
    private void request(long start,int millis){
        assertEquals(NONE,f.step(s,start));
        assertEquals(NONE,f.step(s,start+millis-1));
        assertEquals(REQUEST_REPLY,f.step(s,start+millis));
    }
    private void answer(String text,long at){
        f.replyResult(text,at);
        assertEquals(PLAY_VOICE,f.step(s,at+1));
        f.voiceResult(true,at+400);
        assertEquals(WAIT_REMOTE,f.getStage());
    }
    @Test public void replayDealerTimingWithoutNetworkOrRealPlate(){
        int i=0;
        String[] script={"你好。","请问是浙B000A0车主是吗？","喂，你好。","广汽本田中心店的。","广汽本田宁波中心店的。"};
        for(int start:new int[]{100,1800,7600,11500,21900}){
            rows(true,Arrays.copyOf(script,++i));
            request(start,QuickPhrase.stableMillis(s.remoteText));
            var local=TelephoneReplyPolicy.local(f.getConversation());
            assertNotNull(local);assertFalse(local.text.isBlank());
            answer(local.text,start+381);
        }
        assertEquals(10,f.getConversation().size());
        assertEquals("车子怎么了？",f.getConversation().get(3).content);
        assertEquals("哦，找我什么事啊？",f.getConversation().get(7).content);
        assertEquals(NONE,f.step(s,27000));
    }
    @Test public void aLineCheckDoesNotCancelBusinessOrProduceAnEcho(){
        rows(true,"刚才那个东西放哪儿？");request(100,480);
        rows(true,"刚才那个东西放哪儿？","喂？");
        f.step(s,800);assertEquals(WAIT_LLM,f.getStage());
        f.step(s,1400);assertEquals(WAIT_LLM,f.getStage());
        answer("等下，您指的是哪件？",1500);
        assertEquals(NONE,f.step(s,2900));
        assertEquals(NONE,f.step(s,3800));
        rows(true,"刚才那个东西放哪儿？","喂？","刚才说的那个包裹");
        request(4000,700);
        assertEquals("刚才说的那个包裹",f.getRequestText());
    }
    @Test public void growingLineCheckStillCarriesCorrection(){
        rows(false,"明天方便吗？");request(100,480);
        rows(false,"明天方便吗？","喂？");f.step(s,600);
        assertEquals(WAIT_LLM,f.getStage());
        rows(false,"明天方便吗？","喂，刚才说错了，是后天。");
        request(800,700);
        assertEquals("明天方便吗？\n喂，刚才说错了，是后天。",f.getRequestText());
        assertEquals(1,f.getConversation().size());
    }
    @Test public void sameRowCanGrowIntoBusinessAndStaleReplyCannotBeSpoken(){
        rows(true,"你好。");request(100,320);
        f.replyResult("你好。",421);
        rows(true,"你好，我是广汽本田中心店的。");
        request(425,380);
        assertEquals("你好。\n我是广汽本田中心店的。",f.getRequestText());
        assertEquals("哦，是车子有什么事吗？",TelephoneReplyPolicy.local(f.getConversation()).text);
        assertEquals(1,f.getConversation().size());
    }
    @Test public void sameRowWithoutIdsCanGrowWhileSpeakingButCannotReplay(){
        rows(false,"喂。");request(100,320);
        f.replyResult("喂？",421);
        assertEquals(PLAY_VOICE,f.step(s,422));
        rows(false,"喂，外卖到了。");f.step(s,500);
        f.voiceResult(true,1200);
        assertEquals(REQUEST_REPLY,f.step(s,1201));
        assertEquals("外卖到了。",f.getRequestText());
        answer("在哪儿取？",1210);
        rows(false,"喂，外卖到了！");
        f.step(s,2100);assertEquals(NONE,f.step(s,3100));
        assertEquals(4,f.getConversation().size());
    }
    @Test public void newRowNotLostWhenSamsungStartsProvidingPositions(){
        rows(false,"你好。");request(100,320);answer("你好。",421);
        rows(true,"你好。","是车主吗？");request(900,380);
        assertEquals("是车主吗？",f.getRequestText());
    }
    @Test public void continueAcrossMultipleOverlappingTurns(){
        rows(true,"你好。");request(100,320);f.replyResult("你好。",421);
        assertEquals(PLAY_VOICE,f.step(s,422));
        rows(true,"你好。","我是门店客服。");f.step(s,500);
        rows(true,"你好。","我是门店客服。","您的眼镜已做好了。");f.step(s,600);
        f.voiceResult(true,1290);assertEquals(NONE,f.step(s,1299));
        assertEquals(REQUEST_REPLY,f.step(s,1300));
        assertTrue(f.getRequestText().contains("眼镜"));
        answer("在哪儿取？",1310);
        rows(true,"你好。","我是门店客服。","您的眼镜已做好了。","今天来取吧。");
        request(2000,700);assertEquals("今天来取吧。",f.getRequestText());
        f.confirmCallEnded();
        assertTrue(f.getConversation().isEmpty());
    }
    @Test public void inputTransitionDefersWithoutFailingTheWholeCall(){
        s.inputReady=false;rows(false,"你好。");f.step(s,100);
        assertEquals(NONE,f.step(s,520));assertEquals(WAIT_REMOTE,f.getStage());
        s.inputReady=true;assertEquals(REQUEST_REPLY,f.step(s,530));
    }
    @Test public void fullViewportAdvancesWithoutIdsOrRepeatingOldLines(){
        rows(false,"你好。","刚才打过电话。");request(100,700);answer("嗯，听着呢。",820);
        rows(false,"刚才打过电话。","这次是售后回访。");request(1400,700);
        assertEquals("这次是售后回访。",f.getRequestText());
        answer("嗯，怎么了？",2130);
        rows(false,"你好。","刚才打过电话。");f.step(s,2600);
        assertEquals(NONE,f.step(s,3600));assertEquals(WAIT_REMOTE,f.getStage());
        rows(false,"这次是售后回访。","上次服务怎么样？");request(4000,480);
        assertEquals("上次服务怎么样？",f.getRequestText());
    }
    @Test public void stalledCloudTurnUsesOneCachedNoticeAndKeepsListening(){
        rows(true,"这周有空吗？");request(100,480);
        assertEquals(NONE,f.step(s,7579));
        assertEquals(PLAY_VOICE,f.step(s,7580));
        assertEquals(AutoReplyFlow.REPEAT,f.getReplyText());
        f.replyResult("迟到的回复",7581);
        assertEquals(AutoReplyFlow.REPEAT,f.getReplyText());
        f.voiceResult(true,8900);
        rows(true,"这周有空吗？","那下周呢？");request(9000,480);
        assertEquals("那下周呢？",f.getRequestText());assertEquals(3,f.getConversation().size());
    }
    @Test public void extraInformationWinsAtTimeout(){
        rows(true,"这周有空吗？");request(100,480);
        rows(true,"这周有空吗？","改成下周。");request(7580,700);
        assertEquals("这周有空吗？\n改成下周。",f.getRequestText());
        assertEquals(1,f.getConversation().size());
    }
}
