package com.aicallagent.app.control;

import com.aicallagent.app.model.AutoReplyFlow.Stage;

/** Only counters and markers. Never keep phone numbers, transcriptions, or synthesized text. */
public final class AnswerProgress {
    public final long at;
    public final boolean ownVoice;
    public boolean connected, assist, textRequested, textActive, heard, requested, pending, greeting, fallback;
    public int replies, retries;
    private long connectTime=-1;
    public boolean waitingTooLong(long now){
        if(!connected || textActive)return false;
        if(connectTime<0)connectTime=now;
        return now-connectTime>=5000;
    }
    public String fault="";
    public AnswerProgress(long at, boolean ownVoice){this.at=at;this.ownVoice=ownVoice;}

    public void observe(Stage stage, boolean callConnected, boolean textCall, boolean speech){
        connected |= callConnected || textCall;
        textActive |= textCall;
        heard |= textCall && speech;
        if(stage==Stage.WAIT_TEXT)assist=true;
        if(stage==Stage.WAIT_TEXT_ACTIVE)textRequested=true;
        if(stage==Stage.WAIT_LLM)requested=true;
    }
    public void submitted(boolean opening, boolean recovery){
        pending=false;
        if(recovery)fallback=true;
        else if(opening)greeting=true;
        else replies++;
    }
    public boolean incomplete(){
        return replies==0 || pending || !fault.isEmpty();
    }
    public String reason(){
        if(!fault.isEmpty())return fault;
        if(!connected)return "未确认接通";
        if(!textActive)return textRequested?"已点文本通话，未确认进入":assist?"未能打开文本通话选项":"未能进入通话助手";
        if(pending)return ownVoice?"回复未确认播完":"未确认提交";
        if(replies>0)return "";
        if(!heard)return "未收到对方转写";
        if(fallback)return "只发出重说提示";
        if(requested)return "未完成回复生成";
        return "转写后未开始回复";
    }
    public String summary(){
        String count=replies>0 ? (ownVoice?"已播完 ":"已提交 ")+replies+" 条回复"
                : greeting?(ownVoice?"只播了问候":"只提交了问候"):"无已确认回复";
        String why=reason();
        return count+(why.isEmpty()?"":" · "+why);
    }
    public String steps(){
        return (connected?"已接通":"接通未确认")+"  /  "+(textActive?"已进文本通话":"未进文本通话")
                +"  /  "+(heard?"有转写":"无转写")+(retries==0?"":"  /  重试 "+retries+" 次");
    }
    public static String issue(String code){
        if(code==null||code.isEmpty())return "";
        if(code.equals("VOICE_DISCONNECTED")||code.equals("VOICE_SERVICE"))return "本人音色通道断开";
        if(code.startsWith("VOICE_NETWORK"))return "语音合成网络异常";
        if(code.startsWith("VOICE_PLAYBACK")||code.equals("VOICE_PIPE"))return "声音播放失败";
        if(code.startsWith("VOICE_"))return "语音合成或播放异常";
        if(code.equals("TIMEOUT"))return "等待回复超时";
        if(code.equals("AUTH"))return "DeepSeek 密钥无效";
        if(code.equals("BALANCE"))return "DeepSeek 余额不足";
        if(code.startsWith("NETWORK"))return "生成回复时网络异常";
        return "生成回复失败";
    }
    public static String live(Stage stage, boolean busy, boolean ownVoice, int replies, boolean greeting){
        return switch(stage){
            case OFF -> "代接未启动";
            case WAIT_INCOMING -> busy?"来电处理中 · 尚未接管":"已待命 · 等待陌生来电";
            case WAIT_CONNECTED -> "正在接听 · 等待确认";
            case WAIT_ASSIST -> "已接通 · 正在找通话助手";
            case WAIT_TEXT -> "已接通 · 正在找文本通话";
            case WAIT_TEXT_ACTIVE -> "已接通 · 等待文本通话启动";
            case WAIT_REMOTE -> replies>0?(ownVoice?"已播完 ":"已提交 ")+replies+" 条回复 · 继续听"
                    :greeting?"已发问候 · 等待对方转写":"已进文本通话 · 等待对方转写";
            case WAIT_LLM, WAIT_LLM_RETRY -> "已收到转写 · 正在生成回复";
            case WAIT_VOICE -> "正在合成或播放 · 尚未播完";
            case WAIT_INPUT,VERIFY_INPUT,VERIFY_SENT,WAIT_SPEECH,VERIFY_DRAFT_CLEARED -> "正在发送回复";
            case FAILED -> "本通代接失败";
            case WAIT_END -> "本通由你接听";
        };
    }
}
