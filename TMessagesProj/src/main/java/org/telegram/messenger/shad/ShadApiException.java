/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.messenger.shad;

import java.io.IOException;
import java.util.Locale;

/** A sanitized Shad API error. Server-provided detail is discarded to avoid retaining secrets or PII. */
public final class ShadApiException extends IOException {
    public final String status;
    /** Always empty; kept for source compatibility with the research-only adapter. */
    public final String detail;

    public ShadApiException(String status, String ignoredDetail) {
        super("Shad request failed: " + safeStatus(status));
        this.status = safeStatus(status);
        this.detail = "";
    }

    private static String safeStatus(String value) {
        if (value == null || value.isEmpty() || value.length() > 64) {
            return "UNKNOWN";
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c >= 'A' && c <= 'Z') && !(c >= 'a' && c <= 'z')
                    && !(c >= '0' && c <= '9') && c != '_') {
                return "UNKNOWN";
            }
        }
        return value.toUpperCase(Locale.ROOT);
    }
}
