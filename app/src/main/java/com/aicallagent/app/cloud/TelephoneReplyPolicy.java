package com.aicallagent.app.cloud;

import com.aicallagent.app.model.CallConversation;
import java.util.List;
import java.util.regex.Pattern;

/** Additional deterministic checks for identity and common unauthorized verbal commitments. */
public final class TelephoneReplyPolicy {
    private static final Pattern FORMAL_OPENING=Pattern.compile("^(?:喂[，,。 ]*)?(?:您好|你好)[，,。！! ]*(?:您|你)?(?:请说|请讲|说吧|说)(?:[，,。！! ]+|$)");
    private static final Pattern COMMIT=Pattern.compile(
            "我(?:们)?(?:先|就|现在|已经|已)?(?:确认(?!一下|下)|同意|答应|接受|保证|承诺)"
            + "|我(?:们)?(?:会|将|一定).{0,12}(?:转账|付款|签署)|就按.{0,8}(?:办理|执行)"
            + "|(?:^|[。！？!?；;，,])(?:同意|接受)(?:这个|该|办理|签署|协议)");
    public static final class Result{
        public final String text,code;
        Result(String text,String code){this.text=text;this.code=code;}
    }
    private TelephoneReplyPolicy(){}
    public static Result local(List<CallConversation.Message> history){
        Result social=TelephoneIdentity.local(history);
        if(social!=null||history.isEmpty()||!"user".equals(history.get(history.size()-1).role))return social;
        var phrase=com.aicallagent.app.model.QuickPhrase.businessReply(history);
        if(phrase==null)return null;
        return new Result(phrase.reply,phrase.name());
    }

    private static Result redirect(List<CallConversation.Message> history,String code){
        String last="";
        for(CallConversation.Message m:history)if("assistant".equals(m.role))last=m.content;
        String reply="找我什么事啊？";
        String turn=history.get(history.size()-1).content;
        if(turn.matches("(?s).*(保养|维修|售后).*"))reply="具体是哪个项目啊？";
        else if(turn.matches("(?s).*(车主|本田|汽车|4[Ss]店).*"))reply="车子怎么了？";
        else if(turn.matches("(?s).*(外卖|快递|包裹).*"))reply="放在哪儿了？";
        if(last.equals(reply))reply="嗯，我在听。";
        return new Result(reply,code);
    }
    public static Result apply(String draft,List<CallConversation.Message> history){
        Result local=local(history);
        if(local!=null)return local;
        String original=draft;
        draft=FORMAL_OPENING.matcher(draft).replaceFirst("").trim();
        if(draft.isEmpty())return new Result("什么事啊？","STOCK_GREETING");
        if(COMMIT.matcher(draft).find())
            return new Result("这事先不定，麻烦留个联系方式。","NO_COMMITMENT");
        if(TelephoneIdentity.introducesRole(draft))
            return new Result("什么事啊？","UNSOLICITED_INTRO");
        if(!history.isEmpty()){
            String last="";
            for(CallConversation.Message m:history)if("assistant".equals(m.role))last=m.content;
            if(!last.isEmpty() && draft.equals(last) && draft.matches("(?s).*(?:怎么称呼|什么事|什么来意|什么目的|哪家|什么问题|哪里打|哪位).*"))
                return redirect(history,"REPEATED_QUESTION");
        }
        return new Result(draft,original.equals(draft)?"":"STOCK_GREETING");
    }
}
