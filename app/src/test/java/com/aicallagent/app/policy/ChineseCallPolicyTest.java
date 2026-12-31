package com.aicallagent.app.policy;
import org.junit.Test;
import static org.junit.Assert.*;
import com.aicallagent.app.model.IncomingCallGate;
import com.aicallagent.app.model.CallStateModel;
public class ChineseCallPolicyTest {
    @Test public void chineseIncomingLabelsAreExact() {
        assertTrue(IncomingCallGate.isIncomingLabel("来电"));assertTrue(IncomingCallGate.isIncomingLabel("语音来电"));
        assertFalse(IncomingCallGate.isIncomingLabel("未接来电"));assertFalse(IncomingCallGate.isIncomingLabel("来电记录"));
    }
    @Test public void chineseCallControlsStillNeedExactIds() {
        assertTrue(AiTargetPolicy.matches(AiTargetPolicy.VERIFIED_ID,AiTargetPolicy.VERIFIED_LABEL,AiTargetPolicy.VERIFIED_ID,"通话助手"));
        assertTrue(AiTargetPolicy.matches(AiTargetPolicy.VERIFIED_ID,AiTargetPolicy.VERIFIED_LABEL,AiTargetPolicy.VERIFIED_ID,"通话智慧助理"));
        assertTrue(AiTargetPolicy.matches(AiTargetPolicy.VERIFIED_ID,AiTargetPolicy.VERIFIED_LABEL,AiTargetPolicy.VERIFIED_ID,"通話智慧助理"));
        assertFalse(AiTargetPolicy.matches(AiTargetPolicy.VERIFIED_ID,AiTargetPolicy.VERIFIED_LABEL,"com.samsung.android.incallui:id/upgrade_button","通话智慧助理"));
        assertTrue(AiTargetPolicy.matchesTextCall(CallStateModel.ID_TEXT_CALL_BUTTON,"文本通话"));
        assertTrue(AiTargetPolicy.matchesTextCall(CallStateModel.ID_TEXT_CALL_BUTTON,"文字通話, 按鍵, 如切換為文字通話隨即會停止通話錄製。"));
        assertFalse(AiTargetPolicy.matchesTextCall("com.samsung.android.incallui:id/disconnect_button","文字通話, 按鍵, 如切換為文字通話隨即會停止通話錄製。"));
        assertFalse(AiTargetPolicy.matchesTextCall("com.samsung.android.incallui:id/disconnect_button","文本通话"));
        assertFalse(AiTargetPolicy.matches(AiTargetPolicy.VERIFIED_ID,AiTargetPolicy.VERIFIED_LABEL,AiTargetPolicy.VERIFIED_ID,"视频通话"));
    }
}
