package org.telegram.messenger.shadservice.session;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

/** Session state transitions must not require a network or keystore. */
public class ShadSessionTest {

    private static ShadSession session(boolean registered) {
        byte[] auth = "abcdefghijklmnopqrstuvwxyzabcdef".getBytes(StandardCharsets.ISO_8859_1);
        return new ShadSession("u0-real-account", "98900000000", "ua", "pem",
                auth, "device", registered);
    }

    @Test
    public void pendingRegistrationCanBeCompletedWithoutChangingAccountIdentity() {
        ShadSession pending = session(false);
        assertFalse(pending.deviceRegistered);
        ShadSession registered = pending.withDeviceRegistered(true);
        assertTrue(registered.deviceRegistered);
        assertTrue(pending.serverUserGuid.equals(registered.serverUserGuid));
        assertTrue(pending.getAuthString().equals(registered.getAuthString()));
    }

    @Test(expected = IllegalArgumentException.class)
    public void malformedAuthCannotCreateSession() {
        byte[] auth = "abcdefghijklmnopqrstuvwxyzabcde!".getBytes(StandardCharsets.ISO_8859_1);
        new ShadSession("u0-real-account", null, "ua", "pem", auth, "device", false);
    }
}
