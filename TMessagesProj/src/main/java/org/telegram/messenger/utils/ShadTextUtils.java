/*
 * xArt Sh additions to the Telegram Android source.
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.telegram.messenger.utils;

import android.text.SpannableStringBuilder;
import android.text.Spanned;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text helpers used by the Shad-facing UI. Message records are never modified by these helpers. */
public final class ShadTextUtils {
    private static final Pattern IRANIAN_MOBILE = Pattern.compile(
            "(?<![0-9])(?:(?:\\+|00)?98[\\s().-]*0?)?0?9(?:[\\s().-]*[0-9]){9}(?![0-9])"
    );

    private ShadTextUtils() {
    }

    /** Converts Persian and Arabic-Indic decimal digits to ASCII while preserving any text spans. */
    public static CharSequence toLatinDigits(CharSequence input) {
        if (input == null || input.length() == 0) {
            return input;
        }

        StringBuilder normalized = null;
        for (int i = 0; i < input.length(); i++) {
            char current = input.charAt(i);
            char replacement = toLatinDigit(current);
            if (replacement != current) {
                if (normalized == null) {
                    normalized = new StringBuilder(input.length()).append(input, 0, i);
                }
                normalized.append(replacement);
            } else if (normalized != null) {
                normalized.append(current);
            }
        }
        if (normalized == null) {
            return input;
        }

        if (input instanceof Spanned) {
            SpannableStringBuilder result = new SpannableStringBuilder(input);
            for (int i = 0; i < input.length(); i++) {
                char replacement = toLatinDigit(input.charAt(i));
                if (replacement != input.charAt(i)) {
                    result.replace(i, i + 1, Character.toString(replacement));
                }
            }
            return result;
        }
        return normalized.toString();
    }

    /** String convenience overload for protocol-independent tests and search normalization. */
    public static String toLatinDigits(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        StringBuilder result = null;
        for (int i = 0; i < input.length(); i++) {
            char current = input.charAt(i);
            char replacement = toLatinDigit(current);
            if (replacement != current) {
                if (result == null) {
                    result = new StringBuilder(input.length()).append(input, 0, i);
                }
                result.append(replacement);
            } else if (result != null) {
                result.append(current);
            }
        }
        return result == null ? input : result.toString();
    }

    /** Returns Iranian mobile-number matches from text after digit normalization. */
    public static List<PhoneNumberMatch> findIranianMobileNumbers(CharSequence input) {
        if (input == null || input.length() == 0) {
            return Collections.emptyList();
        }
        String normalized = toLatinDigits(input.toString());
        Matcher matcher = IRANIAN_MOBILE.matcher(normalized);
        ArrayList<PhoneNumberMatch> matches = new ArrayList<>();
        while (matcher.find()) {
            String candidate = matcher.group();
            String digits = candidate.replaceAll("[^0-9]", "");
            if (digits.length() >= 11 && digits.length() <= 15) {
                matches.add(new PhoneNumberMatch(matcher.start(), matcher.end(), candidate, digits));
            }
        }
        return matches.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(matches);
    }

    private static char toLatinDigit(char value) {
        if (value >= '\u06F0' && value <= '\u06F9') {
            return (char) ('0' + value - '\u06F0');
        }
        if (value >= '\u0660' && value <= '\u0669') {
            return (char) ('0' + value - '\u0660');
        }
        return value;
    }

    /** Immutable range and normalized value for a detected Iranian mobile number. */
    public static final class PhoneNumberMatch {
        public final int start;
        public final int end;
        /** Digits and separators suitable for displaying/copying, with Persian digits normalized. */
        public final String displayValue;
        /** Digits only, for comparisons and phone-field normalization. */
        public final String digitsOnly;

        private PhoneNumberMatch(int start, int end, String displayValue, String digitsOnly) {
            this.start = start;
            this.end = end;
            this.displayValue = displayValue;
            this.digitsOnly = digitsOnly;
        }
    }
}
