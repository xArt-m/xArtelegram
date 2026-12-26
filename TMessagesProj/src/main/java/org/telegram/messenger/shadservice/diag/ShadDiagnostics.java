package org.telegram.messenger.shadservice.diag;

import android.content.Context;
import android.util.Log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Safe diagnostics for the Shad service layer.
 *
 * <p>Whitelist rule: callers may log ONLY stage names, HTTP status codes,
 * host names + paths, protocol versions, field names, lengths, algorithm
 * names and exception class names. NEVER log phone numbers, SMS codes,
 * passwords, tokens, auth material, private keys or full request/response
 * bodies. This class cannot enforce that by itself — it is a contract for
 * every call site, audited in review.</p>
 */
public final class ShadDiagnostics {

    private static final String TAG = "shad-diag";
    private static volatile File logFile;

    private ShadDiagnostics() {
    }

    public static void init(Context context) {
        if (context == null) {
            return;
        }
        try {
            logFile = new File(context.getFilesDir(), "shadservice_diagnostics.log");
        } catch (Exception ignored) {
            logFile = null;
        }
    }

    /** Log one safe diagnostic line to Logcat and the on-device file. */
    public static synchronized void log(String stage, String safeDetail) {
        String line = stage + " " + (safeDetail != null ? safeDetail : "");
        try {
            Log.i(TAG, line);
        } catch (RuntimeException ignored) {
            // Local JVM tests use Android stubs; diagnostics must never break
            // the caller on those stubs or on a restricted device.
        }
        File f = logFile;
        if (f == null) {
            return;
        }
        try {
            if (f.exists() && f.length() > 2L * 1024L * 1024L) {
                // Simple rotation: keep the file bounded.
                f.delete();
            }
            String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            BufferedWriter w = new BufferedWriter(new FileWriter(f, true));
            try {
                w.write(ts);
                w.write(' ');
                w.write(line);
                w.newLine();
            } finally {
                w.close();
            }
        } catch (IOException ignored) {
            // Diagnostics must never break the caller.
        }
    }

    /** Log an exception by class name + message presence only (no payloads). */
    public static void logError(String stage, Throwable t) {
        if (t == null) {
            log(stage, "error=null");
            return;
        }
        try {
            Log.e(TAG, stage + " failed: " + t.getClass().getSimpleName());
        } catch (RuntimeException ignored) {
            // Keep diagnostics best-effort in local JVM tests as well.
        }
        log(stage, "exception=" + t.getClass().getSimpleName());
    }
}
