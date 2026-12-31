package com.aicallagent.app.voice;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class VoicePcmTest {
    private JSONObject response()throws Exception{
        return new JSONObject().put("base_resp",new JSONObject().put("status_code",0))
                .put("data",new JSONObject().put("status",2).put("audio","01fe".repeat(800)))
                .put("extra_info",new JSONObject().put("audio_sample_rate",16000).put("audio_channel",1).put("audio_format","pcm"));
    }
    @Test public void decodesPhonePcm()throws Exception{byte[] pcm=VoicePcm.parse(response().toString());assertEquals(1600,pcm.length);assertEquals(1,pcm[0]);assertEquals((byte)254,pcm[1]);}
    @Test public void acceptsDocumentedOmissionOfMonoChannelEcho()throws Exception{
        JSONObject root=response();root.getJSONObject("extra_info").remove("audio_channel");assertEquals(1600,VoicePcm.parse(root.toString()).length);
        root.getJSONObject("extra_info").put("audio_channel",2);assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
    }
    @Test public void rejectsCompressedOrWrongRateAudio()throws Exception{
        JSONObject root=response();root.getJSONObject("extra_info").put("audio_format","mp3");
        assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
        root.getJSONObject("extra_info").put("audio_format","pcm").put("audio_sample_rate",32000);
        assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
    }
    @Test public void rejectsApiErrorPartialAndInvalidHex()throws Exception{
        JSONObject root=response();root.getJSONObject("base_resp").put("status_code",1001);
        assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
        root.getJSONObject("base_resp").put("status_code",0);root.getJSONObject("data").put("status",1);
        assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
        root.getJSONObject("data").put("status",2).put("audio","zzzz".repeat(800));
        assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
    }
    @Test public void boundsBinderPayloadAndRequiresWholeSamples()throws Exception{
        JSONObject root=response();root.getJSONObject("data").put("audio","00".repeat(1601));
        assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
        root.getJSONObject("data").put("audio","00".repeat(VoicePcm.MAX_BYTES+2));
        assertThrows(Exception.class,()->VoicePcm.parse(root.toString()));
    }
    @Test public void sanitizesSpeechTagsAndBoundsReply(){
        assertEquals("您好。 请说。",VoicePcm.text("<laugh>您好。(laughs)\n请说。"));
        assertThrows(IllegalArgumentException.class,()->VoicePcm.text("<laugh>"));
        assertThrows(IllegalArgumentException.class,()->VoicePcm.text("你".repeat(121)));
    }
}
