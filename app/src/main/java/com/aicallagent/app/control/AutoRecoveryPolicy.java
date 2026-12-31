package com.aicallagent.app.control;

/** Separates the user's persistent switch from the currently safe-to-answer state. */
public final class AutoRecoveryPolicy {
    public enum Action { OFF, TEST, RUNNING, PREPARING, PAUSE, WAIT_SETUP, WAIT_UNLOCK,
        WAIT_CALL, WAIT_SHIZUKU, CONNECT_VOICE, WAIT_RETRY, ARM }
    public static final class Inputs {
        public boolean wanted, test, active, preparing, voiceRequired, voiceReady,
                setupReady, unlocked, callIdle, shizukuRunning, retryDue;
    }
    private AutoRecoveryPolicy(){}
    public static Action next(Inputs r){
        if((r.active||r.preparing)&&r.voiceRequired&&!r.voiceReady)return Action.PAUSE;
        if(r.test)return Action.TEST;
        if(!r.wanted)return Action.OFF;
        if(r.active)return Action.RUNNING;
        if(r.preparing)return Action.PREPARING;
        if(!r.setupReady)return Action.WAIT_SETUP;
        if(!r.unlocked)return Action.WAIT_UNLOCK;
        if(!r.callIdle)return Action.WAIT_CALL;
        if(r.voiceRequired&&!r.voiceReady)return r.shizukuRunning?Action.CONNECT_VOICE:Action.WAIT_SHIZUKU;
        return r.retryDue?Action.ARM:Action.WAIT_RETRY;
    }
}
