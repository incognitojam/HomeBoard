package com.evofactory.homeboard

import android.graphics.Bitmap
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class ArtworkRing { White, Black, Double }

// ContentScale.Crop centres the visible rectangle. Ignore the rounded corners and
// sample just inside each side, where the focus stroke will cover the artwork.
internal fun artworkRing(
    source: IntSize, tile: IntSize, background: Color, pixel: (Int, Int) -> Int,
): ArtworkRing {
    val scale = minOf(source.width.toFloat() / tile.width, source.height.toFloat() / tile.height)
    val width = tile.width * scale
    val height = tile.height * scale
    val light = IntArray(4)
    fun sample(side: Int, u: Float, v: Float) {
        val x = ((source.width - width) / 2 + u * width).toInt()
        val y = ((source.height - height) / 2 + v * height).toInt()
        if (Color(pixel(x, y)).compositeOver(background).luminance() > 0.18f) light[side]++
    }
    for (i in 1..10) {
        val t = i / 11f
        sample(0, t, 0.025f)
        sample(1, t, 0.975f)
        sample(2, 0.025f, t)
        sample(3, 0.975f, t)
    }
    return when {
        light.all { it <= 2 } -> ArtworkRing.White
        light.all { it >= 8 } -> ArtworkRing.Black
        else -> ArtworkRing.Double
    }
}

@Composable
internal fun Modifier.artworkFocus(image: ImageBitmap?, background: Color, width: Dp = 3.dp, enabled: Boolean = true): Modifier {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var focused by remember { mutableStateOf(false) }
    val ring by produceState(ArtworkRing.Double, image, size, background) {
        val target = size
        if (target.width == 0 || target.height == 0) return@produceState
        value = if (image == null) {
            if (background.luminance() > 0.18f) ArtworkRing.Black else ArtworkRing.White
        } else withContext(Dispatchers.Default) {
            val bitmap = image.asAndroidBitmap()
            if (bitmap.config == Bitmap.Config.HARDWARE) ArtworkRing.Double
            else artworkRing(IntSize(image.width, image.height), target, background, bitmap::getPixel)
        }
    }
    val tile = onSizeChanged { size = it }.onFocusChanged { focused = it.hasFocus }
    if (!focused || !enabled) return tile
    val shape = RoundedCornerShape(8.dp)
    return when (ring) {
        ArtworkRing.White -> tile.border(width, Color.White, shape)
        // A thin outer keyline keeps the dark stroke visible against the dashboard.
        ArtworkRing.Black -> tile.border(1.dp, Color.White, shape).border(width + 1.dp, Color.Black, shape)
        ArtworkRing.Double -> tile.border(2.dp, Color.White, shape).border(4.dp, Color.Black, shape)
    }
}
