package com.aicallagent.app.voice;

/** This integration uses ordinary API balance, not a Token Plan subscription. */
public final class VoiceKeyPolicy {
    private VoiceKeyPolicy(){}
    public static boolean isSubscription(String value){return value!=null&&value.trim().startsWith("sk-cp-");}
    public static boolean usable(String value){return value!=null&&!value.trim().isEmpty()&&!isSubscription(value);}
}
