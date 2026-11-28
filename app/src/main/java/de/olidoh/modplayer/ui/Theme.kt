package de.olidoh.modplayer.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Amber = Color(0xFFFFB74D)
private val Teal = Color(0xFF4DD0E1)
private val Night = Color(0xFF1B1F3B)

@Composable
fun ModplayerTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(primary = Amber, secondary = Teal, background = Night, surface = Night)
        else -> lightColorScheme(primary = Color(0xFFE65100), secondary = Color(0xFF00838F))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Feste, angenehme Kachelfarben, abgeleitet aus dem Namen. */
private val tileColors = listOf(
    Color(0xFF5C6BC0), Color(0xFF26A69A), Color(0xFFEF6C00), Color(0xFF8E24AA),
    Color(0xFF00897B), Color(0xFFD81B60), Color(0xFF3949AB), Color(0xFF6D4C41),
    Color(0xFF7CB342), Color(0xFF039BE5),
)

fun tileColor(key: String): Color = tileColors[(key.hashCode() and 0x7fffffff) % tileColors.size]
