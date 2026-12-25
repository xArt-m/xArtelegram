package org.telegram.messenger.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class ShadTextUtilsTest {
    @Test
    public void convertsPersianAndArabicIndicDigitsWithoutChangingOtherText() {
        assertEquals("Call 09123456789 at 123; unchanged", ShadTextUtils.toLatinDigits(
                "Call ۰۹۱۲۳۴۵۶۷۸۹ at ١٢٣; unchanged"));
    }

    @Test
    public void returnsTheOriginalStringWhenThereAreNoLocalizedDigits() {
        String input = "xArt Sh 1.05";
        assertSame(input, ShadTextUtils.toLatinDigits(input));
    }

    @Test
    public void detectsLocalAndInternationalIranianMobileNumbers() {
        String text = "تماس ۰۹۱۲ ۳۴۵ ۶۷۸۹ یا +98 912 345 6789 یا 0098 9123456789";
        List<ShadTextUtils.PhoneNumberMatch> numbers = ShadTextUtils.findIranianMobileNumbers(text);

        assertEquals(3, numbers.size());
        assertEquals("0912 345 6789", numbers.get(0).displayValue);
        assertEquals("09123456789", numbers.get(0).digitsOnly);
        assertEquals("+98 912 345 6789", numbers.get(1).displayValue);
        assertEquals("0098 9123456789", numbers.get(2).displayValue);
        assertTrue(numbers.get(0).start >= 0);
        assertTrue(numbers.get(0).end > numbers.get(0).start);
    }

    @Test
    public void doesNotReportShortNumbersAsPhoneNumbers() {
        assertTrue(ShadTextUtils.findIranianMobileNumbers("شماره ۱۲۳۴۵۶۷۸۹").isEmpty());
        assertFalse(ShadTextUtils.findIranianMobileNumbers("شماره 09123456789").isEmpty());
    }
}
