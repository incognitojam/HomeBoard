// Modified for HomeBoard One: shared dashboard type and contrast.
package com.evofactory.homeboard

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.darkColorScheme

internal val HomeHeading = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
internal val HomeBody = TextStyle(fontSize = 16.sp, lineHeight = 20.sp)

/**
 * The launcher's colors, dimmed for a dark room. The library's components read these too, so
 * screens use the scheme rather than their own colors:
 * - surfaceVariant: panels, dialogs and inactive buttons
 * - onSurface: text, and the fill of the item the remote is on
 * - onSurfaceVariant: secondary text and the text of inactive buttons
 * - border: the outline of the item the remote is on
 */
val AppColorScheme = darkColorScheme(
    surface = Color(0xFF141418),
    surfaceVariant = Color(0xFF29292E),
    onSurface = Color(0xFFECEBF0),
    onSurfaceVariant = Color(0xFFBDBDC6),
    inverseSurface = Color(0xFFECEBF0),
)

/** A step above surfaceVariant: menus over panels, buttons on dialogs, the card gone into */
val RaisedSurface = Color(0xFF3B3B42)

/** A step above RaisedSurface: buttons on a raised card */
val HigherSurface = Color(0xFF504E55)

/** A switch that's on: its track, the blue of the remote's blue button, and its knob */
val SwitchOn = Color(0xFF5A8FD9)
val SwitchKnob = Color(0xFFEDEBF0)

// A climate preset's button when it's the one on, as design/tokens.json's presetFrost…
val PresetFrost = Color(0xFF9B6FD6)
val PresetEco = Color(0xFF5A8FD9)
val PresetStandby = Color(0xFF5FB36A)
val PresetComfort = Color(0xFFF08C3A)
val PresetAuto = Color(0xFFEDEBF0)

// A climate's mode in its reading, as design/tokens.json's climateHeat and climateCool
val ClimateHeat = Color(0xFFF08C3A)
val ClimateCool = Color(0xFF5A8FD9)

/** A step below onSurfaceVariant: figures that are only there if you look for them */
val FaintText = Color(0xFF6E6C72)
