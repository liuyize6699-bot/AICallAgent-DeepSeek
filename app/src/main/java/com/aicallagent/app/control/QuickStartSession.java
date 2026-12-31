package com.aicallagent.app.control;

import java.util.EnumSet;

/** One explicit button press owns one cancellable setup attempt; no persistent opt-in. */
public final class QuickStartSession {
    public enum Step { OFF, PHONE_PERMISSION, CALL_BUSY, CONFIG, VOICE_CONFIG, ROLE, SHIZUKU,
        VOICE_PERMISSION, VOICE_CHANNEL, ACCESSIBILITY, READY }
    public static final class Requirements {
        public boolean phonePermission, contactsPermission, callIdle, configReady, ownVoice,
                voiceConfigured, roleHeld, shizukuRunning, voicePermission, voiceConnected, accessibilityConnected;
    }
    private volatile long token;
    private volatile boolean requested;
    private final EnumSet<Step> issued=EnumSet.noneOf(Step.class);
    public long begin(){if(!requested){requested=true;token++;issued.clear();}return token;}
    public void cancel(){requested=false;token++;issued.clear();}
    public boolean requested(){return requested;}
    public long token(){return token;}
    public boolean accepts(long value){return requested&&token==value;}
    public boolean claim(Step step){return requested&&issued.add(step);}
    public boolean issued(Step step){return issued.contains(step);}
    public Step next(Requirements r){
        if(!requested)return Step.OFF;
        if(!r.phonePermission||!r.contactsPermission)return Step.PHONE_PERMISSION;
        if(!r.callIdle)return Step.CALL_BUSY;
        if(!r.configReady)return Step.CONFIG;
        if(r.ownVoice&&!r.voiceConfigured)return Step.VOICE_CONFIG;
        if(!r.roleHeld)return Step.ROLE;
        if(r.ownVoice){
            if(!r.shizukuRunning)return Step.SHIZUKU;
            if(!r.voicePermission)return Step.VOICE_PERMISSION;
            if(!r.voiceConnected)return Step.VOICE_CHANNEL;
        }
        if(!r.accessibilityConnected)return Step.ACCESSIBILITY;
        return Step.READY;
    }
}
