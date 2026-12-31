package com.aicallagent.app.cloud;

import com.aicallagent.app.model.CallConversation.Message;
import com.aicallagent.app.model.QuickPhrase;
import java.util.List;
import java.util.ArrayList;
import org.junit.Test;
import static org.junit.Assert.*;

public class TelephoneConversationTest {
    private static Message user(String s){return new Message("user",s);}
    private static Message answer(String s){return new Message("assistant",s);}
    private static TelephoneReplyPolicy.Result check(String turn,String draft){
        return TelephoneReplyPolicy.apply(draft,List.of(user(turn)));
    }
    @Test public void localRepliesUseEarlierTurns(){
        var history=new ArrayList<Message>();
        for(String[] pair:new String[][]{
                {"请问是车主吗？","车子怎么了？"},
                {"喂，你好。","我在听。"},
                {"广汽本田中心店的。","哦，找我什么事啊？"},
                {"广汽本田服务中心的。","嗯，听清了，您接着说。"}}){
            history.add(user(pair[0]));
            var local=TelephoneReplyPolicy.local(history);
            assertNotNull(pair[0],local);
            assertEquals(pair[1],local.text);
            assertEquals(pair[1],TelephoneReplyPolicy.apply("嗯",history).text);
            assertTrue(QuickPhrase.stableMillis(pair[0])<=380);
            history.add(answer(local.text));
        }
    }
    @Test public void ordinaryProfileIsAvailableToTheModel(){
        String prompt=TelephonePrompt.forCall("口语化","快递放前台");
        assertTrue(prompt.contains("口语化"));
        assertTrue(prompt.contains("快递放前台"));
        assertTrue(prompt.contains("验证码"));
    }
    @Test public void localReplyDoesNotSwallowAQuestion(){
        for(String text:List.of("你好，明天几点来？","我是物业，怎么安排维修？","车主吗？保养约明天吗？"))
            assertNull(TelephoneReplyPolicy.local(List.of(user(text))));
    }
    @Test public void greetingIsStrippedAndSubstancePreserved(){
        assertEquals("在哪儿取？",check("包裹在门口","您好，您说。在哪儿取？").text);
        assertEquals("什么事啊？",check("有个事","您好，请讲。").text);
    }
    @Test public void cannotAcceptAgreementsOrBookOnBehalfOfTheOwner(){
        for(String draft:List.of("我同意这个协议。","我确认预约。","我会付款。","先看时间，我答应了。"))
            assertEquals("NO_COMMITMENT",check("现在就定吗？",draft).code);
    }
    @Test public void ordinaryClarificationsRemainIntact(){
        for(String draft:List.of("我确认一下时间。","能说一下具体地址吗？","我不接受。"))
            assertEquals(draft,check("周六过来吗？",draft).text);
    }
    @Test public void avoidRepeatingTheSameQuestion(){
        var history=List.of(user("有事想问"),answer("什么事啊？"),user("是保养的事情"));
        var reply=TelephoneReplyPolicy.apply("什么事啊？",history);
        assertEquals("REPEATED_QUESTION",reply.code);
        assertEquals("具体是哪个项目啊？",reply.text);
    }
}
