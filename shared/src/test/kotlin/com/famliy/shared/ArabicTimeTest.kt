package com.famliy.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class ArabicTimeTest {
    private fun ago(minutes: Long) = arabicAgo(0, minutes * 60_000)

    @Test fun `elapsed time agrees with its number`() {
        assertEquals("الآن", ago(0))
        assertEquals("الآن", arabicAgo(5_000, 0))
        assertEquals("قبل دقيقة", ago(1))
        assertEquals("قبل دقيقتين", ago(2))
        assertEquals("قبل 3 دقائق", ago(3))
        assertEquals("قبل 11 دقيقة", ago(11))
        assertEquals("قبل ساعة", ago(60))
        assertEquals("قبل 23 ساعة", ago(24 * 60 - 1))
        assertEquals("قبل يومين", ago(2 * 24 * 60))
    }

    @Test fun `durations agree with their number`() {
        assertEquals("0 دقيقة", arabicDuration(0))
        assertEquals("دقيقتان", arabicDuration(2))
        assertEquals("ساعة", arabicDuration(60))
        assertEquals("ساعتان و5 دقائق", arabicDuration(125))
        assertEquals("3 ساعات و40 دقيقة", arabicDuration(220))
    }
}
