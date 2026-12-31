package com.aicallagent.app.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.LinkedHashMap;

/** Pure state machine. Only the Android service executes returned actions. */
public final class AutoReplyFlow {
    public enum Action { NONE, ANSWER, OPEN_ASSIST, OPEN_TEXT, REQUEST_REPLY, FOCUS_INPUT, SET_REPLY, SEND_REPLY, CLEAR_DRAFT, PLAY_VOICE }
    public enum Stage {
        OFF, WAIT_INCOMING, WAIT_CONNECTED, WAIT_ASSIST, WAIT_TEXT, WAIT_TEXT_ACTIVE, WAIT_REMOTE,
        WAIT_LLM, WAIT_LLM_RETRY, WAIT_INPUT, VERIFY_INPUT, VERIFY_SENT, WAIT_SPEECH, VERIFY_DRAFT_CLEARED, WAIT_VOICE, FAILED, WAIT_END
    }
    public enum Failure { NONE, ACTION_REJECTED, TIMEOUT, EXISTING_INPUT, INPUT_CHANGED, LLM_FAILED,
        CONTEXT_LIMIT, SEND_REJECTED, SEND_UNCONFIRMED, SPEECH_BUSY_TIMEOUT }
    public static final class Snapshot {
        public boolean allowedWindow, incoming, connected, textCall, ended;
        public boolean assistReady, textOptionReady, inputReady, inputFocused;
        public boolean inputEmpty = true;
        public boolean inputMatchesReply, submitReady;
        public boolean inputMatchesOwnedDraft;
        public String remoteText = "", submitBounds = "", initialGreeting = "";
        public int remoteCount, replyCount;
        public final List<String> remoteMessages = new ArrayList<>();
        public final List<String> remoteIdentities = new ArrayList<>();

        public boolean isRinging() {
            return incoming && !connected && !textCall && remoteCount == 0;
        }
    }
    private static final long STEP_TIMEOUT = 15_000;
    public static final String REPEAT="刚才断了一下，能再说一遍吗？";
    private static final long CLOUD_LIMIT_MS=7000;
    private static final long MODEL_DEADLINE_MS=30_000;
    private static final int MAX_HISTORY = 32_000;
    private Stage stage = Stage.OFF;
    private Failure failure = Failure.NONE;
    private boolean enabled, callClaimed, pending, focusRequested;
    private long deadline, inputAt, remoteChangedAt, boundsChangedAt;
    private long sendAttemptAt, speechDeadline, retryAt;
    private long llmRetryAt;
    private boolean networkRetried;
    private String initialSilenceGreeting="";
    private long initialListenAt=-1;
    private boolean callerSpoke, silenceGreetingIssued, silenceGreetingPending;
    private boolean externalVoice;
    private int assistAttempts,textAttempts;
    private long menuRetryAt;
    public boolean openingPending(){return silenceGreetingPending;}
    public int menuRetries(){return Math.max(0,assistAttempts-1)+Math.max(0,textAttempts-1);}
    public boolean retryingMenu(Action action){
        return action==Action.OPEN_ASSIST?assistAttempts>1:action==Action.OPEN_TEXT&&textAttempts>1;
    }
    private Action openMenu(Action action,long now){
        if(action==Action.OPEN_ASSIST)assistAttempts++;else textAttempts++;
        menuRetryAt=now+1800;
        return issue(action,action==Action.OPEN_ASSIST?Stage.WAIT_TEXT:Stage.WAIT_TEXT_ACTIVE,now);
    }
    public void setExternalVoice(boolean value){if(enabled)throw new IllegalStateException("STOP_FIRST");externalVoice=value;}
    public void voiceResult(boolean played,long now){
        voiceResult(played,null,now);
    }
    public void voiceResult(boolean played,String spoken,long now){
        if(!enabled||stage!=Stage.WAIT_VOICE||!pending)return;
        pending=false;
        if(now>deadline){fail(Failure.TIMEOUT);return;}
        if(!played){fail(Failure.SEND_REJECTED);return;}
        if(spoken!=null){if(!isValidReply(spoken)){fail(Failure.LLM_FAILED);return;}replyText=spoken;}
        if(!remember("assistant",replyText))return;
        // Keep the measured quiet time for any new utterance queued while speaking.
        silenceGreetingPending=false;replyText="";requestText="";
        enter(Stage.WAIT_REMOTE,now);
    }

    /** Configure only while stopped. Empty disables proactive greeting for upstream/fixed tests. */
    public void setInitialSilenceGreeting(String value) {
        if(enabled)throw new IllegalStateException("STOP_FIRST");
        if(value==null||(!value.isEmpty()&&!isValidReply(value)))throw new IllegalArgumentException("GREETING");
        initialSilenceGreeting=value;
    }
    private String remoteBaseline = "", remoteCandidate = "", stableBounds = "";
    private int remoteCandidateCount, stableMillis = 700;
    private String requestText = "", replyText = "";
    // Memory only. Samsung can retain an app-written, unsent draft across hangup.
    // Keep ownership separate from conversation state until cleared or delivered.
    private String ownedDraft = "";
    public String getOwnedDraft() { return ownedDraft; }

    public boolean canClearDraft(Snapshot screen) {
        return enabled && callClaimed && stage == Stage.VERIFY_DRAFT_CLEARED
                && screen.allowedWindow && !screen.ended && screen.textCall
                && screen.inputReady && !screen.inputEmpty
                && !ownedDraft.isEmpty() && screen.inputMatchesOwnedDraft;
    }
    public String getRequestText() { return requestText; }
    public String getReplyText() { return replyText; }
    private int remoteBaselineCount, repliesBeforeSend;
    private int historyCharacters;
    private final List<CallConversation.Message> conversation = new ArrayList<>();
    private String queuedText = "", queuedLatest = "";
    private int queuedCount;
    private boolean awaitingIdentityBaseline;
    private String unfinishedTurn = "";
    private final Map<String, String> queuedMessages = new LinkedHashMap<>();
    private final Set<String> consumedRemoteIdentities = new HashSet<>();
    private final List<String> queuedIdentities = new ArrayList<>();
    private final Set<String> consumedRemoteTexts = new HashSet<>();
    private final List<String> queuedCanonicalTexts = new ArrayList<>();
    public List<CallConversation.Message> getConversation() {
        return Collections.unmodifiableList(new ArrayList<>(conversation));
    }

    private boolean remember(String role, String text) {
        if (historyCharacters + text.length() > MAX_HISTORY) { fail(Failure.CONTEXT_LIMIT); return false; }
        conversation.add(new CallConversation.Message(role, text));
        historyCharacters += text.length();
        return true;
    }

    public static boolean hasRemoteIdentities(Snapshot screen) {
        if (screen.remoteCount == 0 || screen.remoteMessages.size() != screen.remoteCount
                || screen.remoteIdentities.size() != screen.remoteCount) return false;
        Set<String> unique = new HashSet<>();
        for (String identity : screen.remoteIdentities) {
            if (identity == null || identity.isEmpty() || !unique.add(identity)) return false;
        }
        return true;
    }

    private static String canonicalTranscript(String text) {
        // Comparison only: preserve the original text sent to the LLM and internal punctuation.
        return text.trim().replaceAll("\\s+", " ").replaceAll("[.!?。！？…]+$", "").trim();
    }

    private void rememberVisibleTexts(Snapshot screen) {
        for (String message : screen.remoteMessages) {
            consumedRemoteTexts.add(canonicalTranscript(message));
        }
    }

    // Samsung sometimes expands the already dispatched greeting in the same row.
    // Accept only a strict textual extension of the last consumed row, never a redraw or scroll.
    private String lastRemoteId="";
    private final List<String> previousRows=new ArrayList<>();
    private void rememberRows(Snapshot screen){
        previousRows.clear();
        if(!externalVoice || screen.remoteCount!=screen.remoteMessages.size())return;
        for(String s:screen.remoteMessages)previousRows.add(canonicalTranscript(s));
    }

    // No IDs: when the viewport fills, count stops increasing. Require a forward overlap
    // anchored by the last consumed row and a genuinely new tail. A redraw is insufficient.
    private int firstAfterScroll(Snapshot screen){
        if(!externalVoice || screen.remoteCount!=screen.remoteMessages.size()
                || previousRows.isEmpty() || screen.remoteCount<2)return -1;
        int n=previousRows.size();
        for(int overlap=Math.min(n-1,screen.remoteCount-1);overlap>0;overlap--){
            boolean match=true;
            for(int i=0;i<overlap;i++){
                String s=previousRows.get(n-overlap+i);
                if(s.isEmpty() || !s.equals(canonicalTranscript(screen.remoteMessages.get(i)))){
                    match=false;break;
                }
            }
            if(match)return overlap;
        }
        return -1;
    }
    private void observeExtension(Snapshot screen, String latest, boolean identities){
        if(!externalVoice || remoteBaselineCount==0 || screen.remoteCount!=remoteBaselineCount
                || remoteBaseline.isEmpty() || !queuedMessages.isEmpty() && !queuedMessages.containsKey("extension"))return;
        if(identities && !lastRemoteId.equals(screen.remoteIdentities.get(screen.remoteCount-1)))return;
        if(!identities && previousRows.size()==screen.remoteCount && screen.remoteMessages.size()==screen.remoteCount)
            for(int i=0;i<screen.remoteCount-1;i++)
                if(!previousRows.get(i).equals(canonicalTranscript(screen.remoteMessages.get(i))))return;
        String prefix=canonicalTranscript(remoteBaseline);
        if(prefix.isEmpty() || !latest.startsWith(prefix) || consumedRemoteTexts.contains(canonicalTranscript(latest)))return;
        String more=latest.substring(prefix.length()).replaceFirst("^[\\s，,。！？!?…]+","");
        if(more.replaceAll("[\\p{P}\\s]+","").length()<2)return;
        queuedMessages.put("extension",more);
    }

    private void observeSpeech(Snapshot screen) {
        String latest = screen.remoteText.trim();
        if (latest.isEmpty()) return;
        boolean identities=hasRemoteIdentities(screen);
        int scrollStart=!identities && screen.remoteCount<=remoteBaselineCount ? firstAfterScroll(screen) : -1;
        if(scrollStart<0)observeExtension(screen,latest,identities);
        if (identities) {
            if (awaitingIdentityBaseline) {
                // Late metadata cannot establish which visible rows were already consumed.
                // Newly appended rows still belong to the caller, even if IDs arrived one poll late.
                int previous=externalVoice?Math.min(remoteBaselineCount,screen.remoteCount):screen.remoteCount;
                for(int i=0;i<previous;i++){
                    consumedRemoteIdentities.add(screen.remoteIdentities.get(i));
                    consumedRemoteTexts.add(canonicalTranscript(screen.remoteMessages.get(i)));
                }
                if(previous>0)lastRemoteId=screen.remoteIdentities.get(previous-1);
                awaitingIdentityBaseline = false;
            }
            for (int i = 0; i < screen.remoteCount; i++) {
                String identity = screen.remoteIdentities.get(i);
                String message = screen.remoteMessages.get(i).trim();
                if (!consumedRemoteIdentities.contains(identity) && !message.isEmpty()) {
                    String canonical = canonicalTranscript(message);
                    if (screen.remoteCount <= remoteBaselineCount && consumedRemoteTexts.contains(canonical)) {
                        consumedRemoteIdentities.add(identity);
                        continue;
                    }
                    String key = "id:" + identity;
                    // A pending row may also move before its request starts.
                    if (!queuedMessages.containsKey(key) && screen.remoteCount <= queuedCount
                            && queuedCanonicalTexts.contains(canonical)) {
                        consumedRemoteIdentities.add(identity);
                        continue;
                    }
                    queuedMessages.put(key, message);
                }
            }
        } else {
            if (screen.remoteCount <= remoteBaselineCount && scrollStart<0 && !queuedMessages.containsKey("extension")) return;
            if (screen.remoteMessages.size() == screen.remoteCount) {
                for (int i = scrollStart>=0 ? scrollStart : remoteBaselineCount; i < screen.remoteCount; i++) {
                    String message = screen.remoteMessages.get(i).trim();
                    if(scrollStart>=0 && consumedRemoteTexts.contains(canonicalTranscript(message)))continue;
                    if (!message.isEmpty()) queuedMessages.put("count:" + (i + 1), message);
                }
            } else if(screen.remoteCount>remoteBaselineCount) {
                queuedMessages.put("count:" + screen.remoteCount, latest);
            }
        }
        queuedIdentities.clear();
        queuedCanonicalTexts.clear();
        for (Map.Entry<String, String> entry : queuedMessages.entrySet()) {
            if (entry.getKey().startsWith("id:")) queuedIdentities.add(entry.getKey().substring(3));
            queuedCanonicalTexts.add(canonicalTranscript(entry.getValue()));
        }
        queuedText = String.join("\n", queuedMessages.values());
        if (!queuedText.isEmpty()) {
            queuedLatest = latest;
            queuedCount = screen.remoteCount;
        }
    }

    /** Track stability only. Queue consumption and reply dispatch still require WAIT_REMOTE. */
    private boolean candidateChanged(String text,long now) {
        if (text.equals(remoteCandidate) && remoteCandidateCount == queuedCount) return false;
        remoteCandidate = text;
        remoteCandidateCount = queuedCount;
        remoteChangedAt = now;
        stableMillis = externalVoice ? QuickPhrase.stableMillis(text) : 700;
        return true;
    }

    private void consumeQueued(Snapshot screen) {
        rememberRows(screen);
        remoteBaseline=queuedLatest;
        remoteBaselineCount=queuedCount;
        if(hasRemoteIdentities(screen) && screen.remoteCount==queuedCount){
            lastRemoteId=screen.remoteIdentities.get(queuedCount-1);
        } else lastRemoteId="";
        awaitingIdentityBaseline=lastRemoteId.isEmpty() && queuedIdentities.isEmpty();
        consumedRemoteIdentities.addAll(queuedIdentities);
        consumedRemoteTexts.addAll(queuedCanonicalTexts);
        consumedRemoteTexts.add(canonicalTranscript(queuedLatest));
        queuedIdentities.clear();
        queuedCanonicalTexts.clear();
        queuedMessages.clear();
        unfinishedTurn=queuedText=queuedLatest=remoteCandidate="";
    }

    /** Don't repeatedly discard a real answer for a standalone "喂?". Keep watching
     * the row until playback so that a following question can still supersede it. */
    private boolean lineCheckDuringAnswer(){
        if(!externalVoice || silenceGreetingPending || conversation.isEmpty() || QuickPhrase.match(queuedText)==null)
            return false;
        var question=conversation.get(conversation.size()-1);
        return "user".equals(question.role) && QuickPhrase.match(question.content)==null;
    }

    private void requeueUnansweredTurn(long now) {
        if(silenceGreetingPending){
            // The caller began speaking before the silence greeting was written. No user turn exists yet.
            silenceGreetingPending=false;pending=false;requestText=replyText=remoteCandidate="";
            focusRequested=false;enter(Stage.WAIT_REMOTE,now);return;
        }
        // No input effect has started. Replace the unanswered user entry on the next request.
        CallConversation.Message last = conversation.remove(conversation.size() - 1);
        historyCharacters -= last.content.length();
        unfinishedTurn = last.content;
        pending = false;
        requestText = replyText = remoteCandidate = "";
        focusRequested = false;
        enter(Stage.WAIT_REMOTE, now);
    }

    public Stage getStage() { return stage; }
    public Failure getFailure() { return failure; }
    public boolean isEnabled() { return enabled; }


    public void enable(Snapshot screen, long now) {
        enabled = true;
        clearTransient();
        // Keep the claim across an off/on toggle: another hook could hang up this call.
        if (callClaimed || (screen.allowedWindow && hasActiveCall(screen))) {
            callClaimed = true;
            stage = Stage.WAIT_END;
        } else {
            stage = Stage.WAIT_INCOMING;
        }
    }

    public void disable() {
        enabled = false;
        stage = Stage.OFF;
        clearTransient();
    }

    private boolean hasActiveCall(Snapshot screen) {
        return screen.connected || screen.textCall || screen.remoteCount > 0;
    }

    private boolean terminal() {
        return stage == Stage.FAILED || stage == Stage.WAIT_END;
    }

    private void clearTransient() {
        pending = false;
        focusRequested = false;
        failure = Failure.NONE;
        remoteBaseline = "";
        remoteCandidate = "";
        remoteCandidateCount = 0;
        stableBounds = "";
        remoteBaselineCount = 0;
        lastRemoteId="";
        previousRows.clear();
        requestText = "";
        replyText = "";
        conversation.clear();
        historyCharacters = 0;
        queuedText = "";
        queuedLatest = "";
        queuedCount = 0;
        unfinishedTurn = "";
        queuedMessages.clear();
        awaitingIdentityBaseline = false;
        consumedRemoteIdentities.clear();
        queuedIdentities.clear();
        consumedRemoteTexts.clear();
        queuedCanonicalTexts.clear();
        sendAttemptAt = speechDeadline = retryAt = 0;
        llmRetryAt = 0;
        networkRetried = false;
        initialListenAt=-1;callerSpoke=silenceGreetingIssued=silenceGreetingPending=false;
        assistAttempts=textAttempts=0;menuRetryAt=0;
    }

    private void releaseCall() {
        callClaimed = false;
        clearTransient();
        stage = enabled ? Stage.WAIT_INCOMING : Stage.OFF;
    }

    /** Only call with positive end evidence: an ended UI or confirmed system idle. */
    public boolean confirmCallEnded() {
        boolean claimed = callClaimed;
        releaseCall();
        return claimed;
    }

    private void enter(Stage next, long now) {
        stage = next;
        deadline = next == Stage.WAIT_REMOTE ? Long.MAX_VALUE
                : now + (next == Stage.WAIT_LLM ? MODEL_DEADLINE_MS : STEP_TIMEOUT);
    }

    private Action issue(Action action, Stage next, long now) {
        enter(next, now);
        pending = true;
        return action;
    }

    private void fail(Failure reason) {
        if (reason == Failure.INPUT_CHANGED || reason == Failure.EXISTING_INPUT) ownedDraft = "";
        stage = Stage.FAILED;
        pending = false;
        remoteBaseline = "";
        remoteCandidate = "";
        requestText = "";
        replyText = "";
        conversation.clear();
        historyCharacters = 0;
        queuedText = "";
        queuedLatest = "";
        unfinishedTurn = "";
        queuedMessages.clear();
        consumedRemoteIdentities.clear();
        queuedIdentities.clear();
        consumedRemoteTexts.clear();
        queuedCanonicalTexts.clear();
        failure = reason;
    }

    public void replyResult(String value, long now) {
        if (!enabled || stage != Stage.WAIT_LLM) return;
        if (now > deadline) { fail(Failure.TIMEOUT); return; }
        pending = false;
        requestText = "";
        String text = value == null ? "" : value.trim();
        if (!isValidReply(text)) { fail(Failure.LLM_FAILED); return; }
        replyText = text;
        enter(Stage.WAIT_INPUT, now);
    }

    /** Bounded recovery: send one notice, then wait for a new utterance. Never invent a word. */
    public boolean generationFailure(String code, long now) {
        if (!enabled || stage != Stage.WAIT_LLM || now > deadline
                || !ReplyDiagnostics.isRecoverableGenerationError(code)) return false;
        replyResult(WordChainRules.RETRY_NOTICE, now);
        return stage == Stage.WAIT_INPUT;
    }

    public void networkFailure(long now) {
        if (!enabled || stage != Stage.WAIT_LLM) return;
        if (now > deadline || networkRetried) {
            replyResult(null, now);
            return;
        }
        pending = false;
        networkRetried = true;
        llmRetryAt = now + 2000;
        enter(Stage.WAIT_LLM_RETRY, now);
    }

    public static boolean isValidReply(String value) {
        return value != null && !value.trim().isEmpty() && value.trim().length() <= 1000
                && !value.contains("<think>") && !value.contains("</think>");
    }

    public void actionResult(boolean accepted, long now) {
        if (!enabled || !pending || terminal()) return;
        pending = false;
        if(externalVoice && (stage==Stage.WAIT_TEXT || stage==Stage.WAIT_TEXT_ACTIVE)){
            menuRetryAt=now+(accepted?1800:750);
            if(!accepted && ((stage==Stage.WAIT_TEXT&&assistAttempts==1)
                    || (stage==Stage.WAIT_TEXT_ACTIVE&&textAttempts==1)))return;
        }
        if (accepted && stage == Stage.VERIFY_INPUT) ownedDraft = replyText;
        if (!accepted) fail(stage == Stage.VERIFY_SENT ? Failure.SEND_REJECTED : Failure.ACTION_REJECTED);
    }

    public boolean speechRejected(Snapshot screen, long eventAt, long now) {
        if (!enabled || stage != Stage.VERIFY_SENT || eventAt < sendAttemptAt
                || eventAt > now || now - eventAt > 3000 || now - sendAttemptAt > 3000
                || !screen.allowedWindow || screen.ended || !screen.textCall || !screen.inputReady
                || screen.inputEmpty || !screen.inputMatchesReply
                || screen.replyCount != repliesBeforeSend || (speechDeadline != 0 && now > speechDeadline)) {
            return false;
        }
        pending = false;
        if (speechDeadline == 0) speechDeadline = now + 60_000;
        retryAt = now + 2000;
        stage = Stage.WAIT_SPEECH;
        deadline = speechDeadline;
        return true;
    }

    public Action step(Snapshot screen, long now) {
        if (screen.allowedWindow && screen.ended) {
            releaseCall();
            return Action.NONE;
        }
        // A transient empty UI, lost root or app switch must never release the hook lock.
        // Resume subsequent calls only after observing the verified call-ended control.
        if (!enabled || terminal()) return Action.NONE;
        // Return control to the caller on a stalled request. The service invalidates the
        // active generation ticket before dispatching the cached clip. New speech still wins.
        if (externalVoice && stage==Stage.WAIT_LLM && now >= deadline-MODEL_DEADLINE_MS+CLOUD_LIMIT_MS
                && now<=deadline && screen.allowedWindow && screen.textCall && screen.inputReady && screen.inputEmpty) {
            replyResult(REPEAT,now);
        }
        if (stage != Stage.WAIT_INCOMING && now > deadline) {
            fail(stage == Stage.WAIT_SPEECH ? Failure.SPEECH_BUSY_TIMEOUT
                    : stage == Stage.VERIFY_SENT ? Failure.SEND_UNCONFIRMED : Failure.TIMEOUT);
            return Action.NONE;
        }
        if (!screen.allowedWindow) return Action.NONE;
        if(screen.textCall&&(screen.remoteCount>0||!screen.remoteText.trim().isEmpty()))callerSpoke=true;
        if (screen.textCall && (stage == Stage.WAIT_REMOTE || stage == Stage.WAIT_LLM || stage == Stage.WAIT_LLM_RETRY
                || stage == Stage.WAIT_INPUT || stage == Stage.VERIFY_INPUT || stage == Stage.VERIFY_SENT
                || stage == Stage.WAIT_SPEECH || stage == Stage.VERIFY_DRAFT_CLEARED || stage == Stage.WAIT_VOICE)) {
            observeSpeech(screen);
        }
        if (!queuedText.isEmpty() && (stage == Stage.WAIT_LLM || stage == Stage.WAIT_LLM_RETRY
                || stage == Stage.WAIT_INPUT) && screen.inputReady && screen.inputEmpty && !lineCheckDuringAnswer()) {
            requeueUnansweredTurn(now);
        }
        if(silenceGreetingPending&&!queuedText.isEmpty()&&stage==Stage.VERIFY_INPUT
                &&screen.inputReady&&screen.inputMatchesReply&&screen.inputMatchesOwnedDraft){
            silenceGreetingPending=false;
            return issue(Action.CLEAR_DRAFT,Stage.VERIFY_DRAFT_CLEARED,now);
        }
        if (unfinishedTurn.length() + queuedText.length() > 4096) {
            fail(Failure.CONTEXT_LIMIT);
            return Action.NONE;
        }
        if (stage == Stage.WAIT_VOICE && screen.textCall && !queuedText.isEmpty()) {
            candidateChanged(queuedText, now);
        }
        if (pending) return Action.NONE;

        if (stage == Stage.WAIT_INCOMING) {
            if (hasActiveCall(screen)) {
                callClaimed = true;
                stage = Stage.WAIT_END;
            } else if (screen.incoming) {
                callClaimed = true;
                return issue(Action.ANSWER, Stage.WAIT_CONNECTED, now);
            }
            return Action.NONE;
        }
        if ((stage == Stage.WAIT_CONNECTED || stage == Stage.WAIT_ASSIST
                || stage == Stage.WAIT_TEXT || stage == Stage.WAIT_TEXT_ACTIVE) && screen.textCall) {
            if (!screen.initialGreeting.trim().isEmpty()
                    && !remember("assistant", screen.initialGreeting.trim())) return Action.NONE;
            enter(Stage.WAIT_REMOTE, now);
            observeSpeech(screen);
        }
        if (stage == Stage.WAIT_CONNECTED) {
            if (!screen.connected) return Action.NONE;
            enter(Stage.WAIT_ASSIST, now);
        }
        // Retry only the same verified control while still on a connected Samsung call.
        // Never repeat the answer gesture, submit button, or a pending menu action.
        if(externalVoice && !screen.incoming && !screen.textCall && screen.connected && now>=menuRetryAt){
            if(stage==Stage.WAIT_TEXT && !screen.textOptionReady && screen.assistReady && assistAttempts==1)
                return openMenu(Action.OPEN_ASSIST,now);
            if(stage==Stage.WAIT_TEXT_ACTIVE && screen.textOptionReady && textAttempts==1)
                return openMenu(Action.OPEN_TEXT,now);
        }
        if (stage == Stage.WAIT_ASSIST && screen.assistReady) {
            return openMenu(Action.OPEN_ASSIST,now);
        }
        if (stage == Stage.WAIT_TEXT && screen.textOptionReady) {
            remoteBaseline = screen.remoteText;
            remoteBaselineCount = screen.remoteCount;
            if (hasRemoteIdentities(screen)) {
                consumedRemoteIdentities.addAll(screen.remoteIdentities);
                rememberVisibleTexts(screen);
            }
            return openMenu(Action.OPEN_TEXT,now);
        }
        if (stage == Stage.VERIFY_DRAFT_CLEARED) {
            if (!screen.textCall || !screen.inputReady) return Action.NONE;
            if (!screen.inputEmpty) {
                if (!screen.inputMatchesOwnedDraft) fail(Failure.INPUT_CHANGED);
                return Action.NONE;
            }
            ownedDraft = "";
            enter(Stage.WAIT_REMOTE, now);
        }
        if (stage == Stage.WAIT_REMOTE) {
            if (!screen.textCall) return Action.NONE;
            if (screen.inputReady && screen.inputEmpty) ownedDraft = "";
            if (conversation.isEmpty() && !screen.initialGreeting.trim().isEmpty()
                    && !remember("assistant", screen.initialGreeting.trim())) return Action.NONE;
            if (screen.inputReady && !screen.inputEmpty) {
                if (!ownedDraft.isEmpty() && screen.inputMatchesOwnedDraft) {
                    return issue(Action.CLEAR_DRAFT, Stage.VERIFY_DRAFT_CLEARED, now);
                }
                fail(Failure.EXISTING_INPUT);
                return Action.NONE;
            }
            String remote = unfinishedTurn.isEmpty() ? queuedText : unfinishedTurn + "\n" + queuedText;
            if (remote.isEmpty()) {
                remoteCandidate = "";
                if(!initialSilenceGreeting.isEmpty()&&!callerSpoke&&!silenceGreetingIssued
                        &&screen.inputReady&&screen.inputEmpty){
                    if(initialListenAt<0)initialListenAt=now;
                    if(now-initialListenAt>=5000){
                        silenceGreetingIssued=true;silenceGreetingPending=true;
                        replyText=initialSilenceGreeting;enter(Stage.WAIT_INPUT,now);
                    }
                }
                return Action.NONE;
            }
            if (!candidateChanged(remote,now) && now - remoteChangedAt >= stableMillis && (!externalVoice || screen.inputReady)) {
                if (remote.length() > 4096 || !remember("user", remote)) {
                    if (stage != Stage.FAILED) fail(Failure.CONTEXT_LIMIT);
                    return Action.NONE;
                }
                consumeQueued(screen);
                requestText = remote;
                networkRetried = false;
                return issue(Action.REQUEST_REPLY, Stage.WAIT_LLM, now);
            }
            return Action.NONE;
        }
        if (stage == Stage.WAIT_LLM_RETRY) {
            if (!screen.textCall || !screen.inputReady) return Action.NONE;
            if (!screen.inputEmpty) {
                fail(Failure.EXISTING_INPUT);
                return Action.NONE;
            }
            if (now >= llmRetryAt) return issue(Action.REQUEST_REPLY, Stage.WAIT_LLM, now);
            return Action.NONE;
        }
        if (stage == Stage.WAIT_INPUT) {
            if (!screen.textCall || !screen.inputReady) return Action.NONE;
            if (!screen.inputEmpty) {
                fail(Failure.EXISTING_INPUT);
                return Action.NONE;
            }
            if(externalVoice){
                if(lineCheckDuringAnswer())consumeQueued(screen);
                Action action=issue(Action.PLAY_VOICE,Stage.WAIT_VOICE,now);deadline=now+55000;return action;
            }
            if (!screen.inputFocused) {
                if (focusRequested) return Action.NONE;
                focusRequested = true;
                return issue(Action.FOCUS_INPUT, Stage.WAIT_INPUT, now);
            }
            inputAt = now;
            return issue(Action.SET_REPLY, Stage.VERIFY_INPUT, now);
        }
        if (stage == Stage.VERIFY_INPUT) {
            if (!screen.textCall || !screen.inputReady) return Action.NONE;
            if (!screen.inputEmpty && !screen.inputMatchesReply) {
                fail(Failure.INPUT_CHANGED);
                return Action.NONE;
            }
            if (!screen.inputMatchesReply || now - inputAt < 250 || !screen.submitReady
                    || screen.submitBounds.isEmpty()) {
                stableBounds = "";
                return Action.NONE;
            }
            if (!stableBounds.equals(screen.submitBounds)) {
                stableBounds = screen.submitBounds;
                boundsChangedAt = now;
            } else if (now - boundsChangedAt >= 300) {
                repliesBeforeSend = screen.replyCount;
                sendAttemptAt = now;
                return issue(Action.SEND_REPLY, Stage.VERIFY_SENT, now);
            }
        }
        if ((stage == Stage.VERIFY_SENT || stage == Stage.WAIT_SPEECH) && screen.textCall && screen.inputReady
                && screen.inputEmpty && screen.replyCount > repliesBeforeSend) {
            ownedDraft = "";
            if (!remember("assistant", replyText)) return Action.NONE;
            silenceGreetingPending=false;
            enter(WordChainRules.STOP_NOTICE.equals(replyText) ? Stage.WAIT_END : Stage.WAIT_REMOTE, now);
            focusRequested = false;
            stableBounds = "";
            remoteCandidate = "";
            requestText = "";
            replyText = "";
            sendAttemptAt = speechDeadline = retryAt = 0;
        }
        if (stage == Stage.WAIT_SPEECH && screen.textCall && screen.inputReady) {
            if (screen.inputEmpty || !screen.inputMatchesReply) {
                fail(Failure.INPUT_CHANGED);
                return Action.NONE;
            }
            if (screen.replyCount != repliesBeforeSend) {
                fail(Failure.SEND_UNCONFIRMED);
                return Action.NONE;
            }
            if (now >= retryAt && screen.submitReady && !screen.submitBounds.isEmpty()) {
                sendAttemptAt = now;
                Action action = issue(Action.SEND_REPLY, Stage.VERIFY_SENT, now);
                deadline = Math.min(deadline, speechDeadline);
                return action;
            }
        }
        return Action.NONE;
    }
}
