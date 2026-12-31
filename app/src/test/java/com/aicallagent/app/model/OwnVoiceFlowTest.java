package com.aicallagent.app.model;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.aicallagent.app.model.AutoReplyFlow.Action.*;
import static com.aicallagent.app.model.AutoReplyFlow.Stage.*;

public class OwnVoiceFlowTest {
    private final AutoReplyFlow flow=new AutoReplyFlow();
    private final AutoReplyFlow.Snapshot screen=new AutoReplyFlow.Snapshot();
    private long now=1000;
    private void listening(){
        flow.setExternalVoice(true);screen.allowedWindow=true;flow.enable(screen,now);
        screen.incoming=true;assertEquals(ANSWER,flow.step(screen,now));flow.actionResult(true,now);
        screen.incoming=false;screen.connected=true;screen.textCall=true;screen.inputReady=true;
        flow.step(screen,now);assertEquals(WAIT_REMOTE,flow.getStage());
    }
    private void replying(){
        listening();screen.remoteCount=1;screen.remoteText="请问听得到吗？";flow.step(screen,now);
        now+=700;assertEquals(REQUEST_REPLY,flow.step(screen,now));flow.replyResult("听得到，请说。",now);
        assertEquals(PLAY_VOICE,flow.step(screen,now));assertEquals(WAIT_VOICE,flow.getStage());
    }
    @Test public void playbackBypassesNativeTtsAndCommitsOnlyOnce(){
        replying();assertEquals(NONE,flow.step(screen,now+100));assertEquals(1,flow.getConversation().size());
        flow.voiceResult(true,now+5000);assertEquals(WAIT_REMOTE,flow.getStage());assertEquals(2,flow.getConversation().size());
        flow.voiceResult(true,now+6000);assertEquals(2,flow.getConversation().size());assertEquals("",flow.getOwnedDraft());
    }
    @Test public void speechDuringPlaybackQueuesForNextTurn(){
        replying();screen.remoteCount=2;screen.remoteText="请通知机主回电。";
        assertEquals(NONE,flow.step(screen,now+1000));
        assertEquals(NONE,flow.step(screen,now+1900));
        assertEquals(WAIT_VOICE,flow.getStage());
        flow.voiceResult(true,now+2000);
        assertEquals(REQUEST_REPLY,flow.step(screen,now+2100));
        assertEquals(NONE,flow.step(screen,now+2800));
        assertEquals("请通知机主回电。",flow.getRequestText());
    }
    @Test public void correctionDuringPlaybackRestartsOnlyTheRemainingWait(){
        replying();screen.remoteCount=2;screen.remoteText="您好。";
        flow.step(screen,now+100);
        screen.remoteText="您好，这件需要本人签收。";flow.step(screen,now+1000);
        flow.voiceResult(true,now+1400);
        assertEquals(NONE,flow.step(screen,now+1699));
        assertEquals(REQUEST_REPLY,flow.step(screen,now+1700));
        assertEquals(screen.remoteText,flow.getRequestText());
    }
    @Test public void newSpeechAfterPlaybackMustStillStabilize(){
        replying();screen.remoteCount=2;screen.remoteText="听得到吗？";
        flow.step(screen,now+100);
        flow.voiceResult(true,now+1000);
        screen.remoteText="听得到吗？能不能明天再打？";
        assertEquals(NONE,flow.step(screen,now+1001));
        assertEquals(NONE,flow.step(screen,now+1700));
        assertEquals(REQUEST_REPLY,flow.step(screen,now+1701));
        assertEquals(screen.remoteText,flow.getRequestText());
    }
    @Test public void queuedSpeechCannotStartAResponseAfterHangupOrFailure(){
        replying();screen.remoteCount=2;screen.remoteText="快递到门口了。";
        flow.step(screen,now+100);flow.voiceResult(false,now+1200);
        assertEquals(NONE,flow.step(screen,now+1201));
        assertEquals(FAILED,flow.getStage());
        flow.confirmCallEnded();assertTrue(flow.getConversation().isEmpty());
        assertEquals("",flow.getRequestText());
    }
    @Test public void hangupDiscardsLatePlaybackCompletion(){
        replying();flow.confirmCallEnded();flow.voiceResult(true,now+5000);
        assertEquals(WAIT_INCOMING,flow.getStage());assertTrue(flow.getConversation().isEmpty());
    }
    @Test public void playbackFailureDoesNotClaimDelivery(){
        replying();flow.voiceResult(false,now+2000);assertEquals(FAILED,flow.getStage());
        assertEquals(AutoReplyFlow.Failure.SEND_REJECTED,flow.getFailure());assertTrue(flow.getConversation().isEmpty());
    }
    @Test public void recoveryNoticeCommitsOnlyWhatWasActuallySpoken(){
        replying();flow.voiceResult(true,"抱歉，请再说一遍。",now+2000);
        assertEquals(WAIT_REMOTE,flow.getStage());
        assertEquals("抱歉，请再说一遍。",flow.getConversation().get(1).content);
        screen.remoteCount=2;screen.remoteText="请通知机主。";flow.step(screen,now+2500);
        assertEquals(REQUEST_REPLY,flow.step(screen,now+3200));
    }
    @Test public void timeoutAndStopCannotBeRevived(){
        replying();flow.step(screen,now+55001);flow.voiceResult(true,now+55002);assertEquals(FAILED,flow.getStage());
        flow.disable();flow.voiceResult(true,now+55003);assertEquals(OFF,flow.getStage());
    }
    @Test public void initialSilenceGreetingUsesOwnVoiceAfterFiveSeconds(){
        flow.setInitialSilenceGreeting("您好，我是 AI 电话助理。");listening();
        assertEquals(NONE,flow.step(screen,now+4999));assertEquals(WAIT_REMOTE,flow.getStage());
        flow.step(screen,now+5000);assertEquals(PLAY_VOICE,flow.step(screen,now+5001));
    }
    @Test public void completeShortGreetingHasAShorterWaitAndOnePlayback(){
        listening();screen.remoteCount=1;screen.remoteText="喂，您好！";
        assertEquals(NONE,flow.step(screen,now));
        assertEquals(NONE,flow.step(screen,now+319));
        assertEquals(REQUEST_REPLY,flow.step(screen,now+320));
        flow.replyResult(QuickPhrase.HELLO_BACK.reply,now+321);
        assertEquals(PLAY_VOICE,flow.step(screen,now+322));
        assertEquals(NONE,flow.step(screen,now+323));
        flow.voiceResult(true,now+1900);
        assertEquals(NONE,flow.step(screen,now+4000));
        assertEquals("喂，你好。",flow.getConversation().get(1).content);
    }
    @Test public void greetingGrowingIntoAQuestionKeepsTheLongerWait(){
        listening();screen.remoteCount=1;screen.remoteText="您好。";
        flow.step(screen,now);
        screen.remoteText="您好，我是客服，您方便说话吗？";
        assertEquals(NONE,flow.step(screen,now+300));
        assertEquals(NONE,flow.step(screen,now+999));
        assertEquals(REQUEST_REPLY,flow.step(screen,now+1000));
        assertEquals(screen.remoteText,flow.getRequestText());
        assertNull(QuickPhrase.match(flow.getRequestText()));
    }
    @Test public void laterQuestionCancelsPreparedGreetingBeforePlayback(){
        listening();screen.remoteCount=1;screen.remoteText="你好";
        flow.step(screen,now);
        assertEquals(NONE,flow.step(screen,now+499));
        assertEquals(REQUEST_REPLY,flow.step(screen,now+500));
        flow.replyResult(QuickPhrase.GREETING.reply,now+501);
        screen.remoteCount=2;screen.remoteText="这件快递需要本人签收。";
        assertEquals(NONE,flow.step(screen,now+510));
        assertEquals(WAIT_REMOTE,flow.getStage());
        assertEquals(REQUEST_REPLY,flow.step(screen,now+1210));
        assertEquals("你好\n这件快递需要本人签收。",flow.getRequestText());
    }
    @Test public void unfinishedAndBusinessTextKeepNormalDelay(){
        for(String text:new String[]{"你好，","喂……","你好\n你能来取件吗？","听得到吗？可以今天到店吗？","这是本人吗？","您是本人吗？"})
            assertEquals(text,700,QuickPhrase.stableMillis(text));
        assertEquals(320,QuickPhrase.stableMillis("喂，聽得到嗎？"));
        assertEquals(500,QuickPhrase.stableMillis("听得到吗"));
        assertEquals(QuickPhrase.HEARING,QuickPhrase.match("请问您听得到吗？"));
    }
}
