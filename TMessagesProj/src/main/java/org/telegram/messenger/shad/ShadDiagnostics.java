/*
 * xA Sh — safe Shad protocol diagnostics.
 *
 * Records ONLY non-sensitive protocol facts needed to root-cause handshake
 * failures: stage name, RPC method, host name, HTTP status, content type,
 * response length, JSON field NAMES (never values), status/status_det
 * strings, payload/auth LENGTHS, algorithm names and per-attempt outcomes
 * (exception class names). Phone numbers, SMS codes, passwords, auth
 * tokens, keys and session material must NEVER be passed to this class.
 *
 * Lines go to Logcat (tag via FileLog) and to an app-private rolling file
 * (files/shad_diagnostics.log, last ~64 KiB retained).
 */

package org.telegram.messenger.shad;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class ShadDiagnostics {

    private static final String FILE_NAME = "shad_diagnostics.log";
    private static final long MAX_FILE_BYTES = 256 * 1024;
    private static final long KEEP_BYTES = 64 * 1024;

    private static volatile String lastOuterKeys = "";
    private static volatile String lastInnerKeys = "";
    private static volatile String lastLine = "";

    private ShadDiagnostics() {
    }

    public static void setKeys(String outerKeys, String innerKeys) {
        if (outerKeys != null) {
            lastOuterKeys = outerKeys;
        }
        if (innerKeys != null) {
            lastInnerKeys = innerKeys;
        }
    }

    public static String keysSummary() {
        return "outerKeys=[" + lastOuterKeys + "] innerKeys=[" + lastInnerKeys + "]";
    }

    public static String lastSummary() {
        return lastLine;
    }

    public static void log(String stage, String safeDetail) {
        try {
            String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            String line = ts + " stage=" + stage + (safeDetail != null && !safeDetail.isEmpty() ? " " + safeDetail : "");
            lastLine = line;
            FileLog.d("shad-diag " + line);
            appendToFile(line);
        } catch (Throwable ignore) {
        }
    }

    private static synchronized void appendToFile(String line) {
        try {
            if (ApplicationLoader.applicationContext == null) {
                return;
            }
            File file = new File(ApplicationLoader.applicationContext.getFilesDir(), FILE_NAME);
            if (file.length() > MAX_FILE_BYTES) {
                trimFile(file);
            }
            try (FileOutputStream fos = new FileOutputStream(file, true)) {
                fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignore) {
        }
    }

    private static void trimFile(File file) {
        try {
            byte[] all = new byte[(int) Math.min(file.length(), MAX_FILE_BYTES)];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(file)) {
                int off = 0;
                while (off < all.length) {
                    int n = fis.read(all, off, all.length - off);
                    if (n < 0) {
                        break;
                    }
                    off += n;
                }
            }
            int from = Math.max(0, all.length - (int) KEEP_BYTES);
            try (FileOutputStream fos = new FileOutputStream(file, false)) {
                fos.write(all, from, all.length - from);
            }
        } catch (Throwable ignore) {
        }
    }
}
