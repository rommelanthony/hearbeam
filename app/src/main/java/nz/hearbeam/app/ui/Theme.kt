package nz.hearbeam.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

val RecordRed = Color(0xFFD32F2F)

@Composable
fun HearBeamTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) {
        darkColorScheme(primary = Color(0xFF7CC4F2), secondary = Color(0xFF9AD8C4))
    } else {
        lightColorScheme(primary = Color(0xFF0F5C8C), secondary = Color(0xFF1B7F68))
    }
    // Slightly larger type for accessibility.
    val base = Typography()
    val type = base.copy(
        bodyLarge = base.bodyLarge.copy(fontSize = 18.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 16.sp),
        labelLarge = base.labelLarge.copy(fontSize = 16.sp),
    )
    MaterialTheme(colorScheme = colors, typography = type, content = content)
}

fun formatMs(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
