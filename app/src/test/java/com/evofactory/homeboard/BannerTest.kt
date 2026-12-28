package com.evofactory.homeboard

import org.junit.Assert.assertEquals
import org.junit.Test

class BannerTest {
    private fun shift(drawn: IntRange) = centringShift(320, 180) { x, y -> if (x in drawn && y in 60..110) 1 else 0 }

    @Test fun logoAgainstAnEdgeMovesToTheMiddle() {
        assertEquals(-80, shift(160..319))
        assertEquals(80, shift(0..159))
    }

    @Test fun centredOrEmptyBannersStayPut() {
        assertEquals(0, shift(80..239))
        assertEquals(0, shift(IntRange.EMPTY))
    }
}
