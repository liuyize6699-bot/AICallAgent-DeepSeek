package com.aicallagent.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import com.aicallagent.app.control.RecoveryNotice;

/** Share the live status notification. The user switch controls the entire lifetime. */
public final class AnswerStandbyService extends Service {
    private static boolean starting, running;
    static boolean running(){return running;}

    static void sync(Context context){
        Intent intent=new Intent(context,AnswerStandbyService.class);
        if(!CallAccessibilityService.recoveryWanted(context)){
            starting=false;
            context.stopService(intent);
            return;
        }
        if(starting||running)return;
        starting=true;
        try{context.startForegroundService(intent);}
        catch(IllegalStateException|SecurityException denied){starting=false;}
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        starting=false;
        if(!CallAccessibilityService.recoveryWanted(this)){
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean connected=CallAccessibilityService.isServiceConnected();
        String title=CallAccessibilityService.headline();
        String text=CallAccessibilityService.detail();
        if(!connected||title.isEmpty()||!CallAccessibilityService.isAutoReplyEnabled()){
            title=connected?"正在核对代接状态":"已暂停 · 无障碍未连接";
            text=connected?"等待检查本人音色和来电筛选。":"打开应用检查无障碍服务。";
        }
        try{
            startForeground(RecoveryNotice.ID,RecoveryNotice.build(this,"AI · "+title,text,false));
            running=true;
            CallAccessibilityService.refreshNotice();
            return START_STICKY;
        }catch(IllegalStateException|SecurityException denied){
            running=false;
            stopSelf();
            return START_NOT_STICKY;
        }
    }
    @Override public void onDestroy(){
        starting=false;
        running=false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
