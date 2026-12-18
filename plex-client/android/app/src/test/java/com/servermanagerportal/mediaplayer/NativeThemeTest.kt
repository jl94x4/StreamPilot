package com.servermanagerportal.mediaplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeThemeTest {
    @Test fun autoIsChristmasFromTheFirstToTheTwentySixthOfDecember() {
        assertEquals("default", NativeTheme.scheduled(11, 30))
        assertEquals("christmas", NativeTheme.scheduled(12, 1))
        assertEquals("christmas", NativeTheme.scheduled(12, 16))
        assertEquals("christmas", NativeTheme.scheduled(12, 26))
        assertEquals("summer", NativeTheme.scheduled(7, 4)) // summer runs 21 June - 31 August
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

    @Test fun theSettingOffersAutoDefaultAndEverySeasonalTheme() {
        assertEquals(listOf("auto", "default", "christmas", "newyear", "halloween", "bonfire", "valentines", "easter", "stpatricks", "lunar", "summer", "diwali", "eid", "hanukkah", "birthday"), NativeTheme.keys)
    }

    @Test fun autoRunsValentinesHalloweenAndBonfireNightOnTheirDates() {
        assertEquals("default", NativeTheme.scheduled(2, 6, 2028))
        assertEquals("valentines", NativeTheme.scheduled(2, 7, 2028))
        assertEquals("valentines", NativeTheme.scheduled(2, 14, 2028))
        assertEquals("default", NativeTheme.scheduled(2, 15, 2028))
        assertEquals("default", NativeTheme.scheduled(10, 23, 2027))
        assertEquals("halloween", NativeTheme.scheduled(10, 24, 2027))
        assertEquals("halloween", NativeTheme.scheduled(10, 31, 2027))
        assertEquals("bonfire", NativeTheme.scheduled(11, 1, 2027))
        assertEquals("bonfire", NativeTheme.scheduled(11, 6, 2027))
        assertEquals("default", NativeTheme.scheduled(11, 7, 2027))
    }

    @Test fun autoRunsDiwaliEidAndTheBirthday() {
        // 2027: Diwali is 29 October (two days either side), but Halloween night keeps its theme
        assertEquals("halloween", NativeTheme.scheduled(10, 26, 2027))
        assertEquals("diwali", NativeTheme.scheduled(10, 27, 2027))
        assertEquals("diwali", NativeTheme.scheduled(10, 30, 2027))
        assertEquals("halloween", NativeTheme.scheduled(10, 31, 2027))
        // 2026: Diwali is 8 November, Bonfire Night (1-6) is first
        assertEquals("bonfire", NativeTheme.scheduled(11, 5, 2026))
        assertEquals("diwali", NativeTheme.scheduled(11, 7, 2026))
        assertEquals("diwali", NativeTheme.scheduled(11, 10, 2026))
        assertEquals("default", NativeTheme.scheduled(11, 11, 2026))
        // 2026: Eid al-Fitr is 20 March, the day before to two days after
        assertEquals("default", NativeTheme.scheduled(3, 18, 2026))
        assertEquals("eid", NativeTheme.scheduled(3, 19, 2026))
        assertEquals("eid", NativeTheme.scheduled(3, 22, 2026))
        // 2027: Eid (9 March) gives way to St Patrick's Day from the 10th
        assertEquals("eid", NativeTheme.scheduled(3, 9, 2027))
        assertEquals("stpatricks", NativeTheme.scheduled(3, 10, 2027))
        // Hanukkah is never scheduled: December stays Christmas
        assertEquals("christmas", NativeTheme.scheduled(12, 10, 2026))
        // the birthday wins on its day, and only then
        NativeTheme.birthday = "07-04"
        try {
            assertEquals("birthday", NativeTheme.scheduled(7, 4, 2027))
            assertEquals("summer", NativeTheme.scheduled(7, 5, 2027))
            NativeTheme.birthday = "12-25"
            assertEquals("birthday", NativeTheme.scheduled(12, 25, 2027))
        } finally { NativeTheme.birthday = "" }
    }

    @Test fun autoRunsStPatricksLunarNewYearAndSummer() {
        assertEquals("default", NativeTheme.scheduled(3, 7, 2027))
        assertEquals("stpatricks", NativeTheme.scheduled(3, 10, 2027))
        assertEquals("stpatricks", NativeTheme.scheduled(3, 17, 2027))
        assertEquals("default", NativeTheme.scheduled(3, 18, 2027))
        // 2027: Lunar New Year is 6 February, the window runs the day before to 7 days after
        assertEquals("default", NativeTheme.scheduled(2, 4, 2027))
        assertEquals("lunar", NativeTheme.scheduled(2, 5, 2027))
        assertEquals("lunar", NativeTheme.scheduled(2, 12, 2027))
        assertEquals("valentines", NativeTheme.scheduled(2, 13, 2027)) // Valentine's Day keeps its theme
        assertEquals("valentines", NativeTheme.scheduled(2, 14, 2027))
        assertEquals("default", NativeTheme.scheduled(6, 20, 2027))
        assertEquals("summer", NativeTheme.scheduled(6, 21, 2027))
        assertEquals("summer", NativeTheme.scheduled(8, 31, 2027))
        assertEquals("default", NativeTheme.scheduled(9, 1, 2027))
    }

    @Test fun easterSundayFollowsTheComputus() {
        assertEquals(420, NativeTheme.easter(2025))
        assertEquals(405, NativeTheme.easter(2026))
        assertEquals(328, NativeTheme.easter(2027))
        assertEquals(416, NativeTheme.easter(2028))
    }

    @Test fun autoIsEasterFromPalmSundayToEasterMonday() {
        // 2027: Easter Sunday 28 March
        assertEquals("default", NativeTheme.scheduled(3, 20, 2027))
        assertEquals("easter", NativeTheme.scheduled(3, 21, 2027))
        assertEquals("easter", NativeTheme.scheduled(3, 28, 2027))
        assertEquals("easter", NativeTheme.scheduled(3, 29, 2027))
        assertEquals("default", NativeTheme.scheduled(3, 30, 2027))
        // 2026: Easter Sunday 5 April, the window crosses the month end
        assertEquals("easter", NativeTheme.scheduled(3, 29, 2026))
        assertEquals("easter", NativeTheme.scheduled(4, 6, 2026))
        assertEquals("default", NativeTheme.scheduled(4, 7, 2026))
    }

    @Test fun decorationStrengthKeepsOnlyWhatItAllows() {
        try {
            NativeTheme.apply("christmas", "full")
            assertEquals(true, NativeTheme.snow); assertEquals(true, NativeTheme.tinsel); assertEquals(true, NativeTheme.motion)
            NativeTheme.apply("christmas", "still")
            assertEquals(false, NativeTheme.snow); assertEquals(true, NativeTheme.tinsel); assertEquals(true, NativeTheme.lights); assertEquals(false, NativeTheme.motion)
            NativeTheme.apply("newyear", "still")
            assertEquals(false, NativeTheme.fireworks); assertEquals(true, NativeTheme.sky) // the bunting stays, still
            NativeTheme.apply("newyear", "lights")
            assertEquals(false, NativeTheme.sky); assertEquals(false, NativeTheme.tinsel); assertEquals(true, NativeTheme.lights); assertEquals(0, NativeTheme.fadeWarm)
        } finally {
            NativeTheme.apply("default", "full")
        }
    }
}
