package org.telegram.messenger.shad;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class ShadApiExceptionTest {
    @Test
    public void doesNotRetainServerDetailsThatMayContainCredentialsOrPersonalData() {
        ShadApiException error = new ShadApiException("INVALID_CODE", "secret-token=should-not-survive");

        assertEquals("INVALID_CODE", error.status);
        assertEquals("", error.detail);
        assertFalse(error.getMessage().contains("secret-token"));
        assertFalse(error.getMessage().contains("should-not-survive"));
    }

    @Test
    public void rejectsUnexpectedStatusCharacters() {
        ShadApiException error = new ShadApiException("invalid\nsecret", "ignored");
        assertEquals("UNKNOWN", error.status);
    }
}
