package com.identixia.face.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun hex(value: Long) = Color(0xff000000 or value)

/** The Identixia design tokens, shared with every Identixia UI kit (packages/brand/tokens.json). */
object IdentixiaColors {
    val brand = hex(0x0B3FC4)
    val brandDeep = hex(0x072A8C)
    val cyan = hex(0x00D4FF)
    val night = hex(0x06143A)
    val night2 = hex(0x0A2E8C)
    val ink = hex(0x0B1B3A)
    val inkSoft = hex(0x4A5B78)
    val inkFaint = hex(0x8592AA)
    val canvas = hex(0xF3F6FC)
    val surface = Color.White
    val surfaceAlt = hex(0xF7F9FE)
    val line = hex(0xE1E7F2)
    val pass = hex(0x0E9F6E)
    val passBackground = hex(0xE8F8F1)
    val fail = hex(0xE5484D)
    val failBackground = hex(0xFDEDEE)
    val warn = hex(0xD9822B)
    val warnBackground = hex(0xFFF4E5)
    val faces = listOf(0x0B5BF0L, 0xF06B2CL, 0x0E9F6EL, 0xB348E0L, 0xE0A800L, 0x00B3D6L, 0xE5484DL, 0x5B6B7FL).map(::hex)

    fun face(index: Int) = faces[index % faces.size]
}

object IdentixiaBrushes {
    val gradient = Brush.horizontalGradient(listOf(hex(0x0036F0), hex(0x00B8F0)))
    val mark = Brush.linearGradient(listOf(hex(0x0036F0), hex(0x00E5FF)))
    val night = Brush.linearGradient(listOf(IdentixiaColors.night, hex(0x0A2466), IdentixiaColors.night2))
}

/** Material 3 with the Identixia colors. Wrap Identixia screens in it. */
@Composable
fun IdentixiaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = IdentixiaColors.brand, onPrimary = Color.White, secondary = IdentixiaColors.cyan,
            background = IdentixiaColors.canvas, surface = Color.White, onSurface = IdentixiaColors.ink, onBackground = IdentixiaColors.ink,
            outline = IdentixiaColors.line, error = IdentixiaColors.fail,
        ),
        typography = Typography(),
        content = content,
    )
}

/** The Identixia wordmark: dark letters on light backgrounds, white letters on dark ones. */
@Composable
fun IdentixiaLogo(modifier: Modifier = Modifier, onDark: Boolean = false) {
    Image(painterResource(if (onDark) R.drawable.identixia_logo_white else R.drawable.identixia_logo), "Identixia", modifier)
}

/** A white card with a soft shadow. */
fun Modifier.card(padding: Dp = 18.dp, radius: Dp = 20.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .shadow(10.dp, shape, ambientColor = IdentixiaColors.ink.copy(alpha = 0.06f), spotColor = IdentixiaColors.ink.copy(alpha = 0.1f))
        .background(IdentixiaColors.surface, shape)
        .padding(padding)
}
