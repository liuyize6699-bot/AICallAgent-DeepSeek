package com.aicallagent.app.voice;

import com.aicallagent.app.model.QuickPhrase;
import org.junit.Test;
import static org.junit.Assert.*;

public class QuickVoiceClipsTest {
    @Test public void onlyExactPhrasesUseTheCurrentVoice() {
        var clips=new QuickVoiceClips();
        byte[] first=new byte[2000], second=new byte[3000];
        assertNull(clips.get("你好。"));
        assertTrue(clips.put(QuickPhrase.GREETING,first));
        assertTrue(clips.put(QuickPhrase.HEARING,second));
        assertSame(first,clips.get("你好。"));
        assertSame(second,clips.get("听得见。"));
        assertNull(clips.get("听得见。这个条件不考虑。"));
        assertNull(new QuickVoiceClips().get("你好。"));
        clips.release();
        assertNull(clips.get(QuickPhrase.GREETING.reply));
        assertFalse(clips.put(QuickPhrase.GREETING,first));
    }
    @Test public void invalidClipIsAMissNotAPlayback() {
        var clips=new QuickVoiceClips();
        for(byte[] pcm:new byte[][]{null,new byte[100],new byte[2011],new byte[160002]})
            assertFalse(clips.put(QuickPhrase.HEARING,pcm));
        assertNull(clips.get(QuickPhrase.HEARING.reply));
    }
}
