package com.aicallagent.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Rect;
import android.util.AtomicFile;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import com.aicallagent.app.policy.CallPackagePolicy;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Debug-only, one-shot Samsung call UI metadata. Call only at explicit fixed experiment stages.
 * This helper never performs an accessibility action or keeps caller/transcript text.
 */
public final class PhoneUiDebugSnapshot {
    private static final String PHONE = "com.samsung.android.incallui";
    private static final int MAX_NODES = 500;
    private static final int MAX_DEPTH = 40;
    private static final String[] FIXED_LABELS = {
            "接听", "接听电话", "滑动接听", "滑动以接听", "拒绝", "拒绝来电", "挂断",
            "结束通话", "文本通话", "文字通话", "Bixby 文本通话", "发送", "通话助手",
            "通话辅助", "AI 通话助手", "继续", "取消", "开始", "开始文本通话",
            "使用文本通话", "返回", "关闭", "应答", "AI 接听", "键盘", "静音",
            "扬声器", "免提", "切换到语音通话", "转为语音通话",
            "Answer", "Decline", "End call", "Text call", "Send", "Continue", "Cancel"
    };

    private PhoneUiDebugSnapshot() { }

    /** Preserve each phase after menus settle; include only approved Samsung windows. */
    public static void writeStage(Context context, List<AccessibilityWindowInfo> windows, String stage) {
        if ((context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0
                || stage == null || !stage.matches("[A-Z][A-Z0-9_]{0,63}")) return;
        AtomicFile file = new AtomicFile(new File(context.getCacheDir(), "text-call-stage-" + stage + ".json"));
        FileOutputStream output = null;
        try {
            JSONArray items = new JSONArray();
            for (AccessibilityWindowInfo window : windows) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null || !phoneNode(root)) continue;
                JSONArray nodes = new JSONArray();
                Counter counter = new Counter(); append(root, nodes, counter, 0);
                items.put(new JSONObject().put("layer", window.getLayer()).put("type", window.getType())
                        .put("active", window.isActive()).put("focused", window.isFocused())
                        .put("nodes", nodes).put("truncated", counter.truncated));
            }
            if (items.length() == 0) return;
            byte[] value = new JSONObject().put("stage", stage).put("windows", items).toString()
                    .getBytes(StandardCharsets.UTF_8);
            output = file.startWrite(); output.write(value); file.finishWrite(output);
        } catch (Exception ignored) { if (output != null) file.failWrite(output); }
    }

    /**
     * Writes cache/text-call-test-ui.json atomically, only in a debuggable application.
     * fixedStage must be a code-defined enum.name(), never UI text or an exception message.
     * A missing/non-Samsung root leaves the previous valid snapshot untouched.
     * Failure is deliberately silent and cannot interrupt experiment cancellation.
     */
    public static void write(Context context, AccessibilityNodeInfo root, String fixedStage) {
        AtomicFile file = null;
        FileOutputStream output = null;
        try {
            if (context == null
                    || (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0
                    || root == null || !phoneNode(root)
                    || fixedStage == null || !fixedStage.matches("[A-Z][A-Z0-9_]{0,63}")) return;

            JSONArray nodes = new JSONArray();
            Counter counter = new Counter();
            append(root, nodes, counter, 0);
            JSONObject snapshot = new JSONObject();
            snapshot.put("schema", "aicall.samsung-call-ui-debug.v1");
            snapshot.put("stage", fixedStage);
            snapshot.put("nodes", nodes);
            snapshot.put("truncated", counter.truncated);
            byte[] bytes = snapshot.toString().getBytes(StandardCharsets.UTF_8);
            file = new AtomicFile(new File(context.getCacheDir(), "text-call-test-ui.json"));
            output = file.startWrite();
            output.write(bytes);
            file.finishWrite(output);
        } catch (Throwable ignored) {
            if (file != null && output != null) {
                try { file.failWrite(output); } catch (Throwable ignoredAgain) { }
            }
            // No logs, exception text, UI actions or fallback capture.
        }
    }

    private static void append(AccessibilityNodeInfo node, JSONArray nodes,
            Counter counter, int depth) throws Exception {
        if (node == null || !phoneNode(node)) return;
        if (depth > MAX_DEPTH || counter.visited >= MAX_NODES) {
            counter.truncated = true;
            return;
        }
        counter.visited++;
        JSONObject metadata = new JSONObject();
        String id = node.getViewIdResourceName();
        metadata.put("id", id == null ? JSONObject.NULL : id);
        CharSequence className = node.getClassName();
        metadata.put("class", className == null ? JSONObject.NULL : className.toString());
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        metadata.put("bounds", new JSONArray().put(bounds.left).put(bounds.top)
                .put(bounds.right).put(bounds.bottom));
        metadata.put("visibleToUser", node.isVisibleToUser());
        metadata.put("enabled", node.isEnabled());
        metadata.put("clickable", node.isClickable());
        metadata.put("isEditable", node.isEditable());
        JSONArray actions = new JSONArray();
        for (AccessibilityNodeInfo.AccessibilityAction action : node.getActionList())
            actions.put(action.getId());
        metadata.put("actionIDs", actions);
        String label = fixedLabel(node.getText());
        if (label == null) label = fixedLabel(node.getContentDescription());
        if (label != null) metadata.put("label", label);
        // Only two static menu control IDs: never caller, transcript, input or message nodes.
        if ("com.samsung.android.incallui:id/ai_call_assist_button".equals(id)
                || "com.samsung.android.incallui:id/text_call_button".equals(id)) {
            metadata.put("controlText", boundedControlLabel(node.getText()));
            metadata.put("controlDescription", boundedControlLabel(node.getContentDescription()));
        }
        nodes.put(metadata);

        // Prefer currently visible children so hidden parallel call layouts do not consume
        // the limited snapshot before visible buttons. Metadata remains package-restricted.
        List<AccessibilityNodeInfo> visible = new ArrayList<>();
        List<AccessibilityNodeInfo> hidden = new ArrayList<>();
        int children = node.getChildCount();
        for (int index = 0; index < children; index++) {
            if (visible.size() + hidden.size() >= MAX_NODES) {
                counter.truncated = true;
                break;
            }
            AccessibilityNodeInfo child = node.getChild(index);
            if (child == null || !phoneNode(child)) continue;
            (child.isVisibleToUser() ? visible : hidden).add(child);
        }
        for (AccessibilityNodeInfo child : visible) {
            if (counter.visited >= MAX_NODES) { counter.truncated = true; return; }
            append(child, nodes, counter, depth + 1);
        }
        for (AccessibilityNodeInfo child : hidden) {
            if (counter.visited >= MAX_NODES) { counter.truncated = true; return; }
            append(child, nodes, counter, depth + 1);
        }
    }

    private static boolean phoneNode(AccessibilityNodeInfo node) {
        return CallPackagePolicy.isAllowedPackage(node.getPackageName());
    }

    private static String boundedControlLabel(CharSequence value) {
        return value == null ? "" : value.subSequence(0, Math.min(80, value.length())).toString();
    }

    /** Exact allowlist only; no substring matching or unfiltered text/description field. */
    private static String fixedLabel(CharSequence value) {
        if (value == null) return null;
        for (String fixed : FIXED_LABELS) if (fixed.contentEquals(value)) return fixed;
        return null;
    }

    private static final class Counter {
        int visited;
        boolean truncated;
    }
}
