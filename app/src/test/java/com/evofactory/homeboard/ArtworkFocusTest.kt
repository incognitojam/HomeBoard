package com.evofactory.homeboard

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkFocusTest {
    private val square = IntSize(100, 100)
    private val white = 0xffffffff.toInt()
    private val dark = 0xff112244.toInt()

    @Test fun borderContrastsWithThePerimeterRatherThanTheCentre() {
        assertEquals(ArtworkRing.White, artworkRing(square, square, Color.White) { x, y ->
            if (x in 5..94 && y in 5..94) white else dark
        })
        assertEquals(ArtworkRing.Black, artworkRing(square, square, Color.Black) { _, _ -> white })
        assertEquals(ArtworkRing.Double, artworkRing(square, square, Color.Black) { x, _ ->
            if (x < 50) white else dark
        })
    }

    @Test fun oneBrightStripeNeedsBothColours() {
        assertEquals(ArtworkRing.Double, artworkRing(square, square, Color.Black) { x, y ->
            if (x in 20..80 && y < 5) white else dark
        })
    }

    @Test fun centreCropExcludesHiddenEdgesInEitherOrientation() {
        val wide = IntSize(200, 100)
        fun stripes(x: Int) = if (x in 50..149) white else dark
        assertEquals(ArtworkRing.Double, artworkRing(wide, wide, Color.Black) { x, _ -> stripes(x) })
        assertEquals(ArtworkRing.Black, artworkRing(wide, square, Color.Black) { x, _ -> stripes(x) })
        assertEquals(ArtworkRing.Black, artworkRing(IntSize(100, 200), square, Color.Black) { _, y -> stripes(y) })
    }

    @Test fun transparentPixelsPickUpTheTileBackground() {
        assertEquals(ArtworkRing.White, artworkRing(square, square, Color.Black) { _, _ -> 0x00ffffff })
        assertEquals(ArtworkRing.Black, artworkRing(square, square, Color.White) { _, _ -> 0 })
    }
}
