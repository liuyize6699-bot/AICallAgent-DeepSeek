package com.aicallagent.app.cloud;

import java.text.Normalizer;
import java.util.regex.Pattern;
import com.aicallagent.app.model.QuickPhrase;
import com.aicallagent.app.model.CallConversation.Message;
import java.util.List;

/** Keep short social turns local. A mention of 本人 or AI in a business call is not an identity check. */
final class TelephoneIdentity {
    private TelephoneIdentity() {}
    private static final String LEAD = "(?i)(?:喂|您好|你好|请问(?:一下)?|想问一下|麻烦问一下|请确认一下){0,4}";
    private static final String SUBJECT = "(?:你|您|对面|那边|接电话的|现在接电话的|这边|这里)";
    private static final String IS = "(?:是|是不是|是否是|到底是|真是|真的是|现在是)";
    private static final String END = "(?:吗|么|嘛|吧|对吗|对吧|是不是|是吗|对不对|啊|呀|呢)?";
    private static final String KIND = "(?:AI|人工智能|机器人|机器|语音助手|智能助手|真人|人工|活人|"
            + "(?:AI)?(?:智能|自动)?代接(?:电话|服务)?|(?:AI|智能|自动)接听(?:服务)?|AI助手)";
    private static final Pattern ASK_AI = Pattern.compile(LEAD + "(?:" + SUBJECT + ")?(?:"
            + IS + "(?:个|一个)?" + KIND + "(?:在接(?:听)?(?:电话)?)?|"
            + "(?:" + IS + ")?" + KIND + "还是" + KIND + "|"
            + KIND + "(?:吗|么|吧|嘛)|(?:到底)?是(?:谁|哪位)|(?:谁|哪位)在接(?:听)?电话|"
            + "(?:谁|哪位)在说话|哪位)" + END);
    private static final String OWNER = "(?:(?:机主|[\\p{IsHan}]{1,4}(?:先生|女士|小姐|老师))?本人|机主)";
    private static final Pattern ASK_OWNER = Pattern.compile(LEAD + "(?:" + SUBJECT + ")?(?:"
            + IS + OWNER + "(?:在?接(?:听)?(?:电话)?的?)?|本人(?:在?接(?:听)?(?:电话)?的?)?(?:吗|么|嘛|吧)|"
            + IS + "[\\p{IsHan}]{2,4}本人(?:吗|么|嘛|吧))" + END);
    private static final Pattern CLAUSE = Pattern.compile("[，,。！？!?；;：:\\n]+");
    private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\t\\p{Cf}]+");
    private static final Pattern PUNCTUATION = Pattern.compile("[\\p{P}\\p{S}]+");
    private static final Pattern INTRO = Pattern.compile("(?i)(?:代接|代听|代为接听|自动接听|智能接听|自动应答|"
            + "(?:我是|我叫|我就是|我作为|作为|这里是|这边是|由我|我这边是|本机是).{0,14}(?:助手|助理|秘书|机器人|人工智能|智能客服|AI)|"
            + "(?:我|这里|这边|本机).{0,8}帮.{0,6}接电话|"
            + "(?:电话|通话|语音|智能|AI)(?:助手|助理|秘书|应答服务)|(?:替|帮)(?:他|她|机主|本人)接(?:听)?电话|"
            + "(?:^|您好|你好|喂|现在由|正在由)(?:AI|人工智能|机器人)(?:在|为|帮|接|服务|回复|回答|$)|"
            + "(?:我|这里|这边)?不是(?:本人|机主|真人)|受(?:到)?(?:机主|本人)?委托|"
            + "我(?:就是|确实是|正是|是)(?:本人|机主|真人)|我本人确认)");

    private static String normalized(String value) {
        return SPACES.matcher(Normalizer.normalize(value, Normalizer.Form.NFKC)).replaceAll("").replace('\r','\n')
                .replace('嗎','吗').replace('麼','么').replace('機','机')
                .replace('聽','听').replace('見','见').replace('請','请').replace('問','问')
                .replace('電','电').replace('話','话').replace('這','这').replace('動','动')
                .replace('務','务').replace('語','语').replace('幫','帮').replace('誰','谁')
                .replace('裡','里').replace('邊','边').replace('說','说').replace('應','应');
    }

    static TelephoneReplyPolicy.Result local(List<Message> history) {
        if (history.isEmpty()) return null;
        Message current=history.get(history.size()-1);
        if (!"user".equals(current.role)) return null;
        String input = normalized(current.content);
        boolean owner = false;
        for (String clause : CLAUSE.split(input)) {
            if (ASK_AI.matcher(clause).matches())
                return new TelephoneReplyPolicy.Result("我是 AI。", "IDENTITY");
            if (ASK_OWNER.matcher(clause).matches()) owner = true;
        }
        if (owner) return new TelephoneReplyPolicy.Result("不是本人。", "IDENTITY");
        // Never consume a real question after a greeting, even across multiple ASR lines.
        QuickPhrase intent = QuickPhrase.match(current.content);
        if (intent == null) return null;
        QuickPhrase quick = QuickPhrase.response(intent, history);
        return new TelephoneReplyPolicy.Result(quick.reply,quick.name());
    }

    static boolean introducesRole(String draft) {
        return INTRO.matcher(PUNCTUATION.matcher(normalized(draft).replace("\n","")).replaceAll("")).find();
    }
}
