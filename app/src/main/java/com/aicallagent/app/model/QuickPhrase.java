package com.aicallagent.app.model;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** Only whole, short turns qualify. Derive the answer from this call's confirmed history. */
public enum QuickPhrase {
    GREETING("你好。"), PICKUP("喂？"), HEARING("听得见。"), PRESENT("在呢。"),
    LISTENING("我在听。"), CHECK_BACK("能听见，你那边呢？"), HELLO_BACK("喂，你好。"),
    CAR_OWNER("车子怎么了？"), CAR_SHOP("哦，是车子有什么事吗？"), CAR_DETAIL("哦，找我什么事啊？"), SHOP_AGAIN("嗯，听清了，您接着说。"),
    PURPOSE("找我什么事啊？"), DELIVERY("在哪儿取？"), BYE("好，再见。");

    public final String reply;
    QuickPhrase(String reply) { this.reply = reply; }

    private static final String HELLO = "(?:喂|您好|你好|哈喽|hello|hi|在吗)";
    private static final Pattern HELLOS = Pattern.compile("(?i)" + HELLO + "{1,5}[啊呀吗]?");
    private static final Pattern HEAR = Pattern.compile("(?i)" + HELLO + "{0,4}(?:请问)?(?:您|你|那边|这边)?"
            + "(?:能不能听[到见]|听得[到见]|听不听得[到见]|能听[到见]|听得清楚|听得到我说话|能听[到见]我说话|听[见到]了(?=[吗么嘛不])|能听清楚?|有声音(?=[吗么嘛不]))"
            + "(?:我(?:的声音)?)?[吗么嘛不啊]?");
    private static final Pattern DECORATION = Pattern.compile("[\\p{Z}\\s\\p{Cf}\\p{P}]+");

    public static QuickPhrase match(String turn) {
        if (turn == null || turn.length() > 64) return null;
        String value = DECORATION.matcher(Normalizer.normalize(turn, Normalizer.Form.NFKC))
                .replaceAll("").replace('嗎','吗').replace('麼','么').replace('聽','听')
                .replace('見','见').replace('請','请').replace('問','问').replace('話','话')
                .replace('這','这').replace('邊','边').replace('說','说');
        if (HEAR.matcher(value).matches()) return HEARING;
        if (!HELLOS.matcher(value).matches()) return null;
        if (value.endsWith("在吗")) return PRESENT;
        if (value.matches("喂{1,5}[啊呀吗]?")) return PICKUP;
        return value.startsWith("喂") ? HELLO_BACK : GREETING;
    }

    /** A second hello usually checks the line, it does not restart the conversation. */
    public static QuickPhrase response(QuickPhrase intent, List<CallConversation.Message> history) {
        String last = "";
        boolean priorTurn = false;
        for (int i=history.size()-2;i>=0;i--) {
            CallConversation.Message m=history.get(i);
            if ("user".equals(m.role)) priorTurn=true;
            else if ("assistant".equals(m.role) && last.isEmpty()) last=m.content.trim();
        }
        if (intent == HEARING) return last.equals(HEARING.reply) ? CHECK_BACK : HEARING;
        if (intent == PRESENT) return last.equals(PRESENT.reply) ? LISTENING : PRESENT;
        if (!priorTurn && last.isEmpty()) return intent;
        if (last.equals(HEARING.reply)) return CHECK_BACK;
        if (last.equals(CHECK_BACK.reply)) return PRESENT;
        if (last.equals(PICKUP.reply) || last.equals(GREETING.reply) || last.equals(HELLO_BACK.reply)
                || last.equals(LISTENING.reply)) return HEARING;
        return LISTENING;
    }

    // A complete, narrow introduction qualifies. Never swallow a specific request or a second topic.
    private static final String LEAD="(?:(?:喂|您好|你好|请问(?:一下)?|请问下|嗯|啊|哦|那个)){0,5}";
    private static final String WHO="(?:我|我们|这里|这边|我们这边|我这边)?(?:是|是从|来自)?";
    private static final Pattern OWNER=Pattern.compile(LEAD+"(?:您|你|这边|您这边|你这边)?(?:请问)?(?:是|是不是|找|是否是)?"
            +"(?:车牌号?|尾号|车牌为|牌照)?(?:[\\p{IsHan}]{0,2}[A-Za-z0-9零一二三四五六七八九幺两]{1,9})?(?:的)?车主(?:先生|女士)?(?:是吗|对吗|吗|嘛|是吧|对吧|吧|是不是|在吗|么|啊)?");
    private static final Pattern DEALER=Pattern.compile("(?i)"+LEAD+WHO+"(?:[\\p{IsHan}]{0,6}(?:本田|丰田|大众|宝马|奔驰|比亚迪|特斯拉|现代|吉利|日产|奥迪|福特|汽车)[\\p{IsHan}]{0,9}(?:店|售后|服务中心)|[\\p{IsHan}]{0,10}4S店)(?:的|这边|这边的)?[啊呀哈]?");
    private static final Pattern INTRO=Pattern.compile(LEAD+WHO+"(?:客服中心|售后中心|物业|快递站|维修中心)(?:客服|工作人员)?(?:的|这边|这边的)?[啊呀哈]?");
    private static final Pattern DROP=Pattern.compile(LEAD+"(?:您的|你的|您|你)?(?:快递|包裹|外卖)(?:已经)?(?:到|送到)(?:了|啦|咯|了啊|了哈)");
    private static final Pattern END=Pattern.compile("(?:嗯|哦|好|好的|行|那|谢谢|谢谢你){0,4}(?:再见|拜拜|先这样|先挂了|挂了啊|没事了)");
    private static final Pattern REQUEST=Pattern.compile("保养|年检|预约|到期|验证码|做什么|本人|维修|保险|续保|明天|今天|通知|安排|请您|麻烦");
    private static String compact(String turn){
        return DECORATION.matcher(Normalizer.normalize(turn, Normalizer.Form.NFKC)).replaceAll("")
                .replace('車','车').replace('請','请').replace('問','问').replace('嗎','吗')
                .replace('這','这').replace('邊','边').replace('廣','广').replace('見','见');
    }
    public static QuickPhrase introduction(String turn){
        if(turn==null || turn.isBlank() || turn.length()>76)return null;
        String s=compact(turn);
        if(REQUEST.matcher(s).find())return null;
        if(OWNER.matcher(s).matches())return CAR_OWNER;
        if(DEALER.matcher(s).matches())return CAR_SHOP;
        if(INTRO.matcher(s).matches())return PURPOSE;
        if(DROP.matcher(s).matches())return DELIVERY;
        if(END.matcher(s).matches())return BYE;
        return null;
    }
    public static QuickPhrase businessReply(List<CallConversation.Message> history){
        QuickPhrase phrase=introduction(history.get(history.size()-1).content);
        if(phrase==null||phrase==BYE)return phrase;
        String last="";
        boolean askedAboutCar=false, heardShop=false;
        for(int i=history.size()-2;i>=0;i--){
            CallConversation.Message row=history.get(i);
            if("assistant".equals(row.role)){
                if(last.isEmpty())last=row.content;
                if(row.content.equals(CAR_OWNER.reply))askedAboutCar=true;
                if(row.content.equals(CAR_SHOP.reply)||row.content.equals(CAR_DETAIL.reply))heardShop=true;
            }
        }
        if(phrase==CAR_SHOP){
            if(heardShop)return last.equals(SHOP_AGAIN.reply)?null:SHOP_AGAIN;
            if(askedAboutCar)return CAR_DETAIL;
        }
        if(last.equals(phrase.reply))return null; // Let the model address the repetition in context.
        return phrase;
    }

    public static int stableMillis(String turn) {
        if (turn==null || turn.isBlank())return 700;
        if (match(turn) == null) {
            String end=turn.trim();
            if(end.endsWith("，")||end.endsWith(",")||end.endsWith("…")||end.endsWith("：")||end.endsWith(".."))return 700;
            if(introduction(turn)!=null)return 380;
            // A single finished question, not a partial sentence, sensitive request or compound turn.
            if(end.length()<=55 && end.matches("[^。！？!?,，；;\\n]{3,54}[？?]")
                    && !end.matches(".*(?:本人|钱|元|码|支付|转账).*"))return 480;
            return 700;
        }
        String s = turn.trim();
        // A comma, colon or ellipsis commonly precedes a business question.
        char last = s.charAt(s.length()-1);
        if ("，,：:;；、…".indexOf(last)>=0 || s.endsWith("..")) return 700;
        return "。！？!?.".indexOf(last)>=0 ? 320 : 500;
    }
}
