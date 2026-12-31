package com.aicallagent.app.model;

/** A fixed list of non-content fields; never serialize the snapshot itself. */
public final class ReplyDiagnostics {
    private ReplyDiagnostics() { }

    public static boolean isRecoverableGenerationError(String code) {
        return !recoveryNotice(code).isEmpty();
    }

    public static String recoveryNotice(String code) {
        if (code == null) return "";
        return switch (code) {
            case "NETWORK_DNS", "NETWORK_CONNECT", "NETWORK_TIMEOUT", "NETWORK_IO" ->
                    "抱歉，网络暂时不稳定，请稍等一下再说。";
            case "INVALID_RESPONSE", "INCOMPLETE_RESPONSE" ->
                    "抱歉，刚才没生成有效回复，请再说一遍。";
            default -> "";
        };
    }

    /** Never accepts exception messages or generated text as log values. */
    public static String generationError(String code, boolean recovered) {
        String safe = code == null ? "UNKNOWN" : switch (code) {
            case "INVALID_RESPONSE", "INCOMPLETE_RESPONSE", "GENERATION_FAILED", "MEMORY",
                    "RELEASE_FAILED", "TIMEOUT", "CONTEXT_LIMIT", "CANCEL_FAILED", "CANCELLED",
                    "LOAD_FAILED", "LOCAL_FAILED", "LOCAL_BUSY", "STORAGE", "MODEL_SIZE",
                    "INVALID_MODEL", "MISSING_MODEL", "HASH_MISMATCH", "AUTH", "BALANCE", "RATE_LIMIT",
                    "NETWORK_DNS", "NETWORK_CONNECT", "NETWORK_TIMEOUT", "NETWORK_TLS", "NETWORK_IO",
                    "INVALID_REQUEST", "INTERNAL", "RESPONSE_LIMIT" -> code;
            default -> "UNKNOWN";
        };
        return "code=" + safe + " disposition=" + (recovered ? "RETRY_NOTICE" : "DISABLED");
    }

    public static String describe(AutoReplyFlow.Stage stage, AutoReplyFlow.Failure failure,
                                  AutoReplyFlow.Snapshot screen, int requests, int responses, int sent) {
        return "stage=" + stage.name() + " failure=" + failure.name()
                + " window=" + screen.allowedWindow + " text_call=" + screen.textCall
                + " input_ready=" + screen.inputReady + " input_focused=" + screen.inputFocused
                + " input_empty=" + screen.inputEmpty + " input_match=" + screen.inputMatchesReply
                + " submit_ready=" + screen.submitReady + " remote=" + screen.remoteCount
                + " requests=" + requests + " responses=" + responses + " sent=" + sent;
    }
}
