package com.aicallagent.app.model;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.aicallagent.app.model.IncomingCallerPolicy.Result.*;

public class IncomingCallerPolicyTest {
    @Test public void onlyFreshUnknownCallerCanAuthorizeAnswer() {
        var policy = new IncomingCallerPolicy();
        assertFalse(policy.mayAnswer(100));
        long ticket = policy.begin(); assertFalse(policy.mayAnswer(100));
        assertTrue(policy.complete(ticket, UNKNOWN, 100));
        assertFalse(policy.mayAnswer(99)); assertTrue(policy.mayAnswer(100));
        assertTrue(policy.mayAnswer(15100)); assertFalse(policy.mayAnswer(15101));
    }
    @Test public void contactsAndLookupFailuresCannotAuthorizeAnswer() {
        var policy = new IncomingCallerPolicy();
        for (var result : new IncomingCallerPolicy.Result[]{CONTACT, UNAVAILABLE, FAILED}) {
            long ticket = policy.begin(); policy.complete(ticket, result, 100);
            assertFalse(policy.mayAnswer(101));
        }
    }
    @Test public void oldLookupCannotAuthorizeANewerCall() {
        var policy = new IncomingCallerPolicy();
        long old = policy.begin(); long current = policy.begin();
        assertFalse(policy.complete(old, UNKNOWN, 100));
        assertTrue(policy.complete(current, CONTACT, 101)); assertFalse(policy.mayAnswer(102));
    }
    @Test public void stoppingOrConsumingAnswerInvalidatesPendingLookup() {
        var policy = new IncomingCallerPolicy();
        long ticket = policy.begin(); policy.clearAuthorization();
        assertFalse(policy.complete(ticket, UNKNOWN, 100)); assertFalse(policy.mayAnswer(101));
        ticket = policy.begin();policy.complete(ticket, UNKNOWN, 100);policy.clearAuthorization();
        assertFalse(policy.mayAnswer(101)); assertEquals(UNKNOWN, policy.result());
    }
}
