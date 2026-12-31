package com.aicallagent.app.control;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** One bounded result per attempt, including hangups before a failure timeout. */
public final class AnswerReports {
    private AnswerReports(){}
    private static SharedPreferences store(Context c){return c.getSharedPreferences("answer_results",Context.MODE_PRIVATE);}
    private static String stamp(long time){
        return new SimpleDateFormat("MM-dd HH:mm:ss",Locale.CHINA).format(new Date(time));
    }
    public static void begin(Context c,long time){
        store(c).edit().putLong("pending",time).apply();
    }
    public static void finish(Context c,AnswerProgress call){
        push(c,stamp(call.at)+"  "+call.summary()+"\n"+call.steps(),call.incomplete());
    }
    public static void recover(Context c){
        long at=store(c).getLong("pending",0L);
        if(at!=0)push(c,stamp(at)+"  代接服务中断，无法确认结果",true);
    }
    private static void push(Context c,String item,boolean warning){
        SharedPreferences p=store(c);
        SharedPreferences.Editor e=p.edit().remove("pending");
        for(int i=9;i>0;i--)e.putString("item"+i,p.getString("item"+(i-1),""));
        e.putString("item0",item).putBoolean("warning",warning).apply();
    }
    public static boolean warning(Context c){return store(c).getBoolean("warning",false);}
    public static String last(Context c){return store(c).getString("item0","");}
    public static String brief(Context c){
        String item=last(c);
        return item.isEmpty()?"":"上次 "+item.split("\n",2)[0];
    }
    public static String list(Context c){
        StringBuilder b=new StringBuilder();
        for(int i=0;i<10;i++){
            String item=store(c).getString("item"+i,"");
            if(!item.isEmpty())b.append(item).append("\n\n");
        }
        return b.length()==0?"升级后还没有代接记录。":b.toString().trim();
    }
}
