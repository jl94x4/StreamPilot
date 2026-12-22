package com.servermanagerportal.mediaplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandLogoTest {
    private fun picture(opaque: Int, clear: Int) = IntArray(opaque + clear) { if (it < opaque) 0xFF231F20.toInt() else 0 }

    @Test fun aSolidPlateFillsThePicture() = assertTrue(BrandLogo.mostlyOpaque(picture(95, 5)))

    // EVOKE: black frames and letters on a clear ground, about a quarter of the picture inked
    @Test fun aFramedMarkOnAClearGroundIsNotAPlate() = assertFalse(BrandLogo.mostlyOpaque(picture(27, 73)))
}
