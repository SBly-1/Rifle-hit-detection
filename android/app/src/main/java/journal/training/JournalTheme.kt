package journal.training

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val paper = lightColorScheme(
    inverseSurface = Color(0xFF143D30), inverseOnSurface = Color(0xFFF0F7ED), inversePrimary = Color(0xFFD8F4A8),
    primary = Color(0xFF175A45), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8EFD9), onPrimaryContainer = Color(0xFF133C2C),
    secondary = Color(0xFF526637), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2F2BE), onSecondaryContainer = Color(0xFF354623),
    tertiary = Color(0xFF87521D), tertiaryContainer = Color(0xFFF9E6C7), onTertiaryContainer = Color(0xFF664119),
    background = Color(0xFFF7F8F2), onBackground = Color(0xFF172920),
    surface = Color(0xFFFAFBF6), onSurface = Color(0xFF172920),
    surfaceVariant = Color(0xFFE4E9DD), onSurfaceVariant = Color(0xFF48584D),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F3EA),
    surfaceContainer = Color(0xFFEBEFE5), surfaceContainerHigh = Color(0xFFE6EBDD),
    surfaceContainerHighest = Color(0xFFDFE5D9), outline = Color(0xFF718174), outlineVariant = Color(0xFFCBD4C7),
)
private val night = darkColorScheme(
    inverseSurface = Color(0xFFC9DFCB), inverseOnSurface = Color(0xFF1D3626), inversePrimary = Color(0xFF295C39),
    primary = Color(0xFFA1D6AF), onPrimary = Color(0xFF103823),
    primaryContainer = Color(0xFF2D503B), onPrimaryContainer = Color(0xFFD6EFD9),
    secondary = Color(0xFFC7DE9D), onSecondary = Color(0xFF283816),
    secondaryContainer = Color(0xFF3A4B29), onSecondaryContainer = Color(0xFFE2F2BE),
    tertiary = Color(0xFFEDC38F), tertiaryContainer = Color(0xFF523E26), onTertiaryContainer = Color(0xFFF5DCB9),
    background = Color(0xFF101A14), onBackground = Color(0xFFE3EBDF),
    surface = Color(0xFF142018), onSurface = Color(0xFFE3EBDF),
    surfaceVariant = Color(0xFF37463A), onSurfaceVariant = Color(0xFFB8C6B9),
    surfaceContainerLowest = Color(0xFF15221A), surfaceContainerLow = Color(0xFF19271E),
    surfaceContainer = Color(0xFF203025), surfaceContainerHigh = Color(0xFF29392E),
    surfaceContainerHighest = Color(0xFF344438), outline = Color(0xFF8A9B8B), outlineVariant = Color(0xFF425346),
)
private val base = Typography()
private val journalType = Typography(
    headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
        fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.8).sp),
    headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
        letterSpacing = (-0.6).sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
internal fun JournalTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else paper, typography = journalType, content = content)
}
