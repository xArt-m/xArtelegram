package org.telegram.messenger.shad;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ShadApiTransportTest {
    @Test
    public void acceptsHttpsIranLmsApiOrigins() {
        assertTrue(ShadApiTransport.isTrustedApiUrl("https://iranlms.ir"));
        assertTrue(ShadApiTransport.isTrustedApiUrl("https://shadmessenger125.iranlms.ir"));
        assertTrue(ShadApiTransport.isTrustedApiUrl("https://shgetdcmess.iranlms.ir/"));
        assertTrue(ShadApiTransport.isTrustedApiUrl("https://shadmessenger125.iranlms.ir:443"));
    }

    @Test
    public void allowsOnlyImplementedOperationsWithReviewedPayloads() {
        assertTrue(ShadApiTransport.isSupportedMethod("sendCode"));
        assertTrue(ShadApiTransport.isSupportedMethod("getChats"));
        assertTrue(ShadApiTransport.isSupportedMethod("getTwoPasscodeStatus"));
        assertFalse(ShadApiTransport.isSupportedMethod("forwardMessages"));
        assertFalse(ShadApiTransport.isSupportedMethod("madeUpMethod"));
        assertFalse(ShadApiTransport.isSupportedMethod(null));
    }

    @Test
    public void rejectsUntrustedSchemesHostsAndUrlComponents() {
        assertFalse(ShadApiTransport.isTrustedApiUrl("http://shadmessenger125.iranlms.ir"));
        assertFalse(ShadApiTransport.isTrustedApiUrl("https://iranlms.ir.attacker.example"));
        assertFalse(ShadApiTransport.isTrustedApiUrl("https://attacker.example"));
        assertFalse(ShadApiTransport.isTrustedApiUrl("https://user@shadmessenger125.iranlms.ir"));
        assertFalse(ShadApiTransport.isTrustedApiUrl("https://shadmessenger125.iranlms.ir:444"));
        assertFalse(ShadApiTransport.isTrustedApiUrl("https://shadmessenger125.iranlms.ir/api"));
        assertFalse(ShadApiTransport.isTrustedApiUrl("not a URL"));
    }
}
