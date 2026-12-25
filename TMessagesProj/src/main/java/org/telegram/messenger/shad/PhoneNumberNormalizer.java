/*
 * xArt Sh — phone-number detection and digit normalization (pure Java).
 *
 * Converts Persian (U+06F0..U+06F9) and Arabic-Indic (U+0660..U+0669) digits
 * to English digits 1:1 (string length is preserved, so spans stay valid),
 * then finds phone-like numbers with pattern validation. The original server
 * message text is never modified; only presentation/copy output is normalized.
 *
 * Part of xArt Sh, derived from the Telegram Android source (GPL v2+, LICENSE).
 */
package org.telegram.messenger.shad;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Detects phone numbers in mixed-script text and normalizes their digits. */
public final class PhoneNumberNormalizer {

    private PhoneNumberNormalizer() {
    }

    /** A detected phone number inside a message text. */
    public static final class PhoneMatch {
        public final int start;
        public final int end;
        /** Digits as shown/copied: English digits only, '+' kept for +98 form. */
        public final String normalized;
        /** The matched substring of the original text. */
        public final String raw;

        public PhoneMatch(int start, int end, String normalized, String raw) {
            this.start = start;
            this.end = end;
            this.normalized = normalized;
            this.raw = raw;
        }
    }

    private static final Pattern MOBILE = Pattern.compile(
            "(?<![0-9+])(?:\\+98|98|0)?9[0-9]{9}(?![0-9])");
    private static final Pattern GENERIC = Pattern.compile(
            "(?<![0-9+])(?:\\+[0-9]{1,3}[ \\-]?)?(?:[0-9][ \\-]?){6,13}[0-9](?![0-9])");

    /** 1:1 digit conversion; length of the string is preserved. */
    public static String toEnglishDigits(String text) {
        if (text == null) {
            return null;
        }
        StringBuilder out = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char mapped = c;
            if (c >= '\u06F0' && c <= '\u06F9') {
                mapped = (char) ('0' + (c - '\u06F0'));
            } else if (c >= '\u0660' && c <= '\u0669') {
                mapped = (char) ('0' + (c - '\u0660'));
            }
            if (mapped != c) {
                if (out == null) {
                    out = new StringBuilder(text.length());
                    out.append(text, 0, i);
                }
                out.append(mapped);
            } else if (out != null) {
                out.append(c);
            }
        }
        return out == null ? text : out.toString();
    }

    public static boolean containsPersianOrArabicDigits(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\u06F0' && c <= '\u06F9') || (c >= '\u0660' && c <= '\u0669')) {
                return true;
            }
        }
        return false;
    }

    private static String digitsOnly(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Canonical copy form: +98… stays international, 09… stays national. */
    private static String canonicalCopyForm(String matchedNormalized) {
        String digits = digitsOnly(matchedNormalized);
        if (matchedNormalized.startsWith("+")) {
            return "+" + digits;
        }
        if (digits.length() == 12 && digits.startsWith("98")) {
            return "+" + digits;
        }
        return digits;
    }

    private static boolean overlaps(List<PhoneMatch> list, int start, int end) {
        for (PhoneMatch m : list) {
            if (start < m.end && end > m.start) {
                return true;
            }
        }
        return false;
    }

    /**
     * Finds phone numbers in already-normalized or mixed-script text.
     * Mobile pattern (Iranian 9xxxxxxxxx with 0/+98/98 prefix) wins; a generic
     * 7–15 digit international pattern is used otherwise. Generic matches that
     * are just a longer digit run are rejected by the digit-count check.
     */
    public static List<PhoneMatch> findPhoneNumbers(String text) {
        List<PhoneMatch> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        String normalizedText = toEnglishDigits(text);

        Matcher mobile = MOBILE.matcher(normalizedText);
        while (mobile.find()) {
            String matched = mobile.group();
            result.add(new PhoneMatch(mobile.start(), mobile.end(),
                    canonicalCopyForm(matched), text.substring(mobile.start(), mobile.end())));
        }

        Matcher generic = GENERIC.matcher(normalizedText);
        while (generic.find()) {
            String matched = generic.group();
            String digits = digitsOnly(matched);
            if (digits.length() < 7 || digits.length() > 15) {
                continue;
            }
            if (overlaps(result, generic.start(), generic.end())) {
                continue;
            }
            result.add(new PhoneMatch(generic.start(), generic.end(),
                    canonicalCopyForm(matched), text.substring(generic.start(), generic.end())));
        }

        result.sort((a, b) -> Integer.compare(a.start, b.start));
        return result;
    }

    /** Display form of a message text with detected numbers in English digits. */
    public static String normalizeDisplayText(String text) {
        return toEnglishDigits(text);
    }
}
