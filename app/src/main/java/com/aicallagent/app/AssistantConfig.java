package com.aicallagent.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Device-only configuration. No API key, persona or knowledge is stored in plain preferences. */
public final class AssistantConfig {
    public static final String DEFAULT_PERSONA = "称呼：机主。自然、简短地代接电话，按上下文回应，不重复询问已知信息。";
    public String key = "", model = "deepseek-flash", persona = DEFAULT_PERSONA, knowledge = "";
    public String ttsKey="", ttsGroupId="", ttsVoiceId="", ttsModel="speech-02-hd", ttsHost="https://api.minimax.chat";
    public boolean ownVoice;
    public double ttsSpeed=1.2;
    public boolean voiceReady(){return com.aicallagent.app.voice.VoiceKeyPolicy.usable(ttsKey)&&!ttsVoiceId.isBlank();}
    public void copyVoiceFrom(AssistantConfig other){ttsKey=other.ttsKey;ttsGroupId=other.ttsGroupId;
        ttsVoiceId=other.ttsVoiceId;ttsModel=other.ttsModel;ttsHost=other.ttsHost;ownVoice=other.ownVoice;ttsSpeed=other.ttsSpeed;}
    private static final String ALIAS = "aicall-deepseek-config-v1";
    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    private static AtomicFile file(Context c) { return new AtomicFile(new File(c.getNoBackupFilesDir(), "assistant.enc")); }
    public static synchronized AssistantConfig load(Context c) throws Exception {
        AssistantConfig config = new AssistantConfig();
        AtomicFile file = file(c);
        if (!file.getBaseFile().exists()) return config;
        byte[] encrypted = file.readFully();
        if (encrypted.length < 29 || encrypted.length > 200_000) throw new IllegalStateException("CONFIG");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Arrays.copyOfRange(encrypted, 0, 12)));
        JSONObject data = new JSONObject(new String(cipher.doFinal(Arrays.copyOfRange(encrypted, 12, encrypted.length)), StandardCharsets.UTF_8));
        config.key = data.optString("key", ""); config.model = data.optString("model", "deepseek-flash");
        config.persona = data.optString("persona", DEFAULT_PERSONA); config.knowledge = data.optString("knowledge", "");
        config.ttsKey=data.optString("ttsKey","");config.ttsGroupId=data.optString("ttsGroupId","");
        config.ttsVoiceId=data.optString("ttsVoiceId","");config.ttsModel=data.optString("ttsModel","speech-02-hd");
        config.ttsHost=data.optString("ttsHost","https://api.minimax.chat");config.ownVoice=data.optBoolean("ownVoice",false);
        config.ttsSpeed=data.optDouble("ttsSpeed",1.2);
        return config;
    }
    public synchronized void save(Context c) throws Exception {
        if (persona.length() > 10000 || knowledge.length() > 24000 || key.length() > 512
                || !model.matches("[A-Za-z0-9._-]{1,100}")) throw new IllegalArgumentException("CONFIG");
        if(!Double.isFinite(ttsSpeed)||ttsSpeed<0.8||ttsSpeed>1.5||ttsKey.length()>4096||!ttsGroupId.matches("[A-Za-z0-9._-]{0,100}")
                ||!ttsVoiceId.matches("[A-Za-z0-9._-]{0,200}")||!ttsModel.matches("speech-[A-Za-z0-9.-]{1,50}")
                ||!java.util.Set.of("https://api.minimax.chat","https://api.minimax.cn","https://api.minimax.io","https://api.minimaxi.com").contains(ttsHost))
            throw new IllegalArgumentException("VOICE_CONFIG");
        JSONObject data = new JSONObject().put("key", key).put("model", model).put("persona", persona).put("knowledge", knowledge);
        data.put("ttsKey",ttsKey).put("ttsGroupId",ttsGroupId).put("ttsVoiceId",ttsVoiceId)
                .put("ttsModel",ttsModel).put("ttsHost",ttsHost).put("ownVoice",ownVoice).put("ttsSpeed",ttsSpeed);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key());
        AtomicFile target = file(c); FileOutputStream out = null;
        try {
            out = target.startWrite(); out.write(cipher.getIV());
            out.write(cipher.doFinal(data.toString().getBytes(StandardCharsets.UTF_8))); target.finishWrite(out);
        } catch (Exception failure) { if (out != null) target.failWrite(out); throw failure; }
    }
    public boolean ready() { return !key.trim().isEmpty() && !model.trim().isEmpty(); }
}
