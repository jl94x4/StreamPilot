package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ItemStoreTest {
    @Before fun reset() = ItemStore.clear()

    @Test fun patchesMergeAndKeepUntouchedFields() {
        ItemStore.publish("5", UserStatePatch(watched = false, viewOffsetMs = 90_000))
        val s = ItemStore.publish("5", UserStatePatch(watchlisted = true))!!
        assertEquals(false, s.watched); assertEquals(90_000L, s.viewOffsetMs); assertEquals(true, s.watchlisted)
    }

    @Test fun markWatchedClearsProgress() {
        ItemStore.publish("7", UserStatePatch(viewOffsetMs = 5_000))
        val s = ItemStore.publish("7", UserStatePatch(watched = true, viewOffsetMs = 0))!!
        assertEquals(true, s.watched); assertEquals(0L, s.viewOffsetMs)
    }

    @Test fun keysAreDigitsAndEmptyIsIgnored() {
        assertEquals("12", ItemStore.keyOf("/library/metadata/12"))
        assertNull(ItemStore.publish("", UserStatePatch(watched = true)))
    }
}
