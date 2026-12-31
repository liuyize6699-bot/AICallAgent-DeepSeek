package com.aicallagent.app.control;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.aicallagent.app.model.AutoReplyFlow.Stage.*;

public class AnswerProgressTest {
    private final AnswerProgress p=new AnswerProgress(1,true);
    @Test public void assistAndTextAreSeparateAndNeitherProvesDelivery(){
        assertTrue(p.summary().contains("未确认接通"));
        p.observe(WAIT_ASSIST,true,false,false);
        assertTrue(p.reason().contains("通话助手"));
        p.observe(WAIT_TEXT,true,false,false);
        assertTrue(p.reason().contains("选项"));
        p.observe(WAIT_TEXT_ACTIVE,true,false,false);
        assertTrue(p.reason().contains("未确认进入"));
        assertTrue(p.incomplete());
    }
    @Test public void greetingAloneOrRecoveryNeverCountsAsAnAnswer(){
        p.observe(WAIT_REMOTE,true,true,false);p.submitted(true,false);
        assertTrue(p.summary().contains("只播了问候"));
        assertTrue(p.summary().contains("未收到对方转写"));
        p.observe(WAIT_LLM,true,true,true);p.submitted(false,true);
        assertTrue(p.incomplete());assertEquals(0,p.replies);
        assertTrue(p.reason().contains("重说提示"));
    }
    @Test public void interruptedAfterGenerationIsNotPlayed(){
        p.observe(WAIT_LLM,true,true,true);
        p.pending=true;
        assertTrue(p.reason().contains("未确认播完"));assertEquals(0,p.replies);
        p.submitted(false,false);assertFalse(p.incomplete());assertEquals(1,p.replies);
        p.pending=true;assertTrue(p.incomplete());assertTrue(p.summary().contains("已播完 1"));
        assertTrue(p.summary().contains("未确认播完"));
    }
    @Test public void commitmentMeansDifferentThingsForSystemAndOwnVoice(){
        AnswerProgress system=new AnswerProgress(3,false);
        system.observe(WAIT_REMOTE,true,true,true);
        system.submitted(false,false);assertTrue(system.summary().contains("已提交"));
        assertFalse(system.summary().contains("播完"));
    }
    @Test public void slowMenuIsFlaggedWhileCallIsStillConnected(){
        p.observe(WAIT_TEXT,true,false,false);assertFalse(p.waitingTooLong(10));
        assertFalse(p.waitingTooLong(5009));assertTrue(p.waitingTooLong(5010));
        p.observe(WAIT_REMOTE,true,true,false);assertFalse(p.waitingTooLong(7000));
    }
    @Test public void noOtherStageClaimsStandby(){
        for(var s:values()){
            assertEquals(s==WAIT_INCOMING,AnswerProgress.live(s,false,true,0,false).contains("已待命"));
            assertFalse(AnswerProgress.live(s,true,true,0,false).contains("已待命"));
        }
        assertTrue(AnswerProgress.live(WAIT_REMOTE,true,true,1,false).contains("已播完"));
        assertFalse(AnswerProgress.live(WAIT_REMOTE,true,true,0,true).contains("已播完"));
    }
    @Test public void technicalErrorsNeverRevealArbitraryContent(){
        assertFalse(AnswerProgress.issue("private").contains("private"));
        assertTrue(AnswerProgress.issue("VOICE_DISCONNECTED").contains("断开"));
        assertTrue(AnswerProgress.issue("BALANCE").contains("余额"));
    }
}
