package com.aicallagent.app.voice;

import com.aicallagent.app.model.QuickPhrase;
import java.util.EnumMap;

/** Fixed replies only, scoped to one player and its frozen MiniMax settings. Never cache callers. */
final class QuickVoiceClips {
    private final EnumMap<QuickPhrase,byte[]> clips = new EnumMap<>(QuickPhrase.class);
    private boolean released;

    synchronized boolean put(QuickPhrase phrase, byte[] pcm) {
        if (released || pcm == null || pcm.length < 1600 || pcm.length > 160_000 || pcm.length%2 != 0)
            return false;
        clips.put(phrase, pcm);
        return true;
    }

    synchronized byte[] get(String text) {
        for (QuickPhrase phrase : QuickPhrase.values())
            if (phrase.reply.equals(text)) return clips.get(phrase);
        return null;
    }

    synchronized void release() {
        released = true;
        clips.clear();
    }
}
