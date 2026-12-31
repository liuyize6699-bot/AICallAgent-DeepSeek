package com.aicallagent.app.control;

import org.junit.Test;
import static org.junit.Assert.*;
import com.aicallagent.app.control.AutoRecoveryPolicy.Action;

public class AutoRecoveryPolicyTest {
    private AutoRecoveryPolicy.Inputs ready(){
        var r=new AutoRecoveryPolicy.Inputs();r.wanted=r.voiceRequired=r.voiceReady=r.setupReady=
                r.unlocked=r.callIdle=r.shizukuRunning=r.retryDue=true;return r;
    }
    @Test public void explicitOffSurvivesDependencyRecovery(){
        var r=ready();r.wanted=false;assertEquals(Action.OFF,AutoRecoveryPolicy.next(r));
        r.shizukuRunning=false;r.voiceReady=false;assertEquals(Action.OFF,AutoRecoveryPolicy.next(r));
        r.shizukuRunning=true;r.voiceReady=true;assertEquals(Action.OFF,AutoRecoveryPolicy.next(r));
    }
    @Test public void lostVoiceStopsAnArmedOrPreparingController(){
        var r=ready();r.active=true;r.voiceReady=false;assertEquals(Action.PAUSE,AutoRecoveryPolicy.next(r));
        r.active=false;r.preparing=true;assertEquals(Action.PAUSE,AutoRecoveryPolicy.next(r));
    }
    @Test public void recoveryWaitsForShizukuThenConnectsAndArms(){
        var r=ready();r.shizukuRunning=false;r.voiceReady=false;assertEquals(Action.WAIT_SHIZUKU,AutoRecoveryPolicy.next(r));
        r.shizukuRunning=true;assertEquals(Action.CONNECT_VOICE,AutoRecoveryPolicy.next(r));
        r.voiceReady=true;assertEquals(Action.ARM,AutoRecoveryPolicy.next(r));
        r.preparing=true;assertEquals(Action.PREPARING,AutoRecoveryPolicy.next(r));
        r.preparing=false;r.active=true;assertEquals(Action.RUNNING,AutoRecoveryPolicy.next(r));
    }
    @Test public void neverRearmDuringCallOrBeforeUnlock(){
        var r=ready();r.callIdle=false;assertEquals(Action.WAIT_CALL,AutoRecoveryPolicy.next(r));
        r.callIdle=true;r.unlocked=false;assertEquals(Action.WAIT_UNLOCK,AutoRecoveryPolicy.next(r));
    }
    @Test public void missingSetupAndBackoffCannotArm(){
        var r=ready();r.setupReady=false;assertEquals(Action.WAIT_SETUP,AutoRecoveryPolicy.next(r));
        r.setupReady=true;r.retryDue=false;assertEquals(Action.WAIT_RETRY,AutoRecoveryPolicy.next(r));
    }
    @Test public void singleTestDoesNotTurnOnDailyRecovery(){
        var r=ready();r.test=true;r.wanted=false;assertEquals(Action.TEST,AutoRecoveryPolicy.next(r));
    }
}
