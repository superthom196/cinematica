package io.github.superthom196.cinematica.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/**
 * The accent colours the viewer can pick in Settings, in rainbow order. Each is a fill dark enough
 * for [onFill] text, and a bright tint that reads on [CinematicaColors.Background].
 */
enum class AccentColour(val key: String, val label: String, val fill: Color, val bright: Color, val onFill: Color) {
    Red("red", "Red", Color(0xFFDC2626), Color(0xFFF87171), Color(0xFFFEF2F2)),
    Orange("orange", "Orange", Color(0xFFEA580C), Color(0xFFFB923C), Color(0xFFFFF7ED)),
    Green("green", "Green", Color(0xFF16A34A), Color(0xFF4ADE80), Color(0xFFF0FDF4)),
    Blue("blue", "Blue", Color(0xFF2563EB), Color(0xFF60A5FA), Color(0xFFEFF6FF)),
    /** The 4K purple: the original accent, and the default. */
    Purple("purple", "Purple", Color(0xFF7C3AED), Color(0xFFA78BFA), Color(0xFFF5F3FF));

    companion object {
        fun fromKey(key: String?): AccentColour = entries.firstOrNull { it.key == key } ?: Purple
    }
}

object CinematicaColors {
    /** Which [AccentColour] the getters below answer with; set by [CinematicaTheme]. */
    internal var accent by mutableStateOf(AccentColour.Purple)

    // Neutral charcoal greys, so posters and the accent carry the colour.
    val Background = Color(0xFF181818)
    val Surface = Color(0xFF232323)
    val SurfaceHigh = Color(0xFF2E2E2E)
    /** The app's one accent, whichever the viewer chose. State-backed, so a change recolours everything. */
    val Accent: Color get() = accent.fill
    val AccentBright: Color get() = accent.bright
    val OnAccent: Color get() = accent.onFill
    val Text = Color(0xFFF5F5F5)
    val Muted = Color(0xFF9E9E9E)
    val Focus = Color(0xFFFFFFFF)
    val Danger = Color(0xFFE5533D)
    /** The recency bonus on a rating badge: the phone page's `.rate .bo` light blue. */
    val Boost = Color(0xFF7DD3FC)
    val Warn = Color(0xFFE8B33C)
    val Good = Color(0xFF5BC18A)
}

/** Ten-foot typography: big headings, compact body text (a TV grid gets cluttered fast). */
private val tvTypography = Typography(
    displayLarge = TextStyle(fontSize = 64.sp, lineHeight = 72.sp, fontWeight = FontWeight.SemiBold),
    displayMedium = TextStyle(fontSize = 48.sp, lineHeight = 56.sp, fontWeight = FontWeight.SemiBold),
    displaySmall = TextStyle(fontSize = 40.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold),
    headlineLarge = TextStyle(fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Medium),
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 18.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun CinematicaTheme(accent: AccentColour = AccentColour.Purple, content: @Composable () -> Unit) {
    SideEffect { CinematicaColors.accent = accent }
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = CinematicaColors.Accent,
            onPrimary = CinematicaColors.OnAccent,
            secondary = CinematicaColors.Accent,
            background = CinematicaColors.Background,
            onBackground = CinematicaColors.Text,
            surface = CinematicaColors.Surface,
            onSurface = CinematicaColors.Text,
            surfaceVariant = CinematicaColors.SurfaceHigh,
            onSurfaceVariant = CinematicaColors.Muted,
            border = CinematicaColors.Focus,
            error = CinematicaColors.Danger,
        ),
        typography = tvTypography,
    ) {
        // tv-material's default content colour outside a Surface is dark; our screens sit on a dark background.
        CompositionLocalProvider(LocalContentColor provides CinematicaColors.Text, content = content)
    }
}

/**
 * The name beside the logo: bold capitals, widely spaced, in the TV's own font. Sized by the caller to the logo beside it ([Wordmark]).
 */
val WordmarkType = TextStyle(fontWeight = FontWeight.Bold, letterSpacing = 0.1.em)

/** The header's tabs (Movies, Series…): bold spaced capitals, sized so the header's buttons still fit. */
val TabType = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.12.em)

/** Section headings: small, bold, letter-spaced, in muted capitals. */
val HeadingType = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.16.em)
