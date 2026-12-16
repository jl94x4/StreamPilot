package com.servermanagerportal.mediaplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeThemeTest {
    @Test fun autoIsChristmasFromTheFirstToTheTwentySixthOfDecember() {
        assertEquals("default", NativeTheme.scheduled(11, 30))
        assertEquals("christmas", NativeTheme.scheduled(12, 1))
        assertEquals("christmas", NativeTheme.scheduled(12, 16))
        assertEquals("christmas", NativeTheme.scheduled(12, 26))
        assertEquals("default", NativeTheme.scheduled(7, 4))
    }

    @Test fun autoIsNewYearFromTheTwentySeventhOfDecemberToTheFirstOfJanuary() {
        assertEquals("newyear", NativeTheme.scheduled(12, 27))
        assertEquals("newyear", NativeTheme.scheduled(12, 31))
        assertEquals("newyear", NativeTheme.scheduled(1, 1))
        assertEquals("default", NativeTheme.scheduled(1, 2))
    }

    @Test fun theYearCelebratedIsNextYearInDecember() {
        assertEquals(2027, NativeTheme.celebratedYear(12, 2026))
        assertEquals(2027, NativeTheme.celebratedYear(1, 2027))
    }

    @Test fun theSettingOffersAutoDefaultChristmasAndNewYear() {
        assertEquals(listOf("auto", "default", "christmas", "newyear"), NativeTheme.keys)
    }
}
