package com.aicallagent.app.voice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class VoiceStreamTest {
    private String fragment(String audio)throws Exception{return event(1,audio,null);}
    private JSONObject info(int size)throws Exception{return new JSONObject().put("audio_sample_rate",16000).put("audio_format","pcm").put("audio_size",size);}
    private String event(int status,String audio,JSONObject info)throws Exception{
        JSONObject value=new JSONObject().put("base_resp",new JSONObject().put("status_code",0))
                .put("data",new JSONObject().put("status",status).put("audio",audio));
        if(info!=null)value.put("extra_info",info);
        return "data: "+value+"\n\n";
    }
    private int read(String value,VoiceStream.Sink sink)throws Exception{
        return VoiceStream.read(new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)),()->false,sink);
    }
    @Test public void deliversFirstChunkBeforeReadingLaterAudio()throws Exception{
        byte[] first=fragment("01fe".repeat(800)).getBytes(StandardCharsets.UTF_8);
        byte[] rest=event(2,"",info(1600)).getBytes(StandardCharsets.UTF_8);AtomicBoolean emitted=new AtomicBoolean();
        InputStream source=new InputStream(){int i;
            public int read(){throw new AssertionError("use buffered read");}
            public int read(byte[] b,int off,int len){
                if(i<first.length){int n=Math.min(len,first.length-i);System.arraycopy(first,i,b,off,n);i+=n;return n;}
                assertTrue("must deliver without waiting for completion",emitted.get());
                int p=i-first.length;if(p>=rest.length)return -1;
                int n=Math.min(len,rest.length-p);System.arraycopy(rest,p,b,off,n);i+=n;return n;
            }
        };
        assertEquals(1600,VoiceStream.read(source,()->false,bytes->{emitted.set(true);assertEquals(1600,bytes.length);}));
    }
    @Test public void skipsAggregateInsteadOfSpeakingTwice()throws Exception{
        ByteArrayOutputStream output=new ByteArrayOutputStream();String audio="01fe".repeat(800);
        assertEquals(3200,read(fragment(audio)+fragment(audio)+event(2,audio+audio,info(3200)),output::write));
        assertEquals(3200,output.size());assertEquals((byte)254,output.toByteArray()[1]);
    }
    @Test public void acceptsExcludedAggregateCommentsAndCrlf()throws Exception{
        String value=": ping\n\n"+fragment("")+fragment("0000".repeat(800))+event(2,"",info(1600));
        assertEquals(1600,read(value.replace("\n","\r\n"),bytes->{}));
    }
    @Test public void rejectsDisconnectAndDoneWithoutTerminalMetadata()throws Exception{
        String value=fragment("0000".repeat(800));
        assertThrows(EOFException.class,()->read(value,bytes->{}));
        assertThrows(Exception.class,()->read(value+"data: [DONE]\n\n",bytes->{}));
    }
    @Test public void rejectsWrongFormatAndMismatchedLength()throws Exception{
        String prefix=fragment("0000".repeat(800));
        assertThrows(Exception.class,()->read(prefix+event(2,"",info(3200)),bytes->{}));
        JSONObject bad=info(1600).put("audio_sample_rate",32000);
        assertThrows(Exception.class,()->read(prefix+event(2,"",bad),bytes->{}));
        assertThrows(Exception.class,()->read(prefix+event(2,"",null),bytes->{}));
    }
    @Test public void rejectsOddSamplesInvalidHexAndOversizedAudio()throws Exception{
        for(String audio:new String[]{"00","xx".repeat(800),"00".repeat(VoicePcm.MAX_BYTES+2)})
            assertThrows(Exception.class,()->read(fragment(audio),bytes->{}));
        String big=fragment("00".repeat(VoicePcm.MAX_BYTES));
        assertThrows(Exception.class,()->read(big+fragment("0000"),bytes->{}));
    }
    @Test public void preservesSafeApiErrorForJsonHttp200()throws Exception{
        String value=new JSONObject().put("base_resp",new JSONObject().put("status_code",1008).put("status_msg","secret")).toString();
        Exception failure=assertThrows(Exception.class,()->read(value,bytes->fail("no speech on error")));
        assertEquals("VOICE_API_1008",MiniMaxSpeech.failureCode(failure));
    }
    @Test public void stopsOnCancellationAndSinkFailure()throws Exception{
        AtomicBoolean stop=new AtomicBoolean();String value=fragment("0000".repeat(800))+event(2,"",info(1600));
        assertThrows(Exception.class,()->VoiceStream.read(new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)),stop::get,bytes->stop.set(true)));
        assertThrows(IOException.class,()->read(value,bytes->{throw new IOException("pipe closed");}));
    }
    @Test public void boundsNonSseGarbage()throws Exception{
        assertThrows(Exception.class,()->read("x".repeat(VoicePcm.MAX_BYTES*2+16385),bytes->{}));
    }
}
