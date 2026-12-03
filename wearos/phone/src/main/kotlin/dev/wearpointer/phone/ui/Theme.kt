package dev.wearpointer.phone.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The watch app's instrument palette (wearos/app/.../ui/RemoteScreen.kt).
internal val PitchBlack = Color(0xFF000000)
internal val SurfaceIdle = Color(0xFF131519)
internal val SurfaceElevated = Color(0xFF1B1E24)
internal val SurfaceDrag = Color(0xFF07251C)
internal val SurfacePaused = Color(0xFF231807)
internal val BorderSubtle = Color(0xFF272A32)
internal val BorderStrong = Color(0xFF3E434F)
internal val TextPrimary = Color(0xFFF4F4F5)
internal val TextSecondary = Color(0xFFA1A1AA)
internal val TextMuted = Color(0xFF71717A)
internal val AccentEmerald = Color(0xFF10B981)
internal val AccentAmber = Color(0xFFF59E0B)
internal val AccentRose = Color(0xFFF43F5E)

private val Colors = darkColorScheme(
    primary = AccentEmerald,
    onPrimary = PitchBlack,
    primaryContainer = SurfaceDrag,
    onPrimaryContainer = TextPrimary,
    secondary = AccentAmber,
    onSecondary = PitchBlack,
    secondaryContainer = SurfaceElevated,
    onSecondaryContainer = TextPrimary,
    background = PitchBlack,
    onBackground = TextPrimary,
    surface = PitchBlack,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = SurfaceIdle,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = SurfaceElevated,
    outline = BorderStrong,
    outlineVariant = BorderSubtle,
    error = AccentRose,
    onError = PitchBlack,
)

/** Always dark: the app is used while looking at another screen, often in a dim room. */
@Composable
fun WearPointerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
