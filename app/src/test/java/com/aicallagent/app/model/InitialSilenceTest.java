package com.aicallagent.app.model;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.aicallagent.app.model.AutoReplyFlow.Action.*;
import static com.aicallagent.app.model.AutoReplyFlow.Stage.*;

public class InitialSilenceTest {
    private AutoReplyFlow listening(AutoReplyFlow.Snapshot screen,boolean enabled){
        var flow=new AutoReplyFlow();if(enabled)flow.setInitialSilenceGreeting("您好，我是 AI 电话助理。");
        flow.enable(new AutoReplyFlow.Snapshot(),0);
        var ring=new AutoReplyFlow.Snapshot();ring.allowedWindow=true;ring.incoming=true;
        assertEquals(ANSWER,flow.step(ring,1));flow.actionResult(true,2);
        screen.allowedWindow=screen.connected=screen.textCall=screen.inputReady=true;
        flow.step(screen,10);assertEquals(WAIT_REMOTE,flow.getStage());return flow;
    }
    private void speech(AutoReplyFlow.Snapshot screen){
        screen.remoteCount=1;screen.remoteText="你好，我想咨询合作";screen.remoteMessages.add(screen.remoteText);
    }
    @Test public void waitsExactlyFiveSecondsThenOffersOneShortGreetingWithoutCloudRequest(){
        var screen=new AutoReplyFlow.Snapshot();var flow=listening(screen,true);
        assertEquals(NONE,flow.step(screen,5009));assertEquals(WAIT_REMOTE,flow.getStage());
        assertEquals(NONE,flow.step(screen,5010));assertEquals(WAIT_INPUT,flow.getStage());
        assertEquals("您好，我是 AI 电话助理。",flow.getReplyText());assertTrue(flow.getConversation().isEmpty());
    }
    @Test public void callerSpeakingWithinFiveSecondsCancelsProactiveGreeting(){
        var screen=new AutoReplyFlow.Snapshot();var flow=listening(screen,true);speech(screen);
        flow.step(screen,4900);assertEquals(REQUEST_REPLY,flow.step(screen,5600));
        assertEquals(WAIT_LLM,flow.getStage());assertTrue(flow.getReplyText().isEmpty());
    }
    @Test public void partialSpeechSuppressesGreetingWhileWaitingForTranscription(){
        var screen=new AutoReplyFlow.Snapshot();var flow=listening(screen,true);screen.remoteCount=1;
        flow.step(screen,4000);assertEquals(NONE,flow.step(screen,9000));assertEquals(WAIT_REMOTE,flow.getStage());
    }
    @Test public void callerStartingBeforeGreetingInputCancelsWithoutInventingUserHistory(){
        var screen=new AutoReplyFlow.Snapshot();var flow=listening(screen,true);flow.step(screen,5010);
        speech(screen);flow.step(screen,5020);assertEquals(WAIT_REMOTE,flow.getStage());
        assertTrue(flow.getConversation().isEmpty());assertEquals(REQUEST_REPLY,flow.step(screen,5720));
        assertEquals(1,flow.getConversation().size());assertEquals("user",flow.getConversation().get(0).role);
    }
    @Test public void callerStartingAfterGreetingDraftClearsOnlyOurOwnedDraft(){
        var screen=new AutoReplyFlow.Snapshot();var flow=listening(screen,true);flow.step(screen,5010);
        screen.inputFocused=true;assertEquals(SET_REPLY,flow.step(screen,5020));flow.actionResult(true,5021);
        screen.inputEmpty=false;screen.inputMatchesReply=screen.inputMatchesOwnedDraft=true;speech(screen);
        assertEquals(CLEAR_DRAFT,flow.step(screen,5030));assertTrue(flow.canClearDraft(screen));
        flow.actionResult(true,5031);screen.inputEmpty=true;screen.inputMatchesReply=screen.inputMatchesOwnedDraft=false;
        flow.step(screen,5040);assertEquals(WAIT_REMOTE,flow.getStage());
        assertEquals(REQUEST_REPLY,flow.step(screen,5740));
    }
    @Test public void neverSendsBeforeTextInputIsReadyAndDefaultsStayPassive(){
        var screen=new AutoReplyFlow.Snapshot();var flow=listening(screen,true);screen.inputReady=false;
        flow.step(screen,20000);assertEquals(WAIT_REMOTE,flow.getStage());
        screen.inputReady=true;flow.step(screen,20001);assertEquals(WAIT_INPUT,flow.getStage());
        screen=new AutoReplyFlow.Snapshot();flow=listening(screen,false);flow.step(screen,100000);
        assertEquals(WAIT_REMOTE,flow.getStage());
    }
}
