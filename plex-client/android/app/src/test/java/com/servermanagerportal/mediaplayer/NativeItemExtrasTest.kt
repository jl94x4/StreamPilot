package com.servermanagerportal.mediaplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeItemExtrasTest {
    @Test fun deviceMemoryRoundsLikeChromium() {
        assertEquals(2.0, NativeItemExtras.approxDeviceMemoryGb(1900), 0.0)
        assertEquals(4.0, NativeItemExtras.approxDeviceMemoryGb(3800), 0.0)
        assertEquals(1.0, NativeItemExtras.approxDeviceMemoryGb(1024), 0.0)
        assertEquals(8.0, NativeItemExtras.approxDeviceMemoryGb(15000), 0.0)
    }
}
