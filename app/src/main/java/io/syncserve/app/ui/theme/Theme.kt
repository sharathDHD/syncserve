package io.syncserve.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val SyncthingBlue = Color(0xFF0891B2)
private val SyncthingBlueDark = Color(0xFF4DD0E1)

private val LightColors = lightColorScheme(
    primary = SyncthingBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC5EAFA),
    secondary = Color(0xFF455A64),
    surface = Color(0xFFFAFAFA),
)

private val DarkColors = darkColorScheme(
    primary = SyncthingBlueDark,
    onPrimary = Color(0xFF00363D),
    primaryContainer = Color(0xFF004D57),
    secondary = Color(0xFF90A4AE),
)

/** App theme: a fresh take on Syncthing's blue. */
@Composable
fun SyncServeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography(),
        content = content,
    )
}
