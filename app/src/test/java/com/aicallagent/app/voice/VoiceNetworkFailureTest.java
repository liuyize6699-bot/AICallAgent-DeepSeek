package com.aicallagent.app.voice;

import java.io.IOException;
import java.net.*;
import javax.net.ssl.SSLException;
import org.junit.Test;
import static org.junit.Assert.*;

public class VoiceNetworkFailureTest {
    @Test public void retriesOnlyBoundedTransientCategories(){
        for(String value:new String[]{"VOICE_NETWORK_IO_RESPONSE","VOICE_NETWORK_DNS_CONNECT","VOICE_HTTP_503","VOICE_API_1002"})assertTrue(MiniMaxSpeech.retryable(value));
        for(String value:new String[]{"VOICE_NETWORK_TLS_CONNECT","VOICE_API_1008","VOICE_API_1004","VOICE_KEY_TYPE","VOICE_FORMAT","VOICE_SIZE","private"})assertFalse(MiniMaxSpeech.retryable(value));
    }
    @Test public void classifiesNetworkCauseWithoutExceptionContent(){
        assertEquals("VOICE_NETWORK_DNS",MiniMaxSpeech.failureCode(new UnknownHostException("private")));
        assertEquals("VOICE_NETWORK_TLS",MiniMaxSpeech.failureCode(new IOException("private",new SSLException("secret"))));
        assertEquals("VOICE_NETWORK_TIMEOUT",MiniMaxSpeech.failureCode(new SocketTimeoutException("private")));
        assertEquals("VOICE_NETWORK_IO",MiniMaxSpeech.failureCode(new IOException("private")));
    }
    @Test public void preservesOnlyGeneratedApiCodes(){
        assertEquals("VOICE_API_1008",MiniMaxSpeech.failureCode(new IllegalArgumentException("VOICE_API_1008")));
        assertEquals("VOICE_GENERATION",MiniMaxSpeech.failureCode(new IllegalArgumentException("private payload")));
        assertEquals("VOICE_KEY_TYPE",MiniMaxSpeech.failureCode(new IllegalArgumentException("VOICE_KEY_TYPE")));
    }
    @Test public void distinguishesSubscriptionKeysFromOrdinaryAndLegacyKeys(){
        assertFalse(VoiceKeyPolicy.usable("sk-cp-synthetic"));assertFalse(VoiceKeyPolicy.usable(" sk-cp-synthetic "));
        assertTrue(VoiceKeyPolicy.usable("sk-api-synthetic"));assertTrue(VoiceKeyPolicy.usable("legacy-synthetic"));
        assertFalse(VoiceKeyPolicy.usable(null));assertFalse(VoiceKeyPolicy.usable(" "));
    }
}
