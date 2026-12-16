package com.servermanagerportal.mediaplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeThemeTest {
    @Test fun autoIsChristmasFromTheFirstToTheTwentySixthOfDecember() {
        assertEquals("default", NativeTheme.scheduled(11, 30))
        assertEquals("christmas", NativeTheme.scheduled(12, 1))
        assertEquals("christmas", NativeTheme.scheduled(12, 16))
        assertEquals("christmas", NativeTheme.scheduled(12, 26))
        assertEquals("default", NativeTheme.scheduled(12, 27))
        assertEquals("default", NativeTheme.scheduled(1, 1))
        assertEquals("default", NativeTheme.scheduled(7, 4))
    }

    @Test fun theSettingOffersAutoDefaultAndChristmas() {
        assertEquals(listOf("auto", "default", "christmas"), NativeTheme.keys)
    }
}
