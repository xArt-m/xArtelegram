/*
 * xA Sh — global Persian / Arabic digit normalization.
 *
 * Converts Persian (۰۱۲۳۴۵۶۷۸۹) and Arabic-Indic (٠١٢٣٤٥٦٧٨٩) digits to English
 * (0123456789) everywhere: incoming text, phone numbers, contact details, search, copy
 * and quick replies. Detects phone numbers in messages and returns them normalized with
 * a copy-ready form, so a Persian phone like ۰۹۱۲۳۴۵۶۷۸۹ becomes 09123456789.
 */

package org.telegram.messenger.xart;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DigitNormalizer {

    // Persian digits ۰..۹ and Arabic-Indic digits ٠..٩
    private static final char[] PERSIAN = {'۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'};
    private static final char[] ARABIC = {'٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩'};

    // Matches runs of digits (optionally normalized) that look like phone numbers:
    //   +98xxxxxxxxx | 0098xxxxxxxxx | 09xxxxxxxxx | 0xxxxxxxxx (landline)
    private static final Pattern PHONE = Pattern.compile(
            "(?:\\+?98|0098|0)(?:9\\d{9}|\\d{2,3}\\d{7,8})");

    private DigitNormalizer() {
    }

    public static boolean isNonLatinDigit(char c) {
        for (char p : PERSIAN) {
            if (c == p) {
                return true;
            }
        }
        for (char a : ARABIC) {
            if (c == a) {
                return true;
            }
        }
        return false;
    }

    @NonNull
    public static String normalize(@Nullable CharSequence text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int idx = -1;
            for (int j = 0; j < PERSIAN.length; j++) {
                if (c == PERSIAN[j]) {
                    idx = j;
                    break;
                }
                if (c == ARABIC[j]) {
                    idx = j;
                    break;
                }
            }
            sb.append(idx >= 0 ? (char) ('0' + idx) : c);
        }
        return sb.toString();
    }

    /** Normalize only the digit characters inside the given string. */
    @NonNull
    public static String normalizeDigitsOnly(@Nullable String text) {
        return normalize(text);
    }

    /** Extract all phone-number-like sequences from text, returned normalized (English digits). */
    @NonNull
    public static List<String> detectPhoneNumbers(@Nullable String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        String normalized = normalize(text);
        Matcher m = PHONE.matcher(normalized);
        while (m.find()) {
            String candidate = m.group().replaceAll("[^+0-9]", "");
            // strip leading 00 / + to a canonical 09... form for Iranian numbers
            if (candidate.startsWith("0098")) {
                candidate = "0" + candidate.substring(4);
            } else if (candidate.startsWith("+98")) {
                candidate = "0" + candidate.substring(3);
            }
            if (candidate.length() >= 10) {
                out.add(candidate);
            }
        }
        return out;
    }

    public static boolean containsPersianDigits(@Nullable String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (isNonLatinDigit(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
