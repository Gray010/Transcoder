package com.transcoder.app.ui

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.transcoder.core.Mode

/** Critically damped spring, or an instant change when the user has turned animations off. */
@Composable
fun <T> motionSpec(): FiniteAnimationSpec<T> {
    val resolver = LocalContext.current.contentResolver
    val reduced = remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    return if (reduced) snap() else spring(dampingRatio = 1f)
}

private fun style(size: Int, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) =
    TextStyle(fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = weight, letterSpacing = tracking.sp)

private val typography = Typography(
    displaySmall = style(34, FontWeight.Bold, -0.4f),
    titleMedium = style(17, FontWeight.SemiBold),
    bodyLarge = style(17),
    bodyMedium = style(15),
    bodySmall = style(13),
    labelLarge = style(15, FontWeight.Medium),
)

/** `background` is the page, `surface` the cards, `primary` the accent of the current mode. */
@Composable
fun TranscoderTheme(mode: Mode, content: @Composable () -> Unit) {
    val accent by animateColorAsState(
        if (mode == Mode.VIDEO) Color(0xFF0A84FF) else Color(0xFFFF2D55),
        motionSpec(),
        label = "accent",
    )
    val scheme = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color.Black,
            onBackground = Color.White,
            surface = Color(0xFF1C1C1E),
            surfaceContainerHigh = Color(0xFF2C2C2E),
            secondaryContainer = Color(0xFF2C2C2E),
            onSurface = Color.White,
            onSurfaceVariant = Color(0xFF98989F),
            outlineVariant = Color(0xFF38383A),
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color(0xFFF2F2F7),
            onBackground = Color.Black,
            surface = Color.White,
            surfaceContainerHigh = Color.White,
            secondaryContainer = Color(0xFFE5E5EA),
            onSurface = Color.Black,
            onSurfaceVariant = Color(0xFF6C6C70),
            outlineVariant = Color(0xFFC6C6C8),
        )
    }
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
