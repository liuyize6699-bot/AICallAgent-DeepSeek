package com.aicallagent.app.cloud;
import org.junit.Test;
import java.util.List;
import com.aicallagent.app.model.CallConversation;
import static org.junit.Assert.*;

public class DeepSeekTransportTest {
    @Test public void transportFailuresKeepOnlyFixedDiagnosticCodes() {
        String secret="private key and private caller content";
        assertEquals("NETWORK_DNS",DeepSeekTransport.failureCode(new java.net.UnknownHostException(secret)));
        assertEquals("NETWORK_TIMEOUT",DeepSeekTransport.failureCode(new java.net.SocketTimeoutException(secret)));
        assertEquals("NETWORK_CONNECT",DeepSeekTransport.failureCode(new java.net.ConnectException(secret)));
        assertEquals("NETWORK_TLS",DeepSeekTransport.failureCode(new javax.net.ssl.SSLException(secret)));
        assertEquals("NETWORK_IO",DeepSeekTransport.failureCode(new java.io.IOException(secret)));
        assertEquals("INVALID_RESPONSE",DeepSeekTransport.failureCode(new org.json.JSONException(secret)));
        assertEquals("INVALID_REQUEST",DeepSeekTransport.failureCode(new IllegalArgumentException(secret)));
        assertEquals("INTERNAL",DeepSeekTransport.failureCode(new IllegalStateException(secret)));
        assertEquals("AUTH",DeepSeekTransport.failureCode(new DeepSeekTransport.Failure("AUTH")));
    }
    @Test public void wrappedTlsFailureIsNotTreatedAsTransientIo() {
        assertEquals("NETWORK_TLS",DeepSeekTransport.failureCode(new java.io.IOException("private",new javax.net.ssl.SSLException("private"))));
    }
    @Test public void reasoningIsNeverReadAsSpeech() throws Exception {
        assertThrows(DeepSeekTransport.Failure.class, () -> DeepSeekTransport.parse(
                "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":null,\"reasoning_content\":\"private reasoning\"}}]}"));
        assertEquals("你好",DeepSeekTransport.parse("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"你好\",\"reasoning_content\":\"private reasoning\"}}]}"));
    }
    @Test public void partialOrToolResultsAreNotSpoken() {
        assertThrows(Exception.class,()->DeepSeekTransport.parse("{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"半句话\"}}]}"));
        assertThrows(Exception.class,()->DeepSeekTransport.parse("{\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"content\":\"已转账\"}}]}"));
        assertThrows(Exception.class,()->DeepSeekTransport.parse("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"<think>秘密</think>\"}}]}"));
    }
    @Test public void cloudRequestDisablesThinkingAndHasNoActions() throws Exception {
        var payload=DeepSeekTransport.payload("deepseek-flash","固定人设",List.of(new CallConversation.Message("user","你好")));
        assertEquals("disabled",payload.getJSONObject("thinking").getString("type"));
        assertFalse(payload.has("tools")); assertFalse(payload.getBoolean("stream"));
        assertEquals(2,payload.getJSONArray("messages").length());
        assertEquals("system",payload.getJSONArray("messages").getJSONObject(0).getString("role"));
    }
    @Test public void assistantRequestsDoNotContainWordGameInstructions() {
        var request=com.aicallagent.app.local.ReplyRequest.forAssistant(List.of(new CallConversation.Message("user","有个合作想了解")));
        assertTrue(request.turnInstruction.isEmpty());assertFalse(request.system.contains("Word"));
    }
}
