package com.aicallagent.app.cloud;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class TransportFailureTest {
    private final String complete="{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"连接正常\"}}]}";
    @Test public void completeReplyDoesNotWaitForServerClose()throws Exception{
        byte[] body=complete.getBytes(StandardCharsets.UTF_8);
        InputStream input=new ByteArrayInputStream(body){
            @Override public synchronized int read(byte[] b,int off,int len){
                if(available()==0)throw new AssertionError("must not read after a validated complete response");
                return super.read(b,off,len);
            }
        };
        assertEquals("连接正常",DeepSeekTransport.readResponse(input,()->false,new int[1]));
    }
    @Test public void fragmentedObjectMustBeCompleteBeforeSpeech()throws Exception{
        byte[] body=complete.getBytes(StandardCharsets.UTF_8);
        InputStream input=new ByteArrayInputStream(body){
            @Override public synchronized int read(byte[] b,int off,int len){return super.read(b,off,Math.min(7,len));}
        };
        int[] received={0};assertEquals("连接正常",DeepSeekTransport.readResponse(input,()->false,received));assertEquals(body.length,received[0]);
    }
    @Test public void brokenPartialResponseIsNeverAccepted()throws Exception{
        byte[] body=complete.substring(0,complete.length()-3).getBytes(StandardCharsets.UTF_8);
        InputStream input=new InputStream(){boolean sent;
            public int read(){throw new AssertionError();}
            public int read(byte[] b,int off,int len)throws IOException{
                if(sent)throw new SocketException("private reset message");
                sent=true;System.arraycopy(body,0,b,off,body.length);return body.length;
            }
        };
        assertThrows(SocketException.class,()->DeepSeekTransport.readResponse(input,()->false,new int[1]));
    }
    @Test public void rejectsCancelledInvalidAndOversizedResponses(){
        assertThrows(Exception.class,()->DeepSeekTransport.readResponse(new ByteArrayInputStream(complete.getBytes(StandardCharsets.UTF_8)),()->true,new int[1]));
        String bad=complete.replace("\"stop\"","\"length\"");
        assertThrows(DeepSeekTransport.Failure.class,()->DeepSeekTransport.readResponse(new ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8)),()->false,new int[1]));
        assertThrows(DeepSeekTransport.Failure.class,()->DeepSeekTransport.readResponse(new ByteArrayInputStream(new byte[128001]),()->false,new int[1]));
    }
    @Test public void labelsNeverContainExceptionOrCallerText(){
        assertEquals("SOCKET_CLOSED",TransportFailure.kind(new SocketException("socket closed secret")));
        assertEquals("SOCKET_RESET",TransportFailure.kind(new IOException("private",new SocketException("connection reset"))));
        assertEquals("SOCKET_ABORT",TransportFailure.kind(new SocketException("software caused connection abort")));
        assertEquals("SOCKET_PIPE",TransportFailure.kind(new SocketException("broken pipe")));
        assertEquals("IO",TransportFailure.kind(new IOException("private caller")));
        assertEquals("TLS",TransportFailure.kind(new javax.net.ssl.SSLException("private")));
    }
    @Test public void retriesOnlyFastTransientFailuresWithinCallDeadline(){
        assertTrue(TransportFailure.retryFast("NETWORK_IO",1000));assertTrue(TransportFailure.retryFast("HTTP_503",3999));
        for(String code:new String[]{"AUTH","BALANCE","RATE_LIMIT","NETWORK_TLS","CANCELLED","INVALID_RESPONSE","INCOMPLETE_RESPONSE"})
            assertFalse(TransportFailure.retryFast(code,100));
        assertFalse(TransportFailure.retryFast("NETWORK_IO",4000));assertFalse(TransportFailure.retryFast("NETWORK_IO",-1));
    }
}
