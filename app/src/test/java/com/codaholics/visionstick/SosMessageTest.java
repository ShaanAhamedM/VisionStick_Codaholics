package com.codaholics.visionstick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SosMessageTest {

    @Test
    public void includesMapsLinkWhenLocationKnown() {
        String msg = SosMessage.build(13.0827, 80.2707);
        assertTrue(msg.startsWith("EMERGENCY"));
        assertTrue(msg.contains("https://maps.google.com/?q=13.082700,80.270700"));
    }

    @Test
    public void saysLocationUnavailableWithoutFix() {
        String msg = SosMessage.build(null, null);
        assertTrue(msg.contains("Location unavailable"));
        assertFalse(msg.contains("maps.google.com"));
    }

    @Test
    public void normalizesPhoneNumbers() {
        assertEquals("+919876543210", SosMessage.normalizePhone(" +91 98765-43210 "));
        assertEquals("9876543210", SosMessage.normalizePhone("(987) 654 3210"));
    }

    @Test
    public void rejectsUnusablePhoneNumbers() {
        assertNull(SosMessage.normalizePhone(null));
        assertNull(SosMessage.normalizePhone(""));
        assertNull(SosMessage.normalizePhone("abc"));
        assertNull(SosMessage.normalizePhone("+123"));
    }
}
