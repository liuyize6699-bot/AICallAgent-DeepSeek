package com.aicallagent.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.InputFilter;
import android.view.WindowManager;
import android.widget.*;
import com.aicallagent.app.cloud.DeepSeekTransport;
import com.aicallagent.app.cloud.TelephonePrompt;
import com.aicallagent.app.model.CallConversation;
import com.aicallagent.app.voice.OwnVoicePlayer;
import com.aicallagent.app.voice.MiniMaxSpeech;
import com.aicallagent.app.control.QuickStartSession;
import com.aicallagent.app.control.AnswerReports;
import com.aicallagent.app.control.QuickStartSession.Step;
import rikka.shizuku.Shizuku;
import java.io.File;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.function.BooleanSupplier;
import android.util.AtomicFile;
import android.content.pm.ApplicationInfo;
import java.io.FileOutputStream;
import org.json.JSONObject;

/** Chinese setup and controls for the DeepSeek variant of MKtalk/AICallAgent. */
public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status,result,headline,lastReport,checkResult;
    private Button checkButton;
    private boolean checking;
    private String previousHeadline="";
    private int previousColor;
    private Button startButton;
    private LinearLayout content;
    private final QuickStartSession quickStart=new QuickStartSession();
    private boolean resumed,setupDialogOpen,accessibilityWork,accessibilityFallback,notificationPrompt;
    private Step waitingStep=Step.OFF;
    private long waitingSince;
    private String quickState="OFF",lastQuickMetadata="";
    private final Shizuku.OnBinderReceivedListener voiceBinder = () -> handler.post(() -> {
        OwnVoicePlayer.connect(this,false);advanceQuickStart();
    });
    private final Shizuku.OnRequestPermissionResultListener voicePermission = (request,grant) -> {
        if(request==703)handler.post(()->{
            if(grant==PackageManager.PERMISSION_GRANTED){OwnVoicePlayer.connect(this,false);advanceQuickStart();}
            else if(quickStart.requested())failQuickStart("尚未允许声音通道授权，未开启代接。可再次点一键开启重试。");
        });
    };
    private final Runnable refresh = new Runnable() {
        public void run() { advanceQuickStart();update();handler.postDelayed(this, 500); }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this); content = column(); scroll.addView(content); setContentView(scroll);
        TextView brand=text("AI Call Agent    /    陌生来电",17);
        brand.setTextColor(0xff344054);brand.setTypeface(null,android.graphics.Typeface.BOLD);content.addView(brand);
        headline=text("正在检查代接状态",21);
        headline.setTypeface(null,android.graphics.Typeface.BOLD);
        headline.setPadding(dp(16),dp(14),dp(16),dp(14));
        headline.setTextColor(android.graphics.Color.WHITE);
        headline.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(headline,LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT);
        result=text("正在检查服务…",14);content.addView(result);
        status=text("",15);status.setTextColor(0xff344054);content.addView(status);
        lastReport=text("",15);lastReport.setPadding(dp(13),dp(10),dp(13),dp(10));
        content.addView(lastReport,LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT);
        LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);content.addView(actions);
        startButton=button(actions,"一键开启",this::beginQuickStart);
        primaryButton(startButton,0xff168450);
        Button stopButton=button(actions,"一键关闭",()->stopQuickStart(true));
        primaryButton(stopButton,0xffb33135);
        checkButton=button(content,"检测连接",this::checkConnections);
        checkResult=text("",14);checkResult.setVisibility(android.view.View.GONE);content.addView(checkResult);
        button(content,"最近 10 次代接结果",()->new AlertDialog.Builder(this).setTitle("代接结果")
                .setMessage("仅记录本机代接尝试。问候和异常提示单独统计。播完表示手机完成播放，无法证明对方听到。\n\n"+AnswerReports.list(this))
                .setPositiveButton("关闭",null).show());
        button(content,"查看 AI 回复记录",this::showReplyHistory);
        LinearLayout advanced=new LinearLayout(this);advanced.setOrientation(LinearLayout.VERTICAL);advanced.setVisibility(android.view.View.GONE);
        Button more=button(content,"更多设置与测试",()->{});
        more.setOnClickListener(v->{boolean open=advanced.getVisibility()!=android.view.View.VISIBLE;
            advanced.setVisibility(open?android.view.View.VISIBLE:android.view.View.GONE);more.setText(open?"收起设置与测试":"更多设置与测试");});
        content.addView(advanced);
        button(advanced, "1 · 授权电话状态与联系人", manual(() -> requestPermissions(
                new String[]{Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS}, 15)));
        button(advanced, "2 · 开启 AI Call Agent 无障碍服务", manual(this::openAccessibilitySettings));
        button(advanced, "3 · 设为来电筛选应用", manual(this::requestRole));
        button(advanced, "DeepSeek 密钥与个人资料", manual(this::settings));
        button(advanced, "本人音色与通话声音", manual(this::voiceSettings));
        button(advanced, "单次电话接入测试 · 120 秒", manual(() -> {
            if (!CallAccessibilityService.isServiceConnected()) { message("请先开启 AI Call Agent 无障碍服务。"); return; }
            if (!CallAccessibilityService.hasPhoneStatePermission(this)) { message("请先授权电话状态。"); return; }
            new AlertDialog.Builder(this).setTitle("单次真实电话测试")
                    .setMessage("接听接下来的一通测试来电，最长等待120秒。\n进入三星文本通话后，仅使用固定测试回复，不调用 DeepSeek、不发送个人资料。请由你或知情测试者配合。")
                    .setNegativeButton("取消", null).setPositiveButton("开始等待测试电话", (d,w) -> {
                        CallAccessibilityService.startSingleTest(); update();
                    }).show();
        }));
        button(advanced,"单次 DeepSeek 电话对话测试 · 120 秒",manual(this::cloudTest));
        button(advanced,"立即停止全部接听操作",()->stopQuickStart(true));
        content.addView(text("联系人和无法核对的号码由你接听。开启后会尝试自动恢复，关闭后不再代接。请保持网络畅通，云端接口按用量计费。",14));
        importPreparedProfile();
        importPreparedVoice();

        Shizuku.addBinderReceivedListenerSticky(voiceBinder);
        Shizuku.addRequestPermissionResultListener(voicePermission);
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private void banner(String title,int color){
        if(previousHeadline.equals(title)&&previousColor==color)return;
        previousHeadline=title;previousColor=color;
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();
        shape.setColor(color);shape.setCornerRadius(dp(12));headline.setBackground(shape);headline.setText(title);
    }
    private boolean callBusy(){
        try{return checkSelfPermission(Manifest.permission.READ_PHONE_STATE)!=PackageManager.PERMISSION_GRANTED
                || getSystemService(android.telecom.TelecomManager.class).isInCall()
                || getSystemService(android.telephony.TelephonyManager.class).getCallState()!=android.telephony.TelephonyManager.CALL_STATE_IDLE;
        }catch(RuntimeException e){return true;}
    }
    private void checkConnections(){
        if(checking)return;
        if(callBusy()){message("请确认电话权限已开启，通话结束后再检测。");return;}
        new AlertDialog.Builder(this).setTitle("检测连接")
                .setMessage("本机检查只测试声音服务能否响应。完整检测还会用固定测试句请求 DeepSeek 和本人音色合成，可能产生少量费用。不会拨号、播放声音或发送个人资料。三星文本通话只能在来电时验证。")
                .setNegativeButton("取消",null).setNeutralButton("只查本机",(d,w)->runCheck(false))
                .setPositiveButton("完整检测",(d,w)->runCheck(true)).show();
    }
    private void runCheck(boolean cloud){
        if(checking||callBusy())return;
        checking=true;checkButton.setEnabled(false);
        checkResult.setVisibility(android.view.View.VISIBLE);checkResult.setText("正在检测连接…");
        final long ticket=SystemClock.elapsedRealtime();
        Runnable timeout=()->{
            if(checking&&ticket==checkTicket){
                checking=false;checkTicket=-1;checkButton.setEnabled(true);
                checkResult.setText("检测超时，未能确认连接。请检查网络或重新启动 Shizuku。");
            }
        };
        checkTicket=ticket;handler.postDelayed(timeout,30000);
        new Thread(()->{
            StringBuilder report=new StringBuilder();
            java.util.function.BooleanSupplier cancel=()->checkTicket!=ticket||isDestroyed()||callBusy();
            try{
                AssistantConfig c=AssistantConfig.load(this);
                report.append("接听权限和筛选").append(roleHeld()&&CallAccessibilityService.hasPhoneStatePermission(this)
                        &&checkSelfPermission(Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED?"正常":"待设置")
                        .append("  ·  无障碍").append(CallAccessibilityService.isServiceConnected()?"已连接":"未连接");
                if(c.ownVoice)report.append("\n本人音色服务").append(OwnVoicePlayer.probe()?"响应正常":"未响应，请检查 Shizuku 和授权");
                else report.append("\n使用三星系统声音");
                if(cloud && !cancel.getAsBoolean()){
                    if(!c.ready())report.append("\nDeepSeek 未配置");
                    else try{
                        DeepSeekTransport.withRetry(c.key,DeepSeekTransport.payload(c.model,"仅回复正常。",
                                List.of(new CallConversation.Message("user","连接测试"))),cancel,k->{});
                        report.append("\nDeepSeek 已收到回复");
                    }catch(Exception e){report.append("\nDeepSeek 检测失败 · ").append(DeepSeekTransport.failureCode(e));}
                    if(c.ownVoice&&!cancel.getAsBoolean()){
                        if(!c.voiceReady())report.append("\nMiniMax 未配置");
                        else try{
                            MiniMaxSpeech.stream(c,TelephonePrompt.SILENCE_GREETING,cancel,k->{},pcm->{});
                            report.append("\nMiniMax 合成成功");
                        }catch(Exception e){report.append("\nMiniMax 检测失败 · ").append(MiniMaxSpeech.failureCode(e));}
                    }
                }else if(!cloud)report.append("\n未请求云端接口");
                if(cancel.getAsBoolean())report.append("\n本次检测中断");
            }catch(Exception e){report.append("\n无法完成检测，请检查配置");}
            handler.post(()->{
                if(isDestroyed()||ticket!=checkTicket)return;
                handler.removeCallbacks(timeout);checking=false;checkButton.setEnabled(true);
                checkResult.setText("检测于 "+new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.CHINA).format(new java.util.Date())
                        +"，不含实际通话\n"+report);
            });
        },"connection-check").start();
    }
    private volatile long checkTicket;
    private void primaryButton(Button button,int color){
        button.setLayoutParams(new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));
        button.setTextSize(17);button.setMinHeight(dp(54));
        button.setTextColor(android.graphics.Color.WHITE);button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));
    }
    private Runnable manual(Runnable action){return ()->{stopQuickStart(false);action.run();};}
    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * getResources().getDisplayMetrics().density); col.setPadding(pad,pad,pad,pad); return col;
    }
    private TextView text(String value, int size) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size); v.setPadding(0,12,0,12); return v;
    }
    private Button button(LinearLayout parent, String label, Runnable action) {
        Button b = new Button(this); b.setText(label); b.setOnClickListener(v -> action.run()); parent.addView(b); return b;
    }
    private EditText field(LinearLayout parent, String label, String value, int limit, boolean multi) {
        parent.addView(text(label, 15)); EditText field = new EditText(this); field.setText(value);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        field.setInputType(InputType.TYPE_CLASS_TEXT | (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setMinLines(multi ? 3 : 1); parent.addView(field); return field;
    }
    private void message(String value) { new AlertDialog.Builder(this).setMessage(value).setPositiveButton("知道了",null).show(); }
    private void showReplyHistory(){
        LinearLayout panel=column();
        panel.addView(text("这里显示用本人音色送出的回复。三星文本通话只收到对方的转写，收不到这些回复文字。使用三星声音时，请在三星电话的最近通话里点对话气泡查看。\n\n本应用仅加密保存最近 500 条本人音色回复，不保存来电者原话、号码或录音。中断的内容可能缺失，卸载应用会删除记录。",14));
        TextView entries=text("正在读取…",16);panel.addView(entries);
        ScrollView scroll=new ScrollView(this);scroll.addView(panel);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("AI 回复记录").setView(scroll)
                .setPositiveButton("关闭",null).setNegativeButton("刷新",null).setNeutralButton("清空记录",null).create();
        dialog.setOnShowListener(ignored->{
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->loadReplyHistory(entries));
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->new AlertDialog.Builder(this)
                    .setMessage("确定删除本机保存的全部 AI 回复记录？此操作无法恢复。")
                    .setNegativeButton("取消",null).setPositiveButton("清空",(d,w)->{
                        entries.setText("正在清空…");
                        ReplyHistory.clear(this,ok->runOnUiThread(()->{
                            if(isFinishing()||isDestroyed())return;
                            if(ok)loadReplyHistory(entries);else entries.setText("清空失败，请重试。");
                        }));
                    }).show());
        });
        dialog.show();dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        loadReplyHistory(entries);
    }
    private void loadReplyHistory(TextView target){
        target.setText("正在读取…");
        ReplyHistory.read(this,result->runOnUiThread(()->{
            if(isFinishing()||isDestroyed())return;
            if(result.readFailed){target.setText("记录读取失败；原文件仍保存在手机中。请勿清空，先检查设备。");return;}
            StringBuilder value=new StringBuilder();
            if(result.writeFailed)value.append("有回复保存失败，记录可能不完整。\n\n");
            if(result.entries.isEmpty())value.append("暂无记录。更新前的回复不会自动出现。");
            java.text.SimpleDateFormat date=new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.CHINA);
            long previous=Long.MIN_VALUE;
            for(int i=result.entries.size()-1;i>=0;i--){
                ReplyHistory.Entry item=result.entries.get(i);
                if(item.callAt!=previous){value.append("\n通话时间：").append(date.format(new java.util.Date(item.callAt))).append("\n");previous=item.callAt;}
                value.append(date.format(new java.util.Date(item.sentAt))).append("  AI：").append(item.text).append("\n");
                if(item.interrupted)value.append("（先前声音可能中断，部分内容未记录）\n");
            }
            target.setText(value.toString());
        }));
    }
    private boolean roleHeld() { RoleManager r=getSystemService(RoleManager.class); return r!=null && r.isRoleHeld(RoleManager.ROLE_CALL_SCREENING); }
    private void requestRole() {
        RoleManager r = getSystemService(RoleManager.class);
        if (r == null || !r.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) { message("系统没有提供来电筛选角色。"); return; }
        if (roleHeld()) { message("AI Call Agent 已是来电筛选应用。"); return; }
        startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), 16);
    }
    private void beginQuickStart(){
        if(quickStart.requested()||CallAccessibilityService.isModelPreparing())return;
        if(CallAccessibilityService.isAutoReplyEnabled()){
            if(CallAccessibilityService.isTestMode() || CallAccessibilityService.getReplyStage()!=com.aicallagent.app.model.AutoReplyFlow.Stage.WAIT_INCOMING
                    || !Boolean.FALSE.equals(CallAccessibilityService.getSystemCallActive()))return;
            CallAccessibilityService.setAutoReplyEnabled(false);
        }
        if(!CallAccessibilityService.setRecoveryWanted(this,true)){result.setText("无法保存开启状态，请重试。");return;}
        quickStart.begin();waitingStep=Step.OFF;accessibilityWork=false;accessibilityFallback=false;
        quickState="CHECKING";result.setText("正在自动检查并连接，请稍候。可随时点一键关闭取消。");
        if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            notificationPrompt=true;requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},17);
        }else advanceQuickStart();
        update();
    }
    private void stopQuickStart(boolean show){
        quickStart.cancel();setupDialogOpen=false;quickState="OFF";waitingStep=Step.OFF;
        boolean saved=CallAccessibilityService.setRecoveryWanted(this,false);
        CallAccessibilityService.setAutoReplyEnabled(false);
        if(show)result.setText(saved?"已关闭自动代接。后续来电由你自己接听。":"本次代接已停止，但关闭状态保存失败；重启后请检查开关。");update();
    }
    private void failQuickStart(String reason){
        quickStart.cancel();setupDialogOpen=false;waitingStep=Step.OFF;
        CallAccessibilityService.setAutoReplyEnabled(false);quickState="BLOCKED";result.setText(reason);update();
    }
    private boolean shizukuRunning(){try{return Shizuku.pingBinder();}catch(Exception ignored){return false;}}
    private boolean voiceAuthorized(){try{return shizukuRunning()&&Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED;}catch(Exception ignored){return false;}}
    private QuickStartSession.Requirements quickRequirements()throws Exception{
        QuickStartSession.Requirements r=new QuickStartSession.Requirements();
        r.phonePermission=CallAccessibilityService.hasPhoneStatePermission(this);
        r.contactsPermission=checkSelfPermission(Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED;
        if(r.phonePermission)try{
            int mode=getSystemService(android.media.AudioManager.class).getMode();
            r.callIdle=getSystemService(android.telephony.TelephonyManager.class).getCallState()==android.telephony.TelephonyManager.CALL_STATE_IDLE
                    &&mode!=android.media.AudioManager.MODE_IN_CALL&&mode!=android.media.AudioManager.MODE_IN_COMMUNICATION;
        }catch(Exception ignored){r.callIdle=false;}
        AssistantConfig c=AssistantConfig.load(this);r.configReady=c.ready();r.ownVoice=c.ownVoice;r.voiceConfigured=c.voiceReady();
        r.roleHeld=roleHeld();r.shizukuRunning=shizukuRunning();r.voicePermission=voiceAuthorized();
        r.voiceConnected=OwnVoicePlayer.ready();r.accessibilityConnected=CallAccessibilityService.isServiceConnected();return r;
    }
    private void advanceQuickStart(){
        if(!resumed||!quickStart.requested()||setupDialogOpen||notificationPrompt||isFinishing()||isDestroyed())return;
        final QuickStartSession.Requirements r;
        try{r=quickRequirements();}catch(Exception ignored){failQuickStart("配置读取未完成，原配置未修改。请在更多设置中检查后重试。");return;}
        if(CallAccessibilityService.isAutoReplyEnabled()){
            quickStart.cancel();quickState="ON";result.setText("已开启，正在等待陌生来电。联系人仍由你自己接听。");return;
        }
        if(CallAccessibilityService.isModelPreparing()&&!quickStart.issued(Step.READY)){
            waitingStep=Step.READY;waitingSince=SystemClock.uptimeMillis();quickStart.claim(Step.READY);
        }
        if(quickStart.issued(Step.READY)){
            if(CallAccessibilityService.isAutoReplyEnabled()){
                quickStart.cancel();quickState="ON";result.setText("已开启，正在等待陌生来电。联系人仍由你自己接听。");return;
            }
            if(!r.callIdle){failQuickStart("当前有通话，未开启自动代接。挂断后再点一键开启。");return;}
            if(r.ownVoice&&!r.voiceConnected){failQuickStart("声音通道已断开，已停止开启。请再次点一键开启重连。");return;}
            if(CallAccessibilityService.isModelPreparing()){
                quickState="PREPARING";
                if(SystemClock.uptimeMillis()-waitingSince>90000)failQuickStart("本人声音准备超时，已停止。网络恢复后可一键重试。");
                return;
            }
            String code=CallAccessibilityService.getLastFailure();
            failQuickStart(code.isEmpty()?"开启未完成，请再次点一键开启。":"开启未完成（"+code+"），保持网络畅通后重试。");return;
        }
        Step step=quickStart.next(r);
        if(step!=waitingStep){waitingStep=step;waitingSince=SystemClock.uptimeMillis();}
        long age=SystemClock.uptimeMillis()-waitingSince;
        switch(step){
            case PHONE_PERMISSION->{
                if(quickStart.claim(step)){
                    quickState="SYSTEM_ACTION";result.setText("请允许电话状态和联系人权限，完成后会继续开启。");
                    boolean asked=getPreferences(MODE_PRIVATE).getBoolean("phonePermissionAsked",false);
                    boolean blocked=asked&&((!r.phonePermission&&!shouldShowRequestPermissionRationale(Manifest.permission.READ_PHONE_STATE))
                            ||(!r.contactsPermission&&!shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)));
                    if(blocked)startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));
                    else{getPreferences(MODE_PRIVATE).edit().putBoolean("phonePermissionAsked",true).apply();
                        requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE,Manifest.permission.READ_CONTACTS},15);}
                }else if(age>15000)failQuickStart("电话或联系人权限尚未允许，未开启代接。再次点一键开启可继续设置。");
            }
            case CALL_BUSY->failQuickStart("当前有通话，未开启自动代接。挂断后再点一键开启。");
            case CONFIG,VOICE_CONFIG->{
                if(quickStart.claim(step)){
                    quickState="SYSTEM_ACTION";setupDialogOpen=true;
                    result.setText(step==Step.CONFIG?"请保存DeepSeek配置，关闭设置页后会继续开启。":"请保存本人音色配置，关闭设置页后会继续开启。");
                    if(step==Step.CONFIG)settings();else voiceSettings();
                }else failQuickStart("所需配置尚未保存，未开启代接。可再次点一键开启继续设置。");
            }
            case ROLE->{
                if(quickStart.claim(step)){
                    RoleManager roles=getSystemService(RoleManager.class);
                    if(roles==null||!roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)){failQuickStart("系统当前未提供来电筛选设置，未开启代接。");return;}
                    quickState="SYSTEM_ACTION";result.setText("请选择AI Call Agent作为来电筛选应用，确认后会继续开启。");requestRole();
                }else if(age>15000)failQuickStart("来电筛选应用尚未设置，未开启代接。可再次点一键开启继续。");
            }
            case SHIZUKU->{
                if(quickStart.claim(step)){
                    Intent manager=getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                    if(manager==null){failQuickStart("没有找到Shizuku，请先安装或恢复该应用。");return;}
                    quickState="SYSTEM_ACTION";result.setText("请在Shizuku点启动；若提示配对，按它的提示完成。显示正在运行后返回，这里会继续开启。");
                    try{startActivity(manager);}catch(Exception ignored){failQuickStart("暂时无法打开Shizuku，请手动打开并启动后再点一键开启。");}
                }else if(age>15000)failQuickStart("Shizuku还未启动，未开启代接。点一键开启可再次打开启动页。");
            }
            case VOICE_PERMISSION->{
                if(quickStart.claim(step)){
                    quickState="SYSTEM_ACTION";result.setText("请允许AI Call Agent使用Shizuku，授权后会自动连接声音通道。");OwnVoicePlayer.connect(this,true);
                }else if(age>15000)failQuickStart("声音通道尚未授权，未开启代接。可再次点一键开启重试。");
            }
            case VOICE_CHANNEL->{
                quickStart.claim(step);quickState="CONNECTING";result.setText("正在自动连接本人音色通道…");OwnVoicePlayer.connect(this,false);
                if(age>15000)failQuickStart("声音通道连接超时，未开启代接。请再次点一键开启重试。");
            }
            case ACCESSIBILITY->{
                quickState="CONNECTING";
                if(quickStart.claim(step)){
                    result.setText("正在自动连接无障碍服务…");
                    if(OwnVoicePlayer.ready()){
                        accessibilityWork=true;long token=quickStart.token();
                        new Thread(()->{
                            int outcome=quickStart.accepts(token)?OwnVoicePlayer.restoreAccessibility():4;
                            handler.post(()->{
                                if(!quickStart.accepts(token)||isDestroyed())return;accessibilityWork=false;
                                if(outcome==2){failQuickStart("当前有通话，未连接代接。挂断后可一键重试。");return;}
                                if(outcome!=0&&!CallAccessibilityService.isServiceConnected())accessibilityFallback();
                                else advanceQuickStart();
                            });
                        },"connect-own-accessibility").start();
                    }else accessibilityFallback();
                }else if(age>10000){
                    if(!accessibilityFallback)accessibilityFallback();
                    else failQuickStart("无障碍服务还未连接，未开启代接。可再次点一键开启继续。");
                }
            }
            case READY->{
                if(quickStart.claim(step)){
                    quickState="PREPARING";result.setText("连接完成，正在准备本人声音；准备好后会自动等待来电…");
                    CallAccessibilityService.setAutoReplyEnabled(true);
                }
            }
            default->{}
        }
    }
    private void accessibilityFallback(){
        accessibilityFallback=true;waitingSince=SystemClock.uptimeMillis();quickState="SYSTEM_ACTION";
        result.setText("请在系统页开启AI Call Agent无障碍服务，完成后返回，会自动继续开启。");openAccessibilitySettings();
    }
    private void openAccessibilitySettings(){
        try{startActivity(new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME,new ComponentName(this,CallAccessibilityService.class)));}
        catch(Exception ignored){startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
    }
    private void quickSetupClosed(Step step){
        setupDialogOpen=false;
        if(quickStart.requested()&&waitingStep==step)handler.post(this::advanceQuickStart);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(request==17){notificationPrompt=false;if(quickStart.requested())handler.post(this::advanceQuickStart);}
        if(request==15&&quickStart.requested()){
            if(!CallAccessibilityService.hasPhoneStatePermission(this)||checkSelfPermission(Manifest.permission.READ_CONTACTS)!=PackageManager.PERMISSION_GRANTED)
                failQuickStart("电话或联系人权限未允许，未开启代接。再次点一键开启可继续设置。");
            else handler.post(this::advanceQuickStart);
        }
    }
    @Override protected void onActivityResult(int request,int response,Intent data){
        super.onActivityResult(request,response,data);
        if(request==16&&quickStart.requested()){
            if(!roleHeld())failQuickStart("来电筛选设置未确认，未开启代接。可再次点一键开启重试。");
            else handler.post(this::advanceQuickStart);
        }
    }
    private void cloudTest(){
        if(!CallAccessibilityService.isServiceConnected()||!CallAccessibilityService.hasPhoneStatePermission(this)){
            message("请先开启无障碍服务并授权电话状态。");return;
        }
        try{if(!AssistantConfig.load(this).ready()){settings();return;}}
        catch(Exception e){message("无法读取加密配置，请检查设置。");return;}
        new AlertDialog.Builder(this).setTitle("单次 DeepSeek 电话对话测试")
                .setMessage("仅接听下一通知情测试者的电话，本次允许联系人号码参与。\n使用已保存的 DeepSeek Key、人设和允许回答的资料，发送通话转写并产生 API 费用。\n等待来电最长120秒，接听后最多测试5分钟；通话结束或超时后停止操作，不主动挂断。日常模式仍只代接可核对的陌生号码。")
                .setNegativeButton("取消",null).setPositiveButton("开始等待 AI 测试电话",(d,w)->{
                    CallAccessibilityService.startSingleCloudTest();update();
                }).show();
    }
    private void settings() {
        CallAccessibilityService.setAutoReplyEnabled(false);
        final AssistantConfig config;
        try { config=AssistantConfig.load(this); } catch(Exception e) { if(quickStart.requested())failQuickStart("加密配置读取失败，未开启代接。");else message("加密配置读取失败，未覆盖已有数据。");return; }
        LinearLayout panel=column(); ScrollView scroll=new ScrollView(this); scroll.addView(panel);
        panel.addView(text("密钥保存后会清空输入框，不回显已存密钥。输入框留空并再次保存，会保留原密钥；只有点击删除才会移除。",14));
        TextView keyStatus=text(config.key.isEmpty()?"API Key：尚未设置":"API Key：已加密保存，留空可保留",16);
        panel.addView(keyStatus);
        EditText key=field(panel,"填写或更换 DeepSeek API Key","",512,false);
        key.setHint(config.key.isEmpty()?"请输入 API Key":"已保存；留空保留，更换时输入新密钥");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        EditText model=field(panel,"模型",config.model,100,false);
        final TextView saveStatus=text("",14);panel.addView(saveStatus);
        LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.VERTICAL);panel.addView(actions);
        EditText persona=field(panel,"对外称呼、说话风格与应答边界",config.persona,10000,true);
        EditText knowledge=field(panel,"允许向来电者回答的资料（不要放私人访谈、密码或财务信息）",config.knowledge,24000,true);
        writeConfigStatus(!config.key.isEmpty(),"NOT_TESTED");
        BooleanSupplier save=()->{
            try {
                AssistantConfig draft=new AssistantConfig();
                draft.copyVoiceFrom(config);
                String newKey=key.getText().toString().trim();
                draft.key=newKey.isEmpty()?config.key:newKey;
                draft.model=model.getText().toString().trim();draft.persona=persona.getText().toString();draft.knowledge=knowledge.getText().toString();
                draft.save(this);
                AssistantConfig verified=AssistantConfig.load(this);
                if(!draft.key.equals(verified.key)||!draft.model.equals(verified.model)
                        ||!draft.persona.equals(verified.persona)||!draft.knowledge.equals(verified.knowledge))
                    throw new IllegalStateException("CONFIG_READBACK");
                config.key=verified.key;config.model=verified.model;config.persona=verified.persona;config.knowledge=verified.knowledge;
                key.setText("");
                keyStatus.setText(config.key.isEmpty()?"API Key：尚未设置":"API Key：已加密保存并核验");
                key.setHint(config.key.isEmpty()?"请输入 API Key":"已保存；留空保留，更换时输入新密钥");
                String outcome=config.key.isEmpty()?"配置已保存；尚未设置 API Key":"保存成功，已重新读取核验。输入框清空用于隐藏密钥，原密钥仍已保存。";
                saveStatus.setText(outcome);Toast.makeText(this,outcome,Toast.LENGTH_LONG).show();
                writeConfigStatus(!config.key.isEmpty(),"NOT_TESTED");return true;
            }catch(Exception e){saveStatus.setText("保存未完成，请检查内容长度与模型名称；密钥输入未清空。");return false;}
        };
        button(actions,"保存配置",()->save.getAsBoolean());
        final boolean[] testing={false};
        button(actions,"测试 DeepSeek 连接（发送一条测试请求，产生 API 费用）",()->{
            if(testing[0]||!save.getAsBoolean())return;
            if(!config.ready()){saveStatus.setText("请先填写密钥");return;}
            testing[0]=true;saveStatus.setText("正在验证连接…");writeConfigStatus(true,"RUNNING");
            final String requestKey=config.key,requestModel=config.model;
            new Thread(()->{
                String outcome,code;
                try {
                    DeepSeekTransport.withRetry(requestKey,DeepSeekTransport.payload(requestModel,"你是连通性测试程序，请只回复连接正常。",
                            List.of(new CallConversation.Message("user","你好"))),()->isFinishing(),c->{});
                    outcome="DeepSeek 连接成功。此测试未发送个人资料。";code="PASS";
                }catch(Exception e){code=DeepSeekTransport.failureCode(e);outcome="连接失败："+code;}
                final String value=outcome,resultCode=code;handler.post(()->{
                    testing[0]=false;
                    if(!requestKey.equals(config.key)||!requestModel.equals(config.model))return;
                    saveStatus.setText(value);Toast.makeText(this,value,Toast.LENGTH_LONG).show();
                    writeConfigStatus(!config.key.isEmpty(),resultCode);
                });
            },"deepseek-test").start();
        });
        button(actions,"删除已保存的 API Key",()->{try{config.key="";config.save(this);key.setText("");key.setHint("请输入 API Key");keyStatus.setText("API Key：尚未设置");saveStatus.setText("密钥已删除");writeConfigStatus(false,"NOT_TESTED");}catch(Exception e){saveStatus.setText("删除失败");}});
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("DeepSeek 与个人资料").setView(scroll).setPositiveButton("关闭",null).create();
        dialog.setOnDismissListener(d->{update();quickSetupClosed(Step.CONFIG);});dialog.show();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    /** Debug metadata only: no key, suffix, length, profile or response content. */
    private void writeConfigStatus(boolean configured,String testResult){
        if((getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0)return;
        if(!testResult.matches("[A-Z][A-Z0-9_]{0,40}"))return;
        AtomicFile file=new AtomicFile(new File(getCacheDir(),"config-status.json"));FileOutputStream out=null;
        try{
            byte[] value=new JSONObject().put("keyConfigured",configured).put("connectionTest",testResult)
                    .toString().getBytes(StandardCharsets.UTF_8);
            out=file.startWrite();out.write(value);file.finishWrite(out);
        }catch(Exception ignored){if(out!=null)file.failWrite(out);}
    }
    private void importPreparedProfile() {
        File pending=new File(getFilesDir(),"pending-profile.txt");
        if(!pending.isFile() || pending.length()>30000)return;
        try {
            AssistantConfig config=AssistantConfig.load(this);
            config.persona=new String(Files.readAllBytes(pending.toPath()),StandardCharsets.UTF_8);config.save(this);
            if(pending.delete())result.setText("已导入来电专用人设，可在个人资料中查看和修改。");
        }catch(Exception e){result.setText("人设导入失败，原配置未覆盖。");}
    }
    private String stage(){
        return switch(CallAccessibilityService.getReplyStage()){
            case OFF->"已停止";case WAIT_INCOMING->"等待来电";case WAIT_CONNECTED->"正在接听";
            case WAIT_ASSIST,WAIT_TEXT,WAIT_TEXT_ACTIVE->"正在进入三星文本通话";
            case WAIT_REMOTE->"等待对方讲话";case WAIT_LLM,WAIT_LLM_RETRY->"正在生成回复";
            case WAIT_INPUT,VERIFY_INPUT,VERIFY_DRAFT_CLEARED->"正在填写回复";
            case VERIFY_SENT,WAIT_SPEECH->"正在提交回复";case WAIT_END->"等待通话结束";
            case WAIT_VOICE->"正在合成本人音色并播放";
            case FAILED->"流程停止："+CallAccessibilityService.getReplyFailure().name();
        };
    }
    private void update(){
        if(status==null)return;
        boolean starting=quickStart.requested()||CallAccessibilityService.isModelPreparing();
        boolean wanted=CallAccessibilityService.recoveryWanted(this);
        boolean active=CallAccessibilityService.isAutoReplyEnabled();
        boolean connected=CallAccessibilityService.isServiceConnected();
        boolean own=CallAccessibilityService.usesOwnVoice();
        boolean shizuku=shizukuRunning(),voice=OwnVoicePlayer.ready();
        boolean held=roleHeld(),permissions=CallAccessibilityService.hasPhoneStatePermission(this)
                &&checkSelfPermission(Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED;
        boolean test=CallAccessibilityService.isTestMode();
        var phase=CallAccessibilityService.getReplyStage();
        boolean idle=phase==com.aicallagent.app.model.AutoReplyFlow.Stage.WAIT_INCOMING
                &&Boolean.FALSE.equals(CallAccessibilityService.getSystemCallActive());
        boolean ready=active&&connected&&held&&permissions&&(!own||shizuku&&voice)&&!"WAIT_SETUP".equals(CallAccessibilityService.getRecoveryState());
        String title=CallAccessibilityService.headline();
        boolean guarded=AnswerStandbyService.running();
        boolean standby=ready&&idle&&guarded&&title.startsWith("已待命");
        startButton.setText(starting?"正在开启…":"一键开启");
        startButton.setEnabled(!starting&&(!active||(!ready&&idle&&!test)));
        if(test){
            banner("单次测试 · "+stage(),0xff2253a0);
            result.setText("仅本次测试，结束后退出。");
        }else if(starting){
            banner("正在准备 · 暂未代接",0xff865000);
            if(!quickStart.requested())result.setText("正在准备本人音色，完成后自动待命。");
        }else if(!wanted&&!active){
            banner("自动代接已关闭",0xff475467);
            if(!"BLOCKED".equals(quickState))result.setText("点一键开启，准备接听陌生号码。");
            quickState="OFF";
        }else if(!ready){
            boolean blocked="BLOCKED".equals(quickState);
            if(!blocked)quickState="PAUSED";
            String reason=!connected?"无障碍未连接":!permissions?"电话权限不足":!held?"未设置来电筛选":
                    own&&!shizuku?"Shizuku 未运行":own&&!voice?"本人音色未连接":"尚未待命";
            banner("已暂停 · "+reason,0xffac2735);
            if(!blocked)result.setText(!held||!permissions?"点一键开启，按提示恢复授权。":recoveryMessage());
        }else{
            quickState="ON";
            boolean failed=phase==com.aicallagent.app.model.AutoReplyFlow.Stage.FAILED || title.contains("暂停")||title.contains("未启动")||title.contains("尚未接入");
            if(!idle&&title.startsWith("已待命"))title="来电处理中 · 尚未接管";
            if(idle&&!guarded){title="后台待命未确认";failed=true;}
            banner(title.isEmpty()?"正在核对状态":title,failed?0xffac2735:standby?0xff106747:0xff2253a0);
            result.setText(idle&&!guarded?"请重新打开应用或关闭后再开启代接。":standby?"已准备接听。来电后才能确认转写和回复。":CallAccessibilityService.detail());
        }
        String statusLine="Shizuku "+(shizuku?"在线":"离线")+"    本人音色 "+(active&&!own?"未使用":voice?"已连接":"未连接")
                +"\n无障碍 "+(connected?"已连接":"未连接")+"    来电筛选 "+(held?"已设置":"未设置");
        android.app.NotificationManager nm=getSystemService(android.app.NotificationManager.class);
        android.app.NotificationChannel channel=nm.getNotificationChannel("auto_answer_state");
        if(wanted)statusLine+="\n后台值守 "+(guarded?"运行中":"未启动");
        if(!nm.areNotificationsEnabled()||channel!=null&&channel.getImportance()==android.app.NotificationManager.IMPORTANCE_NONE)
            statusLine+="\n通知已关闭，请到系统设置开启代接状态通知。";
        if(!statusLine.contentEquals(status.getText()))status.setText(statusLine);
        String last=AnswerReports.last(this);
        String summary=last.isEmpty()?"上次代接  ·  升级后暂无记录":"上次代接  "+last;
        if(!summary.contentEquals(lastReport.getText())){
            boolean warning=AnswerReports.warning(this);
            lastReport.setText(summary);
            lastReport.setBackgroundColor(warning?0xfffff0dd:0xfff1f5f9);
            lastReport.setTextColor(warning?0xff813b07:0xff29394d);
        }
        try{
            JSONObject meta=new JSONObject().put("headline",previousHeadline).put("standby",standby&&!test).put("foreground",guarded).put("shizuku",shizuku).put("state",quickState).put("step",waitingStep.name())
                    .put("pending",quickStart.requested()).put("enabled",CallAccessibilityService.isAutoReplyEnabled())
                    .put("preparing",CallAccessibilityService.isModelPreparing()).put("voiceReady",OwnVoicePlayer.ready())
                    .put("recoveryWanted",wanted).put("recoveryState",CallAccessibilityService.getRecoveryState())
                    .put("accessibilityReady",CallAccessibilityService.isServiceConnected());
            String value=meta.toString();if(!value.equals(lastQuickMetadata)){lastQuickMetadata=value;writeDebugJson("quick-start-status.json",meta);}
        }catch(Exception ignored){}
    }
    private String recoveryMessage(){
        if(!CallAccessibilityService.isServiceConnected())return "代接已暂停：无障碍服务未连接。点一键开启检查设置。";
        return switch(CallAccessibilityService.getRecoveryState()){
            case "WAIT_SHIZUKU"->"代接已暂停：等待 Shizuku 启动，恢复后会自动重连。点一键开启可打开 Shizuku。";
            case "CONNECT_VOICE"->"正在自动重连本人音色，连接好后会继续开启。";
            case "WAIT_UNLOCK"->"解锁后会继续尝试恢复。";
            case "WAIT_CALL"->"代接已暂停：当前通话结束后会继续尝试恢复。";
            case "WAIT_SETUP"->"代接已暂停：需要检查权限或配置；点一键开启可继续设置。";
            case "WAIT_RETRY"->"声音暂未准备好，稍后会自动重试。";
            default->"代接已暂停，正在检查连接；恢复前由你自己接听。";
        };
    }
    @Override protected void onResume(){super.onResume();resumed=true;if(CallAccessibilityService.recoveryWanted(this))AnswerStandbyService.sync(this);if(quickStart.requested())waitingSince=SystemClock.uptimeMillis();
        if(result!=null){importPreparedProfile();importPreparedVoice();}OwnVoicePlayer.connect(this,false);handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){resumed=false;handler.removeCallbacks(refresh);super.onPause();}
    @Override protected void onDestroy(){checkTicket=-1;quickStart.cancel();
        Shizuku.removeBinderReceivedListener(voiceBinder);Shizuku.removeRequestPermissionResultListener(voicePermission);super.onDestroy();}

    private void writeVoiceStatus(String test) {
        if((getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0)return;
        AtomicFile file=new AtomicFile(new File(getCacheDir(),"voice-status.json"));FileOutputStream out=null;
        try {
            AssistantConfig c=AssistantConfig.load(this);
            byte[] value=new JSONObject().put("keyConfigured",!c.ttsKey.isEmpty()).put("voiceConfigured",!c.ttsVoiceId.isEmpty())
                    .put("enabled",c.ownVoice).put("speed",c.ttsSpeed).put("channelReady",OwnVoicePlayer.ready()).put("test",test)
                    .toString().getBytes(StandardCharsets.UTF_8);
            out=file.startWrite();out.write(value);file.finishWrite(out);
        }catch(Exception ignored){if(out!=null)file.failWrite(out);}
    }
    /** Debug-only app-private handoff, immediately converted to Keystore ciphertext and removed. */
    private void importPreparedVoice() {
        if((getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0)return;
        File pending=new File(getFilesDir(),"pending-voice-config.json");
        if(!pending.isFile())return;
        try {
            if(pending.length()>16000)throw new IllegalArgumentException();
            JSONObject data=new JSONObject(new String(Files.readAllBytes(pending.toPath()),StandardCharsets.UTF_8));
            AssistantConfig config=AssistantConfig.load(this);
            config.ttsKey=data.getString("key");config.ttsGroupId=data.optString("group","");
            config.ttsVoiceId=data.getString("voice");config.ttsModel=data.getString("model");config.ttsHost=data.getString("host");
            if(!config.voiceReady())throw new IllegalArgumentException();
            config.ownVoice=true;config.save(this);
            AssistantConfig read=AssistantConfig.load(this);
            if(!config.ttsKey.equals(read.ttsKey)||!config.ttsVoiceId.equals(read.ttsVoiceId)||!read.ownVoice)
                throw new IllegalStateException();
            result.setText("本人音色已加密导入并核验。请连接声音通道后测试。");writeVoiceStatus("IMPORTED");
        }catch(Exception ignored){result.setText("本人音色导入未完成，请检查声音设置。");}
        finally {pending.delete();}
    }
    private void voiceSettings() {
        CallAccessibilityService.setAutoReplyEnabled(false);
        final AssistantConfig config;
        try {config=AssistantConfig.load(this);}catch(Exception e){if(quickStart.requested())failQuickStart("无法读取本人音色配置，未开启代接。");else message("无法读取加密配置。");return;}
        LinearLayout panel=column();ScrollView scroll=new ScrollView(this);scroll.addView(panel);
        panel.addView(text("本人音色通过 MiniMax 合成，再由手机直接发送给电话对方。使用普通 API Key 和按量付费余额，订阅 Key（sk-cp-）不适用于本配置。需要 Shizuku 正在运行，无需电脑常开；手机重启后需重新启动 Shizuku。回复文字会发送到 MiniMax，产生语音 API 费用。",14));
        CheckBox enabled=new CheckBox(this);enabled.setText("使用本人音色回复电话");enabled.setChecked(config.ownVoice);panel.addView(enabled);
        TextView route=text("",14);panel.addView(route);
        Runnable describeRoute=()->route.setText(enabled.isChecked()
                ?"本人音色 · 回复保存在首页「查看 AI 回复记录」，不会写入三星文本通话。开启时会额外合成三句常用短答，按 MiniMax 用量计费，仅在内存中保留。"
                :"三星声音 · 回复由三星文本通话发送并朗读，在三星电话的最近通话里查看。保留已保存的本人音色配置。");
        enabled.setOnCheckedChangeListener((v,checked)->describeRoute.run());describeRoute.run();
        TextView voiceStatus=text(config.voiceReady()?"本人音色：已加密保存":"本人音色：尚未配置",16);panel.addView(voiceStatus);
        TextView speedLabel=text(String.format(java.util.Locale.ROOT,"语速：%.2f 倍",config.ttsSpeed),16);panel.addView(speedLabel);
        SeekBar speed=new SeekBar(this);speed.setMin(80);speed.setMax(150);speed.setProgress((int)Math.round(config.ttsSpeed*100));panel.addView(speed);
        speed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){speedLabel.setText(String.format(java.util.Locale.ROOT,"语速：%.2f 倍",progress/100.0));}
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        EditText key=field(panel,"MiniMax API Key（留空保留）","",4096,false);
        key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        EditText voice=field(panel,"已授权的音色 ID",config.ttsVoiceId,200,false);
        EditText group=field(panel,"Group ID（原账号需要时填写）",config.ttsGroupId,100,false);
        EditText model=field(panel,"语音模型",config.ttsModel,60,false);
        EditText host=field(panel,"MiniMax 官方接口地址",config.ttsHost,100,false);
        BooleanSupplier save=()->{
            try {
                AssistantConfig draft=AssistantConfig.load(this);
                String fresh=key.getText().toString().trim();draft.ttsKey=fresh.isEmpty()?config.ttsKey:fresh;
                draft.ttsVoiceId=voice.getText().toString().trim();draft.ttsGroupId=group.getText().toString().trim();
                draft.ttsModel=model.getText().toString().trim();draft.ttsHost=host.getText().toString().trim();draft.ownVoice=enabled.isChecked();
                draft.ttsSpeed=speed.getProgress()/100.0;
                if(draft.ownVoice&&!draft.voiceReady())throw new IllegalArgumentException();
                draft.save(this);AssistantConfig read=AssistantConfig.load(this);
                if(!draft.ttsKey.equals(read.ttsKey)||!draft.ttsVoiceId.equals(read.ttsVoiceId)||draft.ownVoice!=read.ownVoice||draft.ttsSpeed!=read.ttsSpeed)throw new IllegalStateException();
                config.copyVoiceFrom(read);key.setText("");voiceStatus.setText("已加密保存并核验；密钥输入框清空用于隐藏。");writeVoiceStatus("SAVED");return true;
            }catch(Exception ignored){voiceStatus.setText("保存未完成，请检查密钥、音色和官方接口地址。");return false;}
        };
        button(panel,"保存声音配置",()->save.getAsBoolean());
        button(panel,"连接本人音色通道",()->{
            OwnVoicePlayer.connect(this,true);
            voiceStatus.setText(OwnVoicePlayer.ready()?"声音通道已连接":"正在连接。请确认 Shizuku 已启动并授权 AI Call Agent。");
            writeVoiceStatus("CHANNEL_CHECK");
        });
        final boolean[] testing={false};
        button(panel,"测试本人音色合成",()->{
            if(testing[0]||!save.getAsBoolean())return;
            testing[0]=true;voiceStatus.setText("正在合成固定测试句，产生语音 API 费用…");writeVoiceStatus("RUNNING");
            new Thread(()->{
                String code;
                try{
                    long started=android.os.SystemClock.elapsedRealtime();final boolean[] first={true};
                    MiniMaxSpeech.stream(config,TelephonePrompt.SILENCE_GREETING,()->isFinishing(),c->{},pcm->{
                        if(first[0]){first[0]=false;android.util.Log.i("CallAccessibility","VoiceProbe first_chunk_ms="+(android.os.SystemClock.elapsedRealtime()-started));}
                    });code="PASS";
                }
                catch(Exception failure){code=MiniMaxSpeech.failureCode(failure);}
                final String value=code;handler.post(()->{testing[0]=false;voiceStatus.setText(value.equals("PASS")?"本人音色合成成功；电话播放仍需来电验证。":"合成失败："+value);writeVoiceStatus(value);});
            },"own-voice-test").start();
        });
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("本人音色").setView(scroll).setPositiveButton("关闭",null).create();
        dialog.setOnDismissListener(d->quickSetupClosed(Step.VOICE_CONFIG));
        dialog.show();dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void writeDebugJson(String name,JSONObject value){
        if((getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0)return;
        AtomicFile file=new AtomicFile(new File(getCacheDir(),name));FileOutputStream out=null;
        try{out=file.startWrite();out.write(value.toString().getBytes(StandardCharsets.UTF_8));file.finishWrite(out);}
        catch(Exception ignored){if(out!=null)file.failWrite(out);}
    }
}
