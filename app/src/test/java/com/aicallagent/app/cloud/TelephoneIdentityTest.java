package com.aicallagent.app.cloud;

import com.aicallagent.app.model.CallConversation.Message;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class TelephoneIdentityTest {
    private final String announcement = "您好，这里是 AI 自动代接服务，请问有什么事？";
    private TelephoneReplyPolicy.Result reply(String user,String draft) {
        return TelephoneReplyPolicy.apply(draft,List.of(new Message("user",user)));
    }

    @Test public void plainGreetingsAreLocalEvenWithAnOldProfile() {
        for(String[] example:new String[][]{{"你好。","你好。"},{"喂，您好！","喂，你好。"},{"喂？\n喂。","喂？"},{"Hello","你好。"},{"在吗？","在呢。"}}){
            assertEquals(example[0],example[1],reply(example[0],announcement).text);
        }
        for(String text:List.of("喂，听得到吗？","听得见么","您好，能听到吗？","喂，聽得到嗎？")){
            assertEquals(text,"听得见。",reply(text,announcement).text);
        }
    }
    @Test public void keepBusinessQuestionsAndDoNotClassifyTheCallerAsTheAssistant() {
        String draft="您说一下具体要求吧。";
        for(String text:List.of("你好，我是门店客服，需要本人办理。","这个是需要机主本人确认的。","需要本人接听。","本人接收短信后办理。",
                "我是AI平台的客服。","我们是机器人公司","你用的是AI软件吗？","你们是人工还是自助办理？","那是不是本人办理才行？",
                "你好。\n我的快递放哪儿？","听得到吗，单号多少？","嗯","我要找机主本人。","请问您是张先生吗？")){
            assertNull(text,TelephoneIdentity.local(List.of(new Message("user",text))));
            assertEquals(text,draft,reply(text,draft).text);
        }
    }
    @Test public void directQuestionsAreAnsweredHonestlyAndBriefly() {
        for(String text:List.of("本人吗？","是本人吗？","请问，您是不是本人？","請問是本人接聽嗎？","您好，是张先生本人吗？","你是机主本人吗","是李明本人吗？")){
            assertEquals(text,"不是本人。",reply(text,"我是本人。").text);
        }
        for(String text:List.of("你是AI吗","请问你是真人还是机器人？","您是哪位？","谁在接电话？","你是不是Ａ Ｉ？","是本人吗？\n你是机器人吗？","你是代接服务吗？","你是AI自动代接吗","你好\n你是真人吗")){
            assertEquals(text,"我是 AI。",reply(text,"我是真人。").text);
        }
    }
    @Test public void blocksUnaskedIntroductionsEvenAfterTheFirstSentence() {
        for(String draft:List.of(announcement,"我是AI自动代接，请问怎么称呼？","您好，我是机主的电话助理。","这里是智能助手。",
                "在的。我是 AI 电话秘书。","他让我代接。","這裡是自動代接服務。","我现在帮他接电话。","我 是 Ａ.Ｉ。","我不是本人。","我是机主。")){
            var result=reply("我这有个包裹。",draft);
            assertEquals(draft,"UNSOLICITED_INTRO",result.code);
            assertFalse(TelephoneIdentity.introducesRole(result.text));
        }
    }
    @Test public void introductionDoesNotLeakThroughAfterIdentityTurn() {
        var history=List.of(new Message("user","你是谁？"),new Message("assistant","我是 AI，您说。"),
                new Message("user","关于预约，我想跟你说一下。"));
        var result=TelephoneReplyPolicy.apply(announcement,history);
        assertEquals("UNSOLICITED_INTRO",result.code);
        assertEquals("什么事啊？",result.text);
        assertEquals("NO_COMMITMENT",TelephoneReplyPolicy.apply(announcement+"我同意这个安排。",history).code);
    }
    @Test public void validContentIsPreserved() {
        for(String draft:List.of("我想先了解下需要多久。","需要本人操作的话，请说一下具体步骤。","您好，放快递柜就行。","我不需要购买 AI 产品。","您说的 AI 产品是哪一款？")){
            assertEquals(draft,reply("可以帮忙看下吗？",draft).text);
        }
        assertEquals("喂，你好。",TelephonePrompt.SILENCE_GREETING);
    }
    @Test public void repeatedHelloChecksConnectionInsteadOfStartingOver() {
        var history=new java.util.ArrayList<Message>();
        for (String[] pair:new String[][]{{"喂","喂？"},{"你好","听得见。"},{"听得见吗","能听见，你那边呢？"},{"在吗","在呢。"}}){
            history.add(new Message("user",pair[0]));
            var answer=TelephoneIdentity.local(history);
            assertEquals(pair[1],answer.text);
            assertEquals(answer.text,TelephoneReplyPolicy.apply(announcement,history).text);
            history.add(new Message("assistant",answer.text));
        }
        assertEquals("你好。",reply("你好","你好，您请讲。").text);
    }
    @Test public void midCallLineChecksUseTheLatestContext(){
        var business=List.of(new Message("user","我这边有个快递"),new Message("assistant","在哪儿取？"),new Message("user","喂？"));
        assertEquals("我在听。",TelephoneIdentity.local(business).text);
        var silence=List.of(new Message("assistant",TelephonePrompt.SILENCE_GREETING),new Message("user","你好"));
        assertEquals("听得见。",TelephoneIdentity.local(silence).text);
        assertNull(TelephoneIdentity.local(List.of(new Message("user","听到了。"))));
    }
    @Test public void businessAfterGreetingKeepsSubstanceAndChecks(){
        assertEquals("在哪儿取？",reply("你好，快递到了","您好，您说。在哪儿取？").text);
        assertEquals("NO_COMMITMENT",reply("你好，预约的事","您好，您说。我同意这个安排。").code);
        assertEquals("UNSOLICITED_INTRO",reply("喂，问个事","你好请讲。我是代接服务。").code);
        assertEquals("您好，您说的哪个门店？",reply("喂，门店的事","您好，您说的哪个门店？").text);
    }
}
