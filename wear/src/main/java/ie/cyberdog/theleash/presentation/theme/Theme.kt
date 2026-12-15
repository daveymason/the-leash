package ie.cyberdog.theleash.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme

private val LeashColors = Colors(
    primary = Color(0xFF9A6A0F),
    primaryVariant = Color(0xFFC18A24),
    secondary = Color(0xFFD7B578),
    secondaryVariant = Color(0xFFE9D2A7),
    background = Color(0xFF090C0D),
    surface = Color(0xFF171C1D),
    error = Color(0xFFF97373),
    onPrimary = Color(0xFFFFFFFF),
    onSecondary = Color(0xFF111111),
    onBackground = Color(0xFFF4EEE3),
    onSurface = Color(0xFFF4EEE3),
    onError = Color(0xFF111111),
)

@Composable
fun TheLeashTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colors = LeashColors,
        content = content
    )
}