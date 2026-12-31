package com.aicallagent.app.model;

/** Thread-safe, number-free authorization for one fresh caller lookup. */
public final class IncomingCallerPolicy {
    public enum Result { NONE, CHECKING, UNKNOWN, CONTACT, UNAVAILABLE, FAILED }
    private long ticket, checkedAt = -1;
    private Result result = Result.NONE;
    public synchronized long begin() { checkedAt = -1; result = Result.CHECKING; return ++ticket; }
    public synchronized boolean complete(long current, Result value, long now) {
        if (current != ticket) return false;
        if (value != Result.UNKNOWN && value != Result.CONTACT && value != Result.UNAVAILABLE && value != Result.FAILED)
            throw new IllegalArgumentException("CLASSIFICATION_REQUIRED");
        result = value; checkedAt = value == Result.UNKNOWN ? now : -1; return true;
    }
    public synchronized void clearAuthorization() { ticket++; checkedAt = -1; }
    public synchronized boolean mayAnswer(long now) {
        return result == Result.UNKNOWN && checkedAt >= 0 && now >= checkedAt && now - checkedAt <= 15000;
    }
    public synchronized Result result() { return result; }
}
