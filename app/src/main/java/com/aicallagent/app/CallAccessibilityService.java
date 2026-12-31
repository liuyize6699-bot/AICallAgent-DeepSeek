package com.aicallagent.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.content.Intent;
import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import android.telephony.SubscriptionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.aicallagent.app.model.CallStateModel;
import com.aicallagent.app.model.AutoReplyFlow;
import com.aicallagent.app.model.CallLifecycle;
import com.aicallagent.app.model.ReplyDiagnostics;
import com.aicallagent.app.model.IncomingCallGate;
import com.aicallagent.app.model.ReplySendController;
import com.aicallagent.app.model.CallMenuController;
import com.aicallagent.app.model.SendEventDiagnostics;
import com.aicallagent.app.model.InputTrace;
import com.aicallagent.app.policy.CallPackagePolicy;
import com.aicallagent.app.policy.SpeechBusyNotice;

import com.aicallagent.app.cloud.DeepSeekReplyEngine;
import com.aicallagent.app.cloud.TelephonePrompt;
import com.aicallagent.app.voice.OwnVoicePlayer;
import android.app.role.RoleManager;
import android.app.KeyguardManager;
import android.view.accessibility.AccessibilityWindowInfo;
import android.util.AtomicFile;
import android.content.pm.ApplicationInfo;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import com.aicallagent.app.local.ReplyEngine;
import com.aicallagent.app.local.ReplyRequest;
import com.aicallagent.app.local.CallReplyGate;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import com.aicallagent.app.control.AutoRecoveryPolicy;
import com.aicallagent.app.control.RecoveryNotice;
import com.aicallagent.app.control.AnswerReports;
import com.aicallagent.app.control.AnswerProgress;
import rikka.shizuku.Shizuku;

/**
 * 삼성 통화 UI의 상태 변화를 안전하게 관찰하는 접근성 서비스.
 * 사용자가 자동 응답을 켠 동안만 수신·텍스트 통화 전환·LLM 응답을 실행합니다.
 * 개인정보(전화번호, 통화 텍스트 원문 등)는 로그나 영구 저장소에 기록하지 않습니다.
 */
public class CallAccessibilityService extends AccessibilityService {

    private static final String TAG = "CallAccessibility";
    public static final String PKG_INCALLUI = CallPackagePolicy.PKG_INCALLUI;
    public static final String PKG_TELEPHONYUI = CallPackagePolicy.PKG_TELEPHONYUI;

    private static volatile boolean serviceConnected = false;
    private static volatile CallStateModel.CallState lastObservedCallState = CallStateModel.CallState.IDLE;
    private static volatile CallAccessibilityService liveService;
    private static volatile boolean autoReplyEnabled;
    private static volatile AutoReplyFlow.Stage replyStage = AutoReplyFlow.Stage.OFF;
    private static volatile AutoReplyFlow.Failure replyFailure = AutoReplyFlow.Failure.NONE;
    public enum WindowObservation { UNOBSERVED, NO_WINDOW, OTHER_APP, PHONE_NO_CONTROLS, CALL_VISIBLE, SYSTEM_IDLE }
    private static volatile WindowObservation windowObservation = WindowObservation.UNOBSERVED;
    private static volatile int observedSpeechCount, generationRequestCount, generationResponseCount, sentReplyCount;
    private static volatile boolean generationRunning;
    private static volatile String lastFailure = "";
    private static volatile String lastVoiceFailure = "";
    private static volatile int recoveredVoiceCount;
    public static String getLastVoiceFailure(){return lastVoiceFailure;}
    private static volatile boolean modelPreparing;
    private static volatile String recoveryState="OFF";
    private static volatile boolean emergencyOff;
    private static final String RECOVERY_PREFS="auto_recovery", RECOVERY_WANTED="wanted";
    private static volatile Boolean systemCallActive;
    private static volatile boolean diagnosticInputReady, diagnosticInputMatches, diagnosticSubmitReady;
    public static boolean isDiagnosticInputReady() { return diagnosticInputReady; }
    public static boolean isDiagnosticInputMatches() { return diagnosticInputMatches; }
    public static boolean isDiagnosticSubmitReady() { return diagnosticSubmitReady; }
    public static Boolean getSystemCallActive() { return systemCallActive; }
    public static boolean hasPhoneStatePermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }
    public static WindowObservation getWindowObservation() { return windowObservation; }
    public static int getObservedSpeechCount() { return observedSpeechCount; }
    public static int getGenerationRequestCount() { return generationRequestCount; }
    public static int getGenerationResponseCount() { return generationResponseCount; }
    public static int getSentReplyCount() { return sentReplyCount; }
    public static boolean isGenerationRunning() { return generationRunning; }
    public static String getLastFailure() { return lastFailure; }
    public static boolean isModelPreparing() { return modelPreparing; }
    public static String getRecoveryState(){return recoveryState;}
    public static boolean recoveryWanted(Context context){
        if(emergencyOff)return false;
        try{return context.getSharedPreferences(RECOVERY_PREFS,Context.MODE_PRIVATE).getBoolean(RECOVERY_WANTED,false);}
        catch(RuntimeException ignored){return false;}
    }
    public static boolean setRecoveryWanted(Context context,boolean wanted){
        if(!wanted)emergencyOff=true;
        boolean saved;
        try{saved=context.getSharedPreferences(RECOVERY_PREFS,Context.MODE_PRIVATE).edit().putBoolean(RECOVERY_WANTED,wanted).commit();}
        catch(RuntimeException ignored){return false;}
        if(saved&&wanted)emergencyOff=false;
        CallAccessibilityService service=liveService;
        if(saved&&service!=null)service.handler.post(()->{service.nextRecoveryCheckAt=0;service.handler.removeCallbacks(service.tick);service.handler.post(service.tick);});
        if(saved||!wanted)AnswerStandbyService.sync(context);
        if(saved&&!wanted)RecoveryNotice.update(context,false,"");
        return saved;
    }
    private static void clearDiagnostics() {
        observedSpeechCount = generationRequestCount = generationResponseCount = sentReplyCount = 0;
        generationRunning = false;
        lastFailure = "";
        lastVoiceFailure = "";recoveredVoiceCount=0;
    }
    private final AutoReplyFlow flow = new AutoReplyFlow();
    private CallLifecycle callLifecycle = new CallLifecycle();
    private AutoReplyFlow.Snapshot diagnosticScreen = new AutoReplyFlow.Snapshot();
    private String lastDiagnostic = "";
    private String lastSpeechIdentityDiagnostic = "";
    private boolean diagnosticEventsExpanded;
    private final SendEventDiagnostics sendEventDiagnostics = new SendEventDiagnostics();
    private final IncomingCallGate incomingCallGate = new IncomingCallGate();
    private final InputTrace inputTrace = new InputTrace(SystemClock::uptimeMillis,
            line -> Log.i(TAG, "InputTrace " + line));
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long generation;
    private long replyHistoryCallAt;
    private boolean driving;
    private boolean testMode, fixedTestMode, testSawCall;
    private long testDeadline;
    private String debugState = "", debugStage = "";
    private long debugUiAt;
    private ReplyEngine replyEngine;
    private OwnVoicePlayer voicePlayer;
    private boolean voicePending;
    private final CallReplyGate replyGate = new CallReplyGate();
    private CallReplyGate.Ticket activeReply;
    private Runnable pendingReplyStart;
    private long nextRecoveryCheckAt,nextPrepareAt;
    private int recoveryFailures;
    private String lastRecoveryNotice="";
    private AnswerProgress attempt;
    private long lastNoticeTime, nextHealthCheck;
    private boolean configuredVoice, prerequisites;
    private String currentTitle="", currentDetail="";
    private AutoReplyFlow.Stage lastShown;
    public static boolean usesOwnVoice(){return liveService!=null && liveService.configuredVoice;}
    public static String headline(){
        return liveService==null?"无障碍未连接":liveService.currentTitle;
    }
    public static String detail(){
        return liveService==null?"点一键开启，检查无障碍服务。":liveService.currentDetail;
    }
    static void refreshNotice(){
        CallAccessibilityService s=liveService;
        if(s!=null){
            s.lastShown=null;s.lastRecoveryNotice="";s.nextRecoveryCheckAt=0;
            s.handler.removeCallbacks(s.tick);s.handler.post(s.tick);
        }
    }
    private void finishAttempt(String fault){
        if(attempt==null)return;
        if(!fault.isEmpty())attempt.fault=fault;
        AnswerReports.finish(this,attempt);
        attempt=null;lastShown=null;
    }
    private boolean checkSetup(){
        RoleManager roles=getSystemService(RoleManager.class);
        return hasPhoneStatePermission(this)&&checkSelfPermission(Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED
                && roles!=null && roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
    }
    private void showLive(){
        if(liveService!=this || testMode || !flow.isEnabled())return;
        long now=SystemClock.elapsedRealtime();
        AutoReplyFlow.Stage stage=flow.getStage();
        if(lastShown==stage && now<nextHealthCheck)return;
        nextHealthCheck=now+1000;
        lastShown=stage;
        prerequisites=checkSetup();
        boolean voiceOk=!configuredVoice || voicePlayer!=null && OwnVoicePlayer.ready();
        boolean busy=Boolean.TRUE.equals(systemCallActive);
        String title,body;
        if(!prerequisites || !voiceOk || replyEngine==null || !replyEngine.isReady(this)){
            title="代接暂停";
            body=!prerequisites?"请检查电话、联系人权限和来电筛选应用。":!voiceOk?"本人音色通道未连接。":"回复引擎未启动。";
        }else{
            int count=attempt==null?0:attempt.replies;
            title=AnswerProgress.live(stage,busy,configuredVoice,count,attempt!=null&&attempt.greeting);
            if(stage==AutoReplyFlow.Stage.WAIT_INCOMING && systemCallActive==null)title="正在核对电话状态";
            if(attempt!=null){
                body=stage==AutoReplyFlow.Stage.FAILED?attempt.summary():attempt.steps();
                if(stage!=AutoReplyFlow.Stage.FAILED && attempt.waitingTooLong(now)){
                    title="已接通 · AI 尚未接入";
                    body=attempt.reason()+"，请留意通话。";
                }
            }else if(stage==AutoReplyFlow.Stage.WAIT_INCOMING && !busy){
                body=AnswerReports.brief(this);
                if(body.isEmpty())body="接听服务已连接。来电后才可确认转写和播放。";
            }else body="本通尚未确认 AI 回复。";
        }
        postState("代接暂停".equals(title)?"WAIT_SETUP":"RUNNING",title,body,true,true);
    }
    private void postState(String state,String title,String body,boolean wanted,boolean live){
        recoveryState=state;
        currentTitle=title;currentDetail=body;
        String value=state+title+body+wanted;
        long now=SystemClock.elapsedRealtime();
        if(!value.equals(lastRecoveryNotice) || live && now-lastNoticeTime>=30000){
            lastRecoveryNotice=value;lastNoticeTime=now;
            boolean guarded=AnswerStandbyService.running();
            if(live&&!guarded&&title.startsWith("已待命")){
                title="后台待命未确认";body="请打开 AI Call Agent 恢复前台服务。";
            }
            RecoveryNotice.update(this,wanted,"AI · "+title,body,live&&!guarded);
            writeDebugState();
        }
    }
    private final Shizuku.OnBinderReceivedListener recoveryBinder=()->handler.post(()->{nextRecoveryCheckAt=0;});

    private void cancelLlm() {
        boolean pending = activeReply != null;
        replyGate.cancel(); activeReply = null;
        if (pendingReplyStart != null) handler.removeCallbacks(pendingReplyStart);
        pendingReplyStart = null;
        if (pending && replyEngine != null) replyEngine.cancel(this);
        generationRunning = false;
    }
    private void releaseModel() {
        modelPreparing = false;
        if (replyEngine != null) replyEngine.release(this);
        if (voicePlayer != null) voicePlayer.release();
        voicePlayer = null; voicePending = false;
    }
    private void cancelVoice() {
        if (voicePending && voicePlayer != null) voicePlayer.cancel();
        voicePending = false;
    }
    private void schedulePreparationRetry(){
        recoveryFailures=Math.min(recoveryFailures+1,5);
        long delay=Math.min(300_000L,30_000L << Math.min(recoveryFailures-1,4));
        nextPrepareAt=SystemClock.uptimeMillis()+delay;
    }
    private void recoveryStatus(String state,String text,boolean wanted){
        lastShown=null;
        String title=switch(state){
            case "WAIT_SHIZUKU" -> "已暂停 · Shizuku 未运行";
            case "WAIT_UNLOCK" -> "已暂停 · 等待解锁";
            case "WAIT_SETUP" -> "已暂停 · 检查设置";
            case "CONNECT_VOICE" -> "正在连接本人音色";
            case "WAIT_RETRY" -> "未就绪 · 声音准备失败";
            case "PREPARING" -> "正在准备本人音色";
            case "OFF" -> "代接已关闭";
            default -> "暂未待命";
        };
        postState(state,title,text,wanted,false);
    }
    private void superviseRecovery(){
        if(liveService!=this)return;
        long now=SystemClock.uptimeMillis();
        if(now<nextRecoveryCheckAt)return;
        nextRecoveryCheckAt=now+3000;
        boolean wanted=recoveryWanted(this);
        AutoRecoveryPolicy.Inputs r=new AutoRecoveryPolicy.Inputs();
        r.wanted=wanted;r.test=testMode;r.active=flow.isEnabled();r.preparing=modelPreparing;
        r.voiceRequired=voicePlayer!=null;r.voiceReady=!r.voiceRequired||OwnVoicePlayer.ready();
        if(!wanted||r.test||r.active||r.preparing){
            AutoRecoveryPolicy.Action action=AutoRecoveryPolicy.next(r);
            if(action==AutoRecoveryPolicy.Action.RUNNING)showLive();
            else if(action==AutoRecoveryPolicy.Action.PREPARING)recoveryStatus("PREPARING","正在准备本人声音，暂不接听。",true);
            else if(!wanted)recoveryStatus("OFF","",false);
            return;
        }
        try{
            AssistantConfig config=AssistantConfig.load(this);
            RoleManager roles=getSystemService(RoleManager.class);
            r.setupReady=hasPhoneStatePermission(this)&&checkSelfPermission(Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED
                    &&roles!=null&&roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)&&config.ready()&&(!config.ownVoice||config.voiceReady());
            KeyguardManager lock=getSystemService(KeyguardManager.class);
            r.unlocked=lock!=null&&!lock.isKeyguardLocked();
            TelephonyManager phone=getSystemService(TelephonyManager.class);
            r.callIdle=Boolean.FALSE.equals(readSystemCallActive())&&phone!=null&&phone.getCallState()==TelephonyManager.CALL_STATE_IDLE;
            configuredVoice=config.ownVoice;
            r.voiceRequired=config.ownVoice;r.voiceReady=!config.ownVoice||OwnVoicePlayer.ready();
            try{r.shizukuRunning=Shizuku.pingBinder();}catch(RuntimeException ignored){r.shizukuRunning=false;}
            r.retryDue=now>=nextPrepareAt;
            switch(AutoRecoveryPolicy.next(r)){
                case WAIT_SETUP->recoveryStatus("WAIT_SETUP","代接已暂停：请打开应用检查权限和配置。",true);
                case WAIT_UNLOCK->recoveryStatus("WAIT_UNLOCK","代接已暂停：解锁手机后会继续尝试恢复。",true);
                case WAIT_CALL->recoveryStatus("WAIT_CALL","代接已暂停：通话结束后会继续尝试恢复。",true);
                case WAIT_SHIZUKU->recoveryStatus("WAIT_SHIZUKU","代接已暂停：等待 Shizuku 启动，可打开应用查看。",true);
                case CONNECT_VOICE->{recoveryStatus("CONNECT_VOICE","正在自动重连本人声音，暂不接听。",true);OwnVoicePlayer.connect(this,false);}
                case WAIT_RETRY->recoveryStatus("WAIT_RETRY","声音准备未完成，稍后会自动重试。",true);
                case ARM->{
                    recoveryStatus("PREPARING","正在准备本人声音，暂不接听。",true);
                    nextPrepareAt=now+30_000;
                    enable(true,false,false);
                    if(!flow.isEnabled()&&!modelPreparing)schedulePreparationRetry();
                }
                default->{}
            }
        }catch(Exception ignored){
            recoveryStatus("WAIT_SETUP","代接已暂停：请打开应用检查配置或手机权限。",true);
        }
    }
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            drive();
            superviseRecovery();
            if (liveService == CallAccessibilityService.this) {
                handler.removeCallbacks(this);
                handler.postDelayed(this, flow.isEnabled() ? 100 : 1000);
            }
        }
    };

    public static boolean isAutoReplyEnabled() { return autoReplyEnabled; }
    public static AutoReplyFlow.Stage getReplyStage() { return replyStage; }
    public static AutoReplyFlow.Failure getReplyFailure() { return replyFailure; }

    /** Daily auto recovery is separately controlled by the explicit persistent switch. */
    public static boolean isTestMode() { return liveService != null && liveService.testMode; }
    public static boolean isCloudTestMode() { return liveService != null && liveService.testMode && !liveService.fixedTestMode; }
    public static void startSingleTest() { enable(true, true, true); }
    public static void startSingleCloudTest() { enable(true, true, false); }
    public static void setAutoReplyEnabled(boolean enabled) { enable(enabled, false, false); }
    private static void enable(boolean enabled, boolean test, boolean fixed) {
        CallAccessibilityService service = liveService;
        if (service == null || Looper.myLooper() != Looper.getMainLooper()) return;
        service.finishAttempt("代接已停止");
        service.lastShown=null;
        service.generation++; service.incomingCallGate.reset(); service.cancelLlm();
        UnknownCallScreeningService.clearAuthorization();
        service.flow.disable(); service.releaseModel();
        service.testMode = test; service.fixedTestMode = fixed; service.testSawCall = false;
        if (enabled && hasPhoneStatePermission(service)) {
            clearDiagnostics();
            try {
                AssistantConfig config = AssistantConfig.load(service);
                service.configuredVoice=!fixed && config.ownVoice;
                RoleManager roles = service.getSystemService(RoleManager.class);
                if ((!fixed && !config.ready()) || (!test && (service.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                        != PackageManager.PERMISSION_GRANTED || roles == null || !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)))) {
                    lastFailure = "SETUP_REQUIRED";
                } else if (!fixed && config.ownVoice && (!config.voiceReady() || !OwnVoicePlayer.ready())) {
                    lastFailure = "VOICE_SETUP_REQUIRED";
                } else {
                    // Samsung may retain the previous call hierarchy while the system is idle.
                    // Arming is for the next call; never derive the initial claim from that tree.
                    if (!Boolean.FALSE.equals(service.readSystemCallActive())) {
                        lastFailure = "CALL_IN_PROGRESS";
                        service.publish();
                        return;
                    }
                    service.replyEngine = new DeepSeekReplyEngine(config, test && fixed);
                    service.flow.setExternalVoice(!fixed && config.ownVoice);
                    service.flow.setInitialSilenceGreeting(fixed?"":TelephonePrompt.SILENCE_GREETING);
                    if (!fixed && config.ownVoice) {
                        service.voicePlayer = new OwnVoicePlayer(config);
                        modelPreparing = true;
                        final long ticket = service.generation;
                        service.voicePlayer.prepare((prepared, code) -> service.handler.post(() -> {
                            if (service.generation != ticket || liveService != service) return;
                            modelPreparing = false;
                            if (!prepared || !OwnVoicePlayer.ready() || !Boolean.FALSE.equals(service.readSystemCallActive())) {
                                lastFailure = !prepared ? code : !OwnVoicePlayer.ready()?"VOICE_DISCONNECTED":"CALL_IN_PROGRESS";
                                if(!prepared)lastVoiceFailure=code;
                                service.schedulePreparationRetry();
                                service.releaseModel(); service.publish(); return;
                            }
                            service.recoveryFailures=0;service.nextPrepareAt=0;
                            service.testDeadline = SystemClock.uptimeMillis() + 120000;
                            service.flow.enable(new AutoReplyFlow.Snapshot(), SystemClock.uptimeMillis());
                            service.publish();
                        }));
                    } else {
                        service.testDeadline = SystemClock.uptimeMillis() + 120000;
                        service.flow.enable(new AutoReplyFlow.Snapshot(), SystemClock.uptimeMillis());
                    }
                }
            } catch (Exception failure) { lastFailure = "CONFIG"; }
        }
        service.publish(); service.handler.removeCallbacks(service.tick); service.handler.post(service.tick);
    }
    public static boolean isServiceConnected() {
        return serviceConnected;
    }

    public static CallStateModel.CallState getLastObservedCallState() {
        return lastObservedCallState;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        reset();
        liveService = this;
        AnswerReports.recover(this);
        if(recoveryWanted(this))AnswerStandbyService.sync(this);
        serviceConnected = true;
        Shizuku.addBinderReceivedListenerSticky(recoveryBinder);
        nextRecoveryCheckAt=0;
        handler.post(tick);
        Log.i(TAG, "AccessibilityService connected.");
    }

    @Override
    public boolean onUnbind(Intent intent) {
        reset();
        Log.i(TAG, "AccessibilityService unbound.");
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        reset();
        Log.i(TAG, "AccessibilityService destroyed.");
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }

        CharSequence eventPkg = event.getPackageName();
        if (diagnosticEventsExpanded && SendEventDiagnostics.shouldExpand(flow.isEnabled(), flow.getStage())) {
            boolean knownSource = CallPackagePolicy.isAllowedPackage(eventPkg)
                    || "com.android.systemui".contentEquals(eventPkg == null ? "" : eventPkg);
            boolean toast = knownSource && "android.widget.Toast".contentEquals(
                    event.getClassName() == null ? "" : event.getClassName());
            Log.i(TAG, "SendEventTrace " + sendEventDiagnostics.record(eventPkg, event.getEventType(), toast, () -> {
                for (CharSequence text : event.getText()) {
                    if (SpeechBusyNotice.matchesText(text)) return true;
                }
                return false;
            }));
        }
        if (eventPkg == null || !isAllowedPackage(eventPkg.toString())) {
            return;
        }

        boolean notificationEvent = event.getEventType() == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED;
        boolean windowStateEvent = event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        boolean toastClass = "android.widget.Toast".contentEquals(
                event.getClassName() == null ? "" : event.getClassName());
        boolean notificationData = event.getParcelableData() != null;
        boolean transientNotice = SpeechBusyNotice.isTransientNotice(notificationEvent, windowStateEvent,
                event.getClassName(), notificationData);
        boolean matched = false;
        if (transientNotice && flow.isEnabled()) {
            for (CharSequence text : event.getText()) {
                if (SpeechBusyNotice.matches(eventPkg, true, text)) {
                    matched = true;
                    boolean accepted = Boolean.TRUE.equals(readSystemCallActive())
                            && flow.speechRejected(SamsungCallUi.read(phoneRoot(), true,
                            flow.getReplyText()), event.getEventTime(), SystemClock.uptimeMillis());
                    Log.i(TAG, "SpeechBusyNotice accepted=" + accepted);
                    publish();
                    break;
                }
            }
        }
        if (flow.isEnabled() && (notificationEvent || windowStateEvent)
                && (flow.getStage() == AutoReplyFlow.Stage.VERIFY_SENT
                || flow.getStage() == AutoReplyFlow.Stage.WAIT_SPEECH)) {
            long age = SystemClock.uptimeMillis() - event.getEventTime();
            Log.i(TAG, "SpeechNoticeEvent kind=" + (notificationEvent ? "NOTIFICATION" : "WINDOW_STATE")
                    + " toast_class=" + toastClass + " notification_data=" + notificationData
                    + " eligible=" + transientNotice + " matched=" + matched
                    + " age_ms=" + Math.min(60_001, Math.max(-1, age)));
        }
        drive();
    }

    @Override
    public void onInterrupt() {
        finishAttempt("无障碍服务中断");
        generation++;
        incomingCallGate.reset();
        cancelLlm();
        releaseModel();
        flow.disable();
        publish();
        Log.i(TAG, "AccessibilityService interrupted.");
    }

    private void reset() {
        finishAttempt("无障碍服务断开");
        lastShown=null;lastRecoveryNotice="";
        Shizuku.removeBinderReceivedListener(recoveryBinder);
        generation++;
        incomingCallGate.reset();
        cancelLlm();
        releaseModel();
        flow.disable();
        handler.removeCallbacks(tick);
        if (liveService == this) liveService = null;
        serviceConnected = false;
        recoveryState=recoveryWanted(this)?"WAIT_ACCESSIBILITY":"OFF";
        RecoveryNotice.update(this,recoveryWanted(this),"无障碍服务已断开，打开应用检查设置。");
        lastObservedCallState = CallStateModel.CallState.IDLE;
        systemCallActive = null;
        callLifecycle = new CallLifecycle();
        diagnosticScreen = new AutoReplyFlow.Snapshot();
        windowObservation = WindowObservation.UNOBSERVED;
        clearDiagnostics();
        publish();
    }

    private void publish() {
        updateDiagnosticEventScope();
        autoReplyEnabled = flow.isEnabled();
        replyStage = flow.getStage();
        replyFailure = flow.getFailure();
        if(attempt!=null && replyStage==AutoReplyFlow.Stage.FAILED && attempt.fault.isEmpty()){
            if(!lastVoiceFailure.isEmpty())attempt.fault=AnswerProgress.issue(lastVoiceFailure);
            else if(attempt.textActive)attempt.fault=attempt.pending?"回复未确认播完":"本通代接中断";
        }
        if(!flow.isEnabled() && attempt!=null)finishAttempt(lastFailure.isEmpty()?"代接中断":AnswerProgress.issue(lastFailure));
        if(!flow.isEnabled() && liveService==this && !testMode && "RUNNING".equals(recoveryState)){
            recoveryStatus("WAIT_SETUP","代接已停止，正在复查连接。",recoveryWanted(this));
            nextRecoveryCheckAt=0;
        }
        showLive();
        writeDebugState();
        diagnosticInputReady = diagnosticScreen.inputReady;
        diagnosticInputMatches = diagnosticScreen.inputMatchesReply;
        diagnosticSubmitReady = diagnosticScreen.submitReady;
        String diagnostic = ReplyDiagnostics.describe(replyStage, replyFailure, diagnosticScreen,
                generationRequestCount, generationResponseCount, sentReplyCount);
        if (!diagnostic.equals(lastDiagnostic)) {
            lastDiagnostic = diagnostic;
            Log.i(TAG, "FlowDiagnostic " + diagnostic);
        }
    }

    private void writeDebugState() {
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        AtomicFile file = new AtomicFile(new File(getCacheDir(), "call-status.json"));
        FileOutputStream out = null;
        try {
            String value = new JSONObject().put("connected", serviceConnected).put("enabled", flow.isEnabled())
                    .put("recoveryWanted",recoveryWanted(this)).put("recoveryState",recoveryState)
                    .put("test", testMode).put("stage", flow.getStage().name()).put("failure", flow.getFailure().name())
                    .put("testMode", !testMode ? "NONE" : fixedTestMode ? "FIXED" : "DEEPSEEK")
                    .put("lastError", lastFailure).put("window", windowObservation.name())
                    .put("systemCall", systemCallActive == null ? JSONObject.NULL : systemCallActive)
                    .put("ringSeen", testSawCall).put("heard", observedSpeechCount)
                    .put("classification", UnknownCallScreeningService.status())
                    .put("requests", generationRequestCount).put("responses", generationResponseCount)
                    .put("submitted", sentReplyCount).put("voiceError",lastVoiceFailure)
                    .put("voiceRecoveries",recoveredVoiceCount).put("liveTitle",currentTitle)
                    .put("textActive",attempt!=null && attempt.textActive)
                    .put("menuRetries",attempt==null?0:attempt.retries).toString();
            if (!value.equals(debugState)) {
                out = file.startWrite(); out.write(value.getBytes(StandardCharsets.UTF_8)); file.finishWrite(out); out = null;
                debugState = value;
            }
            String stage = flow.getStage().name();
            // Full window walks and synchronous snapshot writes delay menu taps and voice playback.
            // Daily calls retain the small status record. Capture UI metadata only for tests or failures.
            if (!testMode && flow.getStage()!=AutoReplyFlow.Stage.FAILED) {debugStage="";return;}
            if (!stage.equals(debugStage) || (flow.isEnabled() && Boolean.TRUE.equals(systemCallActive)
                    && SystemClock.uptimeMillis() - debugUiAt >= 1000)) {
                PhoneUiDebugSnapshot.write(this, phoneRoot(), stage); debugStage = stage; debugUiAt = SystemClock.uptimeMillis();
                if (flow.isEnabled() && Boolean.TRUE.equals(systemCallActive))
                    PhoneUiDebugSnapshot.writeStage(this, getWindows(), stage);
            }
        } catch (Exception ignored) { if (out != null) file.failWrite(out); }
    }

    private void updateDiagnosticEventScope() {
        boolean expand = Boolean.TRUE.equals(systemCallActive)
                && SendEventDiagnostics.shouldExpand(flow.isEnabled(), flow.getStage());
        if (expand == diagnosticEventsExpanded) return;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) {
            diagnosticEventsExpanded = false;
            sendEventDiagnostics.clear();
            return;
        }
        info.eventTypes = expand ? AccessibilityEvent.TYPES_ALL_MASK
                : AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                | AccessibilityEvent.TYPE_VIEW_FOCUSED | AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED;
        info.packageNames = expand ? null : new String[]{PKG_INCALLUI, PKG_TELEPHONYUI};
        try {
            setServiceInfo(info);
            diagnosticEventsExpanded = expand;
            sendEventDiagnostics.clear();
            Log.i(TAG, "SendEventScope expanded=" + expand);
        } catch (IllegalStateException | SecurityException exception) {
            Log.i(TAG, "SendEventScope update_failed=true");
            // On a failed scope change stop automation and let the next publish restore the filter.
            flow.disable();
        }
    }

    private void observeDiagnostic(AutoReplyFlow.Snapshot screen) {
        String identityDiagnostic = "available=" + AutoReplyFlow.hasRemoteIdentities(screen)
                + " observed=" + screen.remoteCount;
        if (!identityDiagnostic.equals(lastSpeechIdentityDiagnostic)) {
            lastSpeechIdentityDiagnostic = identityDiagnostic;
            Log.i(TAG, "SpeechIdentity " + identityDiagnostic);
        }
        // Retain only flags/counts. No node, bounds, greeting, caller or reply strings.
        diagnosticScreen = new AutoReplyFlow.Snapshot();
        diagnosticScreen.allowedWindow = screen.allowedWindow;
        diagnosticScreen.textCall = screen.textCall;
        diagnosticScreen.inputReady = screen.inputReady;
        diagnosticScreen.inputFocused = screen.inputFocused;
        diagnosticScreen.inputEmpty = screen.inputEmpty;
        diagnosticScreen.inputMatchesReply = screen.inputMatchesReply;
        diagnosticScreen.submitReady = screen.submitReady;
        diagnosticScreen.remoteCount = screen.remoteCount;
    }

    private Boolean readSystemCallActive() {
        if (!hasPhoneStatePermission(this)) return null;
        try {
            TelecomManager telecom = getSystemService(TelecomManager.class);
            return telecom == null ? null : telecom.isInCall();
        } catch (SecurityException | IllegalStateException exception) {
            return null;
        }
    }

    private Boolean readSystemRinging() {
        if (!hasPhoneStatePermission(this)) return null;
        try {
            TelephonyManager telephony = getSystemService(TelephonyManager.class);
            int sim = SubscriptionManager.getDefaultVoiceSubscriptionId();
            return telephony == null || !SubscriptionManager.isValidSubscriptionId(sim) ? null
                    : telephony.createForSubscriptionId(sim).getCallStateForSubscription() == TelephonyManager.CALL_STATE_RINGING;
        } catch (SecurityException | IllegalStateException | UnsupportedOperationException exception) {
            return null;
        }
    }

    private AccessibilityNodeInfo phoneRoot() {
        AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
        if (SamsungCallUi.trusted(activeRoot)) return activeRoot;
        AccessibilityNodeInfo selected = null;
        int layer = Integer.MIN_VALUE;
        for (AccessibilityWindowInfo window : getWindows()) {
            AccessibilityNodeInfo root = window.getRoot();
            if (SamsungCallUi.trusted(root) && root.isVisibleToUser() && window.getLayer() > layer) {
                selected = root; layer = window.getLayer();
            }
        }
        if (selected != null) for (AccessibilityWindowInfo window : getWindows()) {
            if ((window.isActive() || window.isFocused()) && window.getLayer() > layer
                    && window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                AccessibilityNodeInfo root = window.getRoot();
                if (!SamsungCallUi.trusted(root)) return null;
            }
        }
        return selected;
    }

    private void drive() {
        if (driving || liveService != this) return;
        driving = true;
        try {
            // Never accept a new call with the required audio path already dead.
            if(voicePlayer!=null&&(flow.isEnabled()||modelPreparing)&&!OwnVoicePlayer.ready()){
                generation++;incomingCallGate.reset();UnknownCallScreeningService.clearAuthorization();
                cancelLlm();releaseModel();flow.disable();testMode=false;fixedTestMode=false;
                lastFailure=lastVoiceFailure="VOICE_DISCONNECTED";nextRecoveryCheckAt=0;
                finishAttempt("本人音色通道断开");
                recoveryStatus("CONNECT_VOICE","本人音色断开，暂不接听。",recoveryWanted(this));
                publish();return;
            }
            systemCallActive = readSystemCallActive();
            if (testMode && flow.isEnabled() && SystemClock.uptimeMillis() >= testDeadline) {
                lastFailure = "TEST_TIMEOUT"; setAutoReplyEnabled(false); return;
            }
            boolean idle = callLifecycle.observe(systemCallActive, SystemClock.uptimeMillis());
            inputTrace.systemState(systemCallActive, idle);
            if (systemCallActive == null && flow.isEnabled()) {
                incomingCallGate.reset();
                generation++;
                cancelLlm();
                cancelVoice();
                releaseModel();
                flow.disable();
            }
            if (idle) {
                incomingCallGate.reset();
                observeDiagnostic(new AutoReplyFlow.Snapshot());
                AutoReplyFlow.Failure endedFailure=flow.getFailure();
                finishAttempt("");
                boolean claimed = flow.confirmCallEnded();
                if (claimed) { generation++; UnknownCallScreeningService.clearAuthorization(); }
                cancelVoice();
                if (testMode && (testSawCall || claimed)) {
                    lastFailure = endedFailure!=AutoReplyFlow.Failure.NONE?"TEST_"+endedFailure.name()
                            : fixedTestMode?(sentReplyCount>0?"TEST_SUBMITTED":"TEST_ENDED")
                            :(generationResponseCount>0?"CLOUD_TEST_COMPLETED":"CLOUD_TEST_ENDED");
                    setAutoReplyEnabled(false); return;
                }
                cancelLlm();
                if (lastObservedCallState != CallStateModel.CallState.IDLE) {
                    lastObservedCallState = CallStateModel.CallState.ENDED;
                }
                // A retained text-call hierarchy cannot revive a call the system ended.
                windowObservation = WindowObservation.SYSTEM_IDLE;
                publish();
                return;
            }
            if (Boolean.FALSE.equals(systemCallActive)) {
                incomingCallGate.reset();
                // Await stable idle without acting on a hierarchy retained after hangup.
                publish();
                return;
            }
            AccessibilityNodeInfo root = phoneRoot();
            if (SamsungCallUi.trusted(root)) {
                Set<String> ids = extractVisibleKnownViewIds(root);
                windowObservation = CallStateModel.determineState(ids) == CallStateModel.CallState.IDLE
                        ? WindowObservation.PHONE_NO_CONTROLS : WindowObservation.CALL_VISIBLE;
                lastObservedCallState = CallStateModel.lastObserved(lastObservedCallState, ids);
            } else {
                windowObservation = root == null ? WindowObservation.NO_WINDOW : WindowObservation.OTHER_APP;
            }
            AutoReplyFlow.Snapshot screen = SamsungCallUi.read(root, flow.isEnabled(), flow.getReplyText(),
                    flow.getOwnedDraft());
            inputTrace.observe(flow.isEnabled(), flow.getStage(), screen);
            if (flow.isEnabled() && flow.getStage() == AutoReplyFlow.Stage.WAIT_INCOMING) {
                // Hide the incoming trigger until fresh UI and system proof survive the delay.
                Boolean ringing = readSystemRinging();
                if (Boolean.TRUE.equals(ringing)) testSawCall = true;
                if(!testMode&&!prerequisites)screen.incoming=false;
                if (!testMode && !UnknownCallScreeningService.mayAnswer()) screen.incoming = false;
                screen.incoming = incomingCallGate.observe(true, ringing, screen,
                        SystemClock.uptimeMillis());
            } else {
                incomingCallGate.reset();
            }
            observeDiagnostic(screen);
            if (screen.allowedWindow && screen.textCall) observedSpeechCount = screen.remoteCount;
            AutoReplyFlow.Stage before = flow.getStage();
            boolean wasGreeting=flow.openingPending();
            AutoReplyFlow.Action action = flow.step(screen, SystemClock.uptimeMillis());
            if(attempt!=null){
                if(screen.ended || flow.getStage()==AutoReplyFlow.Stage.WAIT_INCOMING)finishAttempt("");
                else{
                    attempt.observe(flow.getStage(),screen.connected,screen.textCall,screen.remoteCount>0);
                    attempt.retries=flow.menuRetries();
                    if(action==AutoReplyFlow.Action.REQUEST_REPLY)attempt.pending=false;
                }
            }
            if (before != AutoReplyFlow.Stage.WAIT_INCOMING
                    && flow.getStage() == AutoReplyFlow.Stage.WAIT_INCOMING) generation++;
            if ((before == AutoReplyFlow.Stage.VERIFY_SENT || before == AutoReplyFlow.Stage.WAIT_SPEECH)
                    && (flow.getStage() == AutoReplyFlow.Stage.WAIT_REMOTE
                    || flow.getStage() == AutoReplyFlow.Stage.WAIT_END)) {
                sentReplyCount++;
                if(attempt!=null)attempt.submitted(wasGreeting,!lastFailure.isEmpty());
                if (testMode && fixedTestMode) {
                    lastFailure = "TEST_SUBMITTED";
                    setAutoReplyEnabled(false);
                    return;
                }
            }
            if (before == AutoReplyFlow.Stage.WAIT_LLM && flow.getStage() == AutoReplyFlow.Stage.FAILED
                    && flow.getFailure() == AutoReplyFlow.Failure.TIMEOUT) {
                lastFailure = "TIMEOUT";
                Log.w(TAG, "GenerationError " + ReplyDiagnostics.generationError(lastFailure, false));
                flow.disable();
                releaseModel();
            }
            if(before==AutoReplyFlow.Stage.WAIT_VOICE&&flow.getStage()==AutoReplyFlow.Stage.FAILED
                    &&flow.getFailure()==AutoReplyFlow.Failure.TIMEOUT){
                lastVoiceFailure=lastFailure="VOICE_STAGE_TIMEOUT";
                Log.i(TAG,"VoiceDelivery code=VOICE_STAGE_TIMEOUT played=false recovery=false");
            }
            if (before==AutoReplyFlow.Stage.WAIT_LLM && action==AutoReplyFlow.Action.PLAY_VOICE
                    && AutoReplyFlow.REPEAT.equals(flow.getReplyText())){
                lastFailure="NETWORK_TIMEOUT";
                Log.i(TAG,"GenerationRecovery code=NETWORK_TIMEOUT cached=true");
            }
            if (flow.getStage() != AutoReplyFlow.Stage.WAIT_LLM) cancelLlm();
            if (flow.getStage() != AutoReplyFlow.Stage.WAIT_VOICE) cancelVoice();
            publish();
            if (action != AutoReplyFlow.Action.NONE) execute(action, screen);
            publish();
        } finally {
            driving = false;
        }
    }

    private void execute(AutoReplyFlow.Action action, AutoReplyFlow.Snapshot observed) {
        if(action==AutoReplyFlow.Action.ANSWER&&voicePlayer!=null&&!OwnVoicePlayer.ready()){
            lastFailure=lastVoiceFailure="VOICE_DISCONNECTED";flow.actionResult(false,SystemClock.uptimeMillis());return;
        }
        if (!Boolean.TRUE.equals(readSystemCallActive())) {
            flow.actionResult(false, SystemClock.uptimeMillis());
            return;
        }
        if (action == AutoReplyFlow.Action.REQUEST_REPLY) {
            requestReply();
            return;
        }
        // Re-read immediately before an effect. Never act on a stored AccessibilityNodeInfo.
        AccessibilityNodeInfo root = phoneRoot();
        AutoReplyFlow.Snapshot fresh = SamsungCallUi.read(root, true, flow.getReplyText(), flow.getOwnedDraft());
        if (!fresh.allowedWindow || fresh.ended || !flow.isEnabled()) {
            flow.actionResult(false, SystemClock.uptimeMillis());
            return;
        }
        if (action == AutoReplyFlow.Action.PLAY_VOICE) {
            if (!fresh.textCall || !fresh.inputReady || !fresh.inputEmpty || voicePlayer == null
                    || flow.getStage() != AutoReplyFlow.Stage.WAIT_VOICE || voicePending) {
                flow.voiceResult(false, SystemClock.uptimeMillis()); return;
            }
            final long ticket = generation;
            final long recordCallAt=replyHistoryCallAt;
            final String requestedText=flow.getReplyText();
            final boolean opening=flow.openingPending();
            if(attempt!=null)attempt.pending=true;
            voicePending = true;
            voicePlayer.play(requestedText, (played, code, spoken) -> {
                String delivered=spoken==null?requestedText:spoken;
                if(played&&AutoReplyFlow.isValidReply(delivered)){
                    long now=System.currentTimeMillis();
                    ReplyHistory.append(this,recordCallAt>0?recordCallAt:now,now,delivered,!code.isEmpty());
                }
                handler.post(() -> {
                if (ticket != generation || liveService != this || !voicePending
                        || !flow.isEnabled() || flow.getStage() != AutoReplyFlow.Stage.WAIT_VOICE) return;
                voicePending = false;
                if (!Boolean.TRUE.equals(readSystemCallActive())) { cancelVoice(); drive(); return; }
                boolean recovered=played&&!code.isEmpty();
                if(!code.isEmpty())lastVoiceFailure=code;
                Log.i(TAG,"VoiceDelivery code="+(code.isEmpty()?"OK":code)+" played="+played+" recovery="+recovered);
                flow.voiceResult(played, spoken, SystemClock.uptimeMillis());
                if(attempt!=null){
                    if(played && flow.getStage()==AutoReplyFlow.Stage.WAIT_REMOTE){
                        boolean notice=recovered||AutoReplyFlow.REPEAT.equals(requestedText);
                        attempt.submitted(opening,notice);
                        attempt.fault=notice?AnswerProgress.issue(recovered?code:lastFailure):"";
                    }else attempt.fault=AnswerProgress.issue(code.isEmpty()?"VOICE_PLAYBACK":code);
                }
                if(recovered)recoveredVoiceCount++;
                if (played && flow.getStage() == AutoReplyFlow.Stage.WAIT_REMOTE) sentReplyCount++;
                else lastFailure = code.isEmpty() ? "VOICE_TIMEOUT" : code;
                publish(); drive();
                });
            });
            return;
        }
        boolean accepted = false;
        if (action == AutoReplyFlow.Action.ANSWER) {
            if (!testMode && (!checkSetup() || replyEngine==null || !replyEngine.isReady(this)
                    || !UnknownCallScreeningService.mayAnswer())) {
                flow.actionResult(false, SystemClock.uptimeMillis()); return;
            }
            clearDiagnostics();
            accepted = incomingCallGate.dispatch(readSystemRinging(), fresh, SystemClock.uptimeMillis(),
                    () -> inputTrace.dispatch(action, () -> performGlobalAction(GLOBAL_ACTION_KEYCODE_HEADSETHOOK)));
            Log.i(TAG, "AnswerAction method=HEADSETHOOK accepted=" + accepted);
            if (accepted) {
                replyHistoryCallAt=System.currentTimeMillis();UnknownCallScreeningService.clearAuthorization();
                if(!testMode){
                    attempt=new AnswerProgress(replyHistoryCallAt,voicePlayer!=null);
                    AnswerReports.begin(this,replyHistoryCallAt);
                }
            }
            if (accepted && testMode && !fixedTestMode) testDeadline=SystemClock.uptimeMillis()+300000;
        } else if (action == AutoReplyFlow.Action.CLEAR_DRAFT) {
            AccessibilityNodeInfo input = SamsungCallUi.unique(root, CallStateModel.ID_TEXT_MESSAGE_EDIT);
            if (input != null && flow.canClearDraft(fresh)) {
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
                accepted = inputTrace.dispatch(action,
                        () -> input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args));
            }
        } else if (action == AutoReplyFlow.Action.SET_REPLY || action == AutoReplyFlow.Action.FOCUS_INPUT) {
            AccessibilityNodeInfo input = SamsungCallUi.unique(root, CallStateModel.ID_TEXT_MESSAGE_EDIT);
            if (fresh.textCall && fresh.inputReady && fresh.inputEmpty && input != null) {
                if (action == AutoReplyFlow.Action.FOCUS_INPUT) {
                    accepted = SamsungCallUi.supports(input, AccessibilityNodeInfo.ACTION_FOCUS)
                            && inputTrace.dispatch(action, () -> input.performAction(AccessibilityNodeInfo.ACTION_FOCUS));
                } else if (fresh.inputFocused) {
                    Bundle args = new Bundle();
                    args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            flow.getReplyText());
                    accepted = inputTrace.dispatch(action,
                            () -> input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args));
                }
            }
        } else if (action == AutoReplyFlow.Action.SEND_REPLY) {
            AccessibilityNodeInfo target = SamsungCallUi.buttonTarget(root, action);
            if (target != null) {
                try {
                    accepted = ReplySendController.dispatch(fresh, observed.replyCount,
                            () -> inputTrace.dispatch(action, () -> target.performAction(AccessibilityNodeInfo.ACTION_CLICK)));
                } catch (IllegalStateException exception) {
                    accepted = false;
                }
            }
            Log.i(TAG, "SendAction method=ACCESSIBILITY_CLICK accepted=" + accepted);
        } else if (action == AutoReplyFlow.Action.OPEN_ASSIST || action == AutoReplyFlow.Action.OPEN_TEXT) {
            dispatchMenuTouch(action, fresh, SamsungCallUi.buttonTarget(root, action));
            return;
        }
        flow.actionResult(accepted, SystemClock.uptimeMillis());
    }

    private void dispatchMenuTouch(AutoReplyFlow.Action action, AutoReplyFlow.Snapshot fresh,
                                   AccessibilityNodeInfo target) {
        final CallMenuController.GestureCompletion completion =
                new CallMenuController.GestureCompletion(action, generation);
        boolean scheduled = false;
        // buttonTarget already checks unique ID/label, visibility, clickability and root bounds.
        if (target != null && (!flow.retryingMenu(action) || (fresh.connected
                && !(action==AutoReplyFlow.Action.OPEN_ASSIST && fresh.textOptionReady)))) {
            Rect bounds = SamsungCallUi.bounds(target);
            scheduled = CallMenuController.dispatchTouch(action, fresh,
                    bounds.left, bounds.top, bounds.right, bounds.bottom, () -> {
                        Path path = new Path();
                        path.moveTo(bounds.exactCenterX(), bounds.exactCenterY());
                        GestureDescription gesture = new GestureDescription.Builder()
                                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80)).build();
                        return inputTrace.dispatch(action, () -> dispatchGesture(gesture,
                                new GestureResultCallback() {
                                    @Override public void onCompleted(GestureDescription description) {
                                        finishMenuTouch(action, completion, true);
                                    }
                                    @Override public void onCancelled(GestureDescription description) {
                                        finishMenuTouch(action, completion, false);
                                    }
                                }, handler));
                    });
        }
        Log.i(TAG, "MenuTouch action=" + action.name() + " phase=SCHEDULED accepted=" + scheduled);
        // A queued gesture is not completion. Keep the flow pending until its callback.
        if (!scheduled) flow.actionResult(false, SystemClock.uptimeMillis());
    }

    private void finishMenuTouch(AutoReplyFlow.Action action,
                                 CallMenuController.GestureCompletion completion, boolean completed) {
        boolean applied = completion.accept(generation, liveService == this && flow.isEnabled(),
                flow.getStage(), readSystemCallActive());
        Log.i(TAG, "MenuTouch action=" + action.name() + " phase=" + (completed ? "COMPLETED" : "CANCELLED")
                + " applied=" + applied);
        if (applied) {
            flow.actionResult(completed, SystemClock.uptimeMillis());
            publish();
            drive();
        }
    }

    private void requestReply() {
        AccessibilityNodeInfo root = phoneRoot();
        AutoReplyFlow.Snapshot fresh = SamsungCallUi.read(root, false);
        if (!Boolean.TRUE.equals(readSystemCallActive()) || !flow.isEnabled()
                || !fresh.allowedWindow || fresh.ended || !fresh.textCall
                || !fresh.inputReady || !fresh.inputEmpty) {
            flow.replyResult(null, SystemClock.uptimeMillis());
            return;
        }
        final ReplyRequest request;
        try { request = ReplyRequest.forAssistant(flow.getConversation()); }
        catch (IllegalArgumentException failure) {
            lastFailure = "CONTEXT_LIMIT".equals(failure.getMessage()) ? "CONTEXT_LIMIT" : "INVALID_RESPONSE";
            Log.w(TAG, "GenerationError " + ReplyDiagnostics.generationError(lastFailure, false));
            flow.disable(); releaseModel(); return;
        }
        final CallReplyGate.Ticket ticket = replyGate.start(generation, SystemClock.uptimeMillis());
        activeReply = ticket;
        generationRunning = true;
        lastFailure = "";
        pendingReplyStart = new Runnable() {
            private boolean deferredLogged;
            @Override public void run() {
                if (!replyGate.accepts(ticket, generation, SystemClock.uptimeMillis()) || liveService != CallAccessibilityService.this
                        || flow.getStage() != AutoReplyFlow.Stage.WAIT_LLM) return;
                drive();
                if (!replyGate.accepts(ticket, generation, SystemClock.uptimeMillis()) || flow.getStage() != AutoReplyFlow.Stage.WAIT_LLM) return;
                boolean started = replyEngine != null && replyEngine.generate(CallAccessibilityService.this, request,
                        (result, diagnostic) -> handler.post(() -> {
                    if (!replyGate.accepts(ticket, generation, SystemClock.uptimeMillis()) || liveService != CallAccessibilityService.this) {
                        Log.i(TAG, "GenerationDiscard id=" + request.diagnosticId + " reason=STALE_TICKET");
                        return;
                    }
                    drive();
                    if (!replyGate.accepts(ticket, generation, SystemClock.uptimeMillis())
                            || flow.getStage() != AutoReplyFlow.Stage.WAIT_LLM || !Boolean.TRUE.equals(readSystemCallActive())) {
                        Log.i(TAG, "GenerationDiscard id=" + request.diagnosticId + " reason=STATE_CHANGED stage=" + flow.getStage().name());
                        return;
                    }
                    lastFailure = diagnostic;
                    if (diagnostic.isEmpty()) {
                        Log.i(TAG, "GenerationResult id=" + request.diagnosticId + " disposition=MODEL_REPLY");
                        generationResponseCount++;
                        if(attempt!=null)attempt.pending=true;
                        flow.replyResult(result, SystemClock.uptimeMillis());
                    } else {
                        boolean recovered = false;
                        if (replyEngine != null && replyEngine.isReady(CallAccessibilityService.this)
                                && ReplyDiagnostics.isRecoverableGenerationError(diagnostic)) {
                            // This branch is a Chinese telephone assistant, not the upstream word game.
                            String notice=voicePlayer==null ? ReplyDiagnostics.recoveryNotice(diagnostic)
                                    : OwnVoicePlayer.RECOVERY_NOTICE;
                            flow.replyResult(notice, SystemClock.uptimeMillis());
                            recovered = flow.getStage() == AutoReplyFlow.Stage.WAIT_INPUT;
                        }
                        Log.w(TAG, "GenerationError " + ReplyDiagnostics.generationError(diagnostic, recovered));
                        Log.w(TAG, "GenerationResult id=" + request.diagnosticId + " "
                                + ReplyDiagnostics.generationError(diagnostic, recovered));
                        if (!recovered) {
                            flow.disable();
                            releaseModel();
                        }
                    }
                    cancelLlm();
                    publish();
                    drive();
                }));
                if (started) {
                    generationRequestCount++;
                    Log.i(TAG, "GenerationRequest id=" + request.diagnosticId + " requests=" + generationRequestCount);
                    pendingReplyStart = null;
                } else {
                    // A cancelled native call may still be draining. The flow's 30s deadline still applies.
                    if (!deferredLogged) {
                        deferredLogged = true;
                        Log.i(TAG, "GenerationDeferred id=" + request.diagnosticId + " reason=ENGINE_NOT_READY");
                    }
                    handler.postDelayed(this, 100);
                }
            }
        };
        handler.post(pendingReplyStart);
    }

    public static boolean isAllowedPackage(String packageName) {
        return CallPackagePolicy.isAllowedPackage(packageName);
    }

    private Set<String> extractVisibleKnownViewIds(AccessibilityNodeInfo root) {
        Set<String> foundIds = new HashSet<>();
        checkAndAddVisible(root, CallStateModel.ID_ANSWER_CONTAINER, foundIds);
        checkAndAddVisible(root, CallStateModel.ID_CALL_TIME, foundIds);
        checkAndAddVisible(root, CallStateModel.ID_AI_BUTTON, foundIds);
        checkAndAddVisible(root, CallStateModel.ID_TEXT_CALL_BUTTON, foundIds);
        checkAndAddVisible(root, CallStateModel.ID_TEXT_MESSAGE_EDIT, foundIds);
        checkAndAddVisible(root, CallStateModel.ID_CALL_ENDED, foundIds);
        return foundIds;
    }

    private void checkAndAddVisible(AccessibilityNodeInfo root, String viewId, Set<String> target) {
        if (SamsungCallUi.visible(root, viewId)) target.add(viewId);
    }
}
