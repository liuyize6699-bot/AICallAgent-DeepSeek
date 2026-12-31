package com.aicallagent.app.model;
import static org.junit.Assert.*;
import org.junit.Test;
import static com.aicallagent.app.model.AutoReplyFlow.Stage.*;
import static com.aicallagent.app.model.AutoReplyFlow.Action.*;
public class MenuRetryTest {
    private final AutoReplyFlow f=new AutoReplyFlow();
    private final AutoReplyFlow.Snapshot s=new AutoReplyFlow.Snapshot();
    public MenuRetryTest(){
        f.setExternalVoice(true);s.allowedWindow=true;
        f.enable(s,0);s.incoming=true;assertEquals(ANSWER,f.step(s,0));f.actionResult(true,1);
        s.incoming=false;s.connected=s.assistReady=true;
        assertEquals(OPEN_ASSIST,f.step(s,10));
    }
    @Test public void onlyOneRetryPerControlWhenGestureHasNoEffect(){
        f.actionResult(true,100);
        assertEquals(NONE,f.step(s,1899));assertEquals(OPEN_ASSIST,f.step(s,1900));
        f.actionResult(true,2000);assertEquals(NONE,f.step(s,3900));
        s.textOptionReady=true;assertEquals(OPEN_TEXT,f.step(s,4000));f.actionResult(true,4100);
        assertEquals(NONE,f.step(s,5899));assertEquals(OPEN_TEXT,f.step(s,5900));f.actionResult(true,6000);
        assertEquals(NONE,f.step(s,8500));assertEquals(2,f.menuRetries());
        s.textCall=s.inputReady=true;f.step(s,8600);assertEquals(WAIT_REMOTE,f.getStage());
    }
    @Test public void noRetryDuringPendingLostWindowOrHangup(){
        assertEquals(NONE,f.step(s,2000));f.actionResult(true,2100);s.allowedWindow=false;
        assertEquals(NONE,f.step(s,4200));s.allowedWindow=true;s.connected=false;
        assertEquals(NONE,f.step(s,4500));s.connected=true;s.ended=true;
        assertEquals(NONE,f.step(s,4700));assertEquals(WAIT_INCOMING,f.getStage());
        assertEquals(0,f.menuRetries());
    }
    @Test public void cancelledOnceThenActOnlyIfControlIsStillPresent(){
        f.actionResult(false,20);s.assistReady=false;assertEquals(NONE,f.step(s,900));
        s.assistReady=true;assertEquals(OPEN_ASSIST,f.step(s,1000));f.actionResult(false,1100);
        assertEquals(FAILED,f.getStage());assertEquals(NONE,f.step(s,4000));
    }
    @Test public void alreadyInTextCallDoesNotPressAgain(){
        f.actionResult(true,100);s.textOptionReady=true;
        assertEquals(OPEN_TEXT,f.step(s,1900));f.actionResult(true,2100);
        s.textCall=s.inputReady=true;
        assertEquals(NONE,f.step(s,4000));assertEquals(WAIT_REMOTE,f.getStage());assertEquals(0,f.menuRetries());
    }
}
