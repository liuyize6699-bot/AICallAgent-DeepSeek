package com.aicallagent.app.control;

import org.junit.Test;
import static org.junit.Assert.*;

public class OwnedAccessibilityTest {
    @Test public void addsOnlyThisServiceWithoutReplacingOtherServices(){
        String others="com.example.reader/.Reader:com.example.switch/com.example.switch.Control";
        assertEquals(others+":"+OwnedAccessibility.FULL,OwnedAccessibility.withSelf(others));
        assertEquals(others,OwnedAccessibility.withoutSelf(OwnedAccessibility.withSelf(others)));
    }
    @Test public void reconnectRecognizesBothFormsAndPreservesUnrelatedOrdering(){
        String a="a.package/.Service",b="b.package/.Service";
        String original=a+":"+OwnedAccessibility.SHORT+":"+b+":"+OwnedAccessibility.FULL;
        assertTrue(OwnedAccessibility.contains(original));assertEquals(a+":"+b,OwnedAccessibility.withoutSelf(original));
        assertEquals(original,OwnedAccessibility.withSelf(original));
    }
    @Test public void similarComponentNamesAreNeverRemoved(){
        String other="com.aicallagent.app/com.aicallagent.app.OtherService";
        assertFalse(OwnedAccessibility.contains(other));assertEquals(other,OwnedAccessibility.withoutSelf(other));
    }
    @Test public void anEmptyListCanBeEnabledAndRepeatedAddsAreIdempotent(){
        assertEquals(OwnedAccessibility.FULL,OwnedAccessibility.withSelf(null));
        assertEquals(OwnedAccessibility.FULL,OwnedAccessibility.withSelf(""));
        assertEquals(OwnedAccessibility.FULL,OwnedAccessibility.withSelf(OwnedAccessibility.withSelf("")));
        assertEquals("",OwnedAccessibility.withoutSelf(OwnedAccessibility.FULL));
    }
}
