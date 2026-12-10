package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryLettersTest {
    @Test fun articlesAreSkippedAndNonLettersAreHash() {
        assertEquals("M", LibraryLetters.letterOf("The Matrix"))
        assertEquals("Q", LibraryLetters.letterOf("  A Quiet Place"))
        assertEquals("E", LibraryLetters.letterOf("An Education"))
        assertEquals("T", LibraryLetters.letterOf("Theory of Everything"))
        assertEquals("#", LibraryLetters.letterOf("2 Guns"))
        assertEquals("#", LibraryLetters.letterOf("#WorstChristmasEver"))
        assertEquals("#", LibraryLetters.letterOf(""))
        assertEquals("#", LibraryLetters.letterOf(null))
        assertEquals("#", LibraryLetters.letterOf("Édith"))
    }

    @Test fun theBarIsTheLibrarysOwnLettersOrTheStaticAlphabet() {
        assertEquals(27, LibraryLetters.bar(null).size)
        assertEquals("#" to "#", LibraryLetters.bar(JSONArray()).first())
        val own = LibraryLetters.bar(JSONArray("""[{"key":"0","title":"#"},{"key":"a","title":"A"}]"""))
        assertEquals(listOf("0" to "#", "a" to "A"), own)
    }

    @Test fun theMarkedLetterPrefersTheScrollThenTheJump() {
        val bar = listOf("0" to "#", "a" to "A")
        assertEquals("B", LibraryLetters.marked("b", "a", bar))
        assertEquals("A", LibraryLetters.marked("", "a", bar))
        assertEquals("Q", LibraryLetters.marked("", "q", bar))
        assertEquals("", LibraryLetters.marked("", "", bar))
    }
}
