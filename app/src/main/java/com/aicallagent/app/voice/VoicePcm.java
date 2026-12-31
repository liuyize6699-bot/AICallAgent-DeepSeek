package com.aicallagent.app.voice;

import org.json.JSONObject;

/** Phone call format contract. No encoded files, remote audio URLs, or speech control tags. */
public final class VoicePcm {
    public static final int MAX_BYTES=832000;
    private VoicePcm(){}
    public static String text(String value){
        if(value==null)throw new IllegalArgumentException("VOICE_TEXT");
        String safe=value.replaceAll("<[^>]*>","").replaceAll("\\([^)]*\\)","")
                .replaceAll("[\\r\\n\\t]+"," ").trim();
        if(safe.isEmpty()||safe.codePointCount(0,safe.length())>120)throw new IllegalArgumentException("VOICE_TEXT");
        return safe;
    }
    public static byte[] parse(String body)throws Exception{
        JSONObject root=new JSONObject(body);
        int code=root.getJSONObject("base_resp").getInt("status_code");
        if(code!=0)throw new IllegalArgumentException(code>0&&code<10000?"VOICE_API_"+code:"VOICE_API");
        JSONObject data=root.getJSONObject("data"),info=root.getJSONObject("extra_info");
        if(data.getInt("status")!=2||info.getInt("audio_sample_rate")!=16000||info.optInt("audio_channel",1)!=1
                ||!"pcm".equals(info.getString("audio_format")))throw new IllegalArgumentException("VOICE_FORMAT");
        String hex=data.getString("audio");
        return decode(hex,1600,MAX_BYTES);
    }
    public static byte[] decode(String hex,int minimum,int maximum){
        if(hex.length()<minimum*2||hex.length()>maximum*2||hex.length()%4!=0)throw new IllegalArgumentException("VOICE_SIZE");
        byte[] bytes=new byte[hex.length()/2];
        for(int i=0;i<bytes.length;i++){
            int high=Character.digit(hex.charAt(i*2),16),low=Character.digit(hex.charAt(i*2+1),16);
            if(high<0||low<0)throw new IllegalArgumentException("VOICE_FORMAT");
            bytes[i]=(byte)((high<<4)|low);
        }
        return bytes;
    }
}
