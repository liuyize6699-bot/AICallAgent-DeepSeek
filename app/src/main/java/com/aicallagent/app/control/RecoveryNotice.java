package com.aicallagent.app.control;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import com.aicallagent.app.MainActivity;
import com.aicallagent.app.R;

/** No caller, account or transcript data is displayed in the notification. */
public final class RecoveryNotice {
    private static final String CHANNEL="auto_answer_state";
    public static final int ID=4135;
    private RecoveryNotice(){}
    public static void update(Context context,boolean wanted,String message){
        update(context,wanted,"AI 代接 · 已暂停",message,false);
    }
    public static void update(Context context,boolean wanted,String title,String message,boolean live){
        try{
            NotificationManager manager=context.getSystemService(NotificationManager.class);
            if(manager==null)return;
            if(!wanted){manager.cancel(ID);return;}
            manager.notify(ID,build(context,title,message,live));
        }catch(RuntimeException ignored){/* Android may deny notification permission. */}
    }
    public static Notification build(Context context,String title,String message,boolean live){
            NotificationManager manager=context.getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,"电话代接状态",NotificationManager.IMPORTANCE_LOW));
            Intent open=new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent tap=PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification notification=new Notification.Builder(context,CHANNEL).setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title).setContentText(message).setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setTimeoutAfter(live?90000L:0L).setShowWhen(true).setWhen(System.currentTimeMillis()).setStyle(new Notification.BigTextStyle().bigText(message))
                    .setContentIntent(tap).setOngoing(true).setOnlyAlertOnce(true).build();
            return notification;
    }
}
