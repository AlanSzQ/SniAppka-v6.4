package pl.sniadaniowcy.dostawy.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BrandBlue = Color(0xFF46B6FF)
val BrandBlack = Color(0xFF000000)
val BrandWhite = Color(0xFFFFFFFF)
val SoftGray = Color(0xFFF5F5F5)
val BorderGray = Color(0xFFE1E1E1)

private val Colors = lightColorScheme(
    primary = BrandBlack,
    onPrimary = BrandWhite,
    secondary = BrandBlue,
    onSecondary = BrandBlack,
    background = BrandWhite,
    onBackground = BrandBlack,
    surface = BrandWhite,
    onSurface = BrandBlack
)

@Composable
fun SniadaniowcyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Colors,
        content = content
    )
}
