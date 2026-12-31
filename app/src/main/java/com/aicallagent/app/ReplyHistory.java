package com.aicallagent.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Phone-only encrypted log of successfully delivered AI voice text; never records callers. */
public final class ReplyHistory {
    private static final String ALIAS = "aicall-reply-history-v1";
    private static final String PREFS = "reply_history_state";
    private static final int MAX_ENTRIES = 500;
    private static final int MAX_FILE = 4_000_000;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    public static final class Entry {
        public final long callAt, sentAt;
        public final String text;
        public final boolean interrupted;
        Entry(long callAt, long sentAt, String text, boolean interrupted) {
            this.callAt=callAt;this.sentAt=sentAt;this.text=text;this.interrupted=interrupted;
        }
    }
    public static final class Result {
        public final List<Entry> entries;
        public final boolean readFailed, writeFailed;
        Result(List<Entry> entries,boolean readFailed,boolean writeFailed) {
            this.entries=Collections.unmodifiableList(entries);this.readFailed=readFailed;this.writeFailed=writeFailed;
        }
    }
    private ReplyHistory() { }
    private static AtomicFile file(Context c) { return new AtomicFile(new File(c.getNoBackupFilesDir(),"replies.enc")); }
    private static SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    private static List<Entry> load(Context c) throws Exception {
        AtomicFile target=file(c);
        if(!target.getBaseFile().exists())return new ArrayList<>();
        byte[] encrypted=target.readFully();
        if(encrypted.length<29||encrypted.length>MAX_FILE)throw new IllegalStateException("HISTORY_FORMAT");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Arrays.copyOfRange(encrypted,0,12)));
        JSONArray data=new JSONArray(new String(cipher.doFinal(Arrays.copyOfRange(encrypted,12,encrypted.length)),StandardCharsets.UTF_8));
        if(data.length()>MAX_ENTRIES)throw new IllegalStateException("HISTORY_SIZE");
        List<Entry> result=new ArrayList<>();
        for(int i=0;i<data.length();i++){
            JSONObject item=data.getJSONObject(i);
            String text=item.getString("text");
            if(text.isBlank()||text.length()>1000)throw new IllegalStateException("HISTORY_ITEM");
            result.add(new Entry(item.getLong("callAt"),item.getLong("sentAt"),text,item.optBoolean("interrupted",false)));
        }
        return result;
    }
    private static void save(Context c,List<Entry> entries)throws Exception {
        JSONArray data=new JSONArray();
        for(Entry e:entries)data.put(new JSONObject().put("callAt",e.callAt).put("sentAt",e.sentAt)
                .put("text",e.text).put("interrupted",e.interrupted));
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        byte[] bytes=cipher.doFinal(data.toString().getBytes(StandardCharsets.UTF_8));
        if(bytes.length+12>MAX_FILE)throw new IllegalStateException("HISTORY_SIZE");
        AtomicFile target=file(c);FileOutputStream out=null;
        try{out=target.startWrite();out.write(cipher.getIV());out.write(bytes);target.finishWrite(out);}
        catch(Exception e){if(out!=null)target.failWrite(out);throw e;}
    }
    public static void append(Context context,long callAt,long sentAt,String text,boolean interrupted){
        if(text==null||text.isBlank()||text.length()>1000)return;
        Context c=context.getApplicationContext();
        IO.execute(()->{
            try{
                List<Entry> entries=load(c);
                entries.add(new Entry(callAt,sentAt,text,interrupted));
                while(entries.size()>MAX_ENTRIES)entries.remove(0);
                save(c,entries);
            }catch(Exception failure){c.getSharedPreferences(PREFS,0).edit().putBoolean("writeFailed",true).apply();}
        });
    }
    public static void read(Context context,Consumer<Result> callback){
        Context c=context.getApplicationContext();
        IO.execute(()->{
            try{callback.accept(new Result(load(c),false,c.getSharedPreferences(PREFS,0).getBoolean("writeFailed",false)));}
            catch(Exception failure){callback.accept(new Result(new ArrayList<>(),true,c.getSharedPreferences(PREFS,0).getBoolean("writeFailed",false)));}
        });
    }
    public static void clear(Context context,Consumer<Boolean> callback){
        Context c=context.getApplicationContext();
        IO.execute(()->{
            try{AtomicFile target=file(c);target.delete();if(target.getBaseFile().exists())throw new IllegalStateException("DELETE_FAILED");
                c.getSharedPreferences(PREFS,0).edit().remove("writeFailed").apply();callback.accept(true);}
            catch(Exception failure){callback.accept(false);}
        });
    }
}
