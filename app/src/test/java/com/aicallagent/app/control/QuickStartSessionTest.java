package com.aicallagent.app.control;

import org.junit.Test;
import static org.junit.Assert.*;
import com.aicallagent.app.control.QuickStartSession.Step;

public class QuickStartSessionTest {
    private QuickStartSession.Requirements ready(){
        var r=new QuickStartSession.Requirements();
        r.phonePermission=r.contactsPermission=r.callIdle=r.configReady=r.ownVoice=r.voiceConfigured=true;
        r.roleHeld=r.shizukuRunning=r.voicePermission=r.voiceConnected=r.accessibilityConnected=true;return r;
    }
    @Test public void openingTheAppAloneNeverRequestsActivation(){
        var session=new QuickStartSession();assertEquals(Step.OFF,session.next(ready()));assertFalse(session.claim(Step.READY));
    }
    @Test public void aConfiguredPhoneCanGoStraightToPreparation(){
        var session=new QuickStartSession();session.begin();assertEquals(Step.READY,session.next(ready()));
        assertTrue(session.claim(Step.READY));assertFalse(session.claim(Step.READY));
    }
    @Test public void setupResumesAsTheOwnerCompletesEachGate(){
        var session=new QuickStartSession();session.begin();var r=ready();
        r.phonePermission=false;r.roleHeld=false;r.shizukuRunning=false;r.voicePermission=false;r.voiceConnected=false;r.accessibilityConnected=false;
        assertEquals(Step.PHONE_PERMISSION,session.next(r));r.phonePermission=true;
        assertEquals(Step.ROLE,session.next(r));r.roleHeld=true;
        assertEquals(Step.SHIZUKU,session.next(r));r.shizukuRunning=true;
        assertEquals(Step.VOICE_PERMISSION,session.next(r));r.voicePermission=true;
        assertEquals(Step.VOICE_CHANNEL,session.next(r));r.voiceConnected=true;
        assertEquals(Step.ACCESSIBILITY,session.next(r));r.accessibilityConnected=true;
        assertEquals(Step.READY,session.next(r));
    }
    @Test public void aCallInProgressPreventsConfigurationAndArming(){
        var session=new QuickStartSession();session.begin();var r=ready();r.callIdle=false;r.configReady=false;
        assertEquals(Step.CALL_BUSY,session.next(r));
    }
    @Test public void configuredCredentialsAreRequiredBeforeLaunchingDependencies(){
        var session=new QuickStartSession();session.begin();var r=ready();r.configReady=false;r.shizukuRunning=false;
        assertEquals(Step.CONFIG,session.next(r));r.configReady=true;r.voiceConfigured=false;
        assertEquals(Step.VOICE_CONFIG,session.next(r));
    }
    @Test public void explicitSamsungVoiceSelectionDoesNotRequireShizuku(){
        var session=new QuickStartSession();session.begin();var r=ready();
        r.ownVoice=false;r.shizukuRunning=false;r.voiceConfigured=false;r.voiceConnected=false;r.voicePermission=false;
        assertEquals(Step.READY,session.next(r));r.accessibilityConnected=false;assertEquals(Step.ACCESSIBILITY,session.next(r));
    }
    @Test public void stopInvalidatesLateSetupCallbacksAndPreventsArming(){
        var session=new QuickStartSession();long token=session.begin();assertTrue(session.accepts(token));
        session.claim(Step.ACCESSIBILITY);session.cancel();
        assertFalse(session.accepts(token));assertFalse(session.claim(Step.READY));assertEquals(Step.OFF,session.next(ready()));
    }
    @Test public void duplicatePressIsIdempotentButExplicitRetryCreatesANewAttempt(){
        var session=new QuickStartSession();long first=session.begin();assertTrue(session.claim(Step.ROLE));
        assertEquals(first,session.begin());assertFalse(session.claim(Step.ROLE));
        session.cancel();long second=session.begin();assertNotEquals(first,second);assertFalse(session.accepts(first));
        assertTrue(session.claim(Step.ROLE));assertTrue(session.accepts(second));
    }
}
