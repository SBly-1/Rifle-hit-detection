package journal.training

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val coffeeInk = Color(0xFF2C1D16)
private val mocha = Color(0xFF573521)
private val cream = Color(0xFFF7EFE5)
private val oat = Color(0xFFDFC8B0)
private val cocoa = Color(0xFF211914)
private val caramel = Color(0xFFF2C097)
private val milk = Color(0xFFFFF1E2)

private val paper = lightColorScheme(
    primary = mocha, onPrimary = Color(0xFFFFFBF6),
    primaryContainer = Color(0xFF694531), onPrimaryContainer = Color(0xFFFFF5E9),
    secondary = Color(0xFF6D513F), onSecondary = Color.White,
    secondaryContainer = oat, onSecondaryContainer = coffeeInk,
    tertiary = Color(0xFF795032), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF1D8B8), onTertiaryContainer = Color(0xFF52351F),
    background = cream, onBackground = coffeeInk, surface = cream, onSurface = coffeeInk,
    surfaceVariant = oat, onSurfaceVariant = Color(0xFF594638),
    surfaceContainerLowest = Color(0xFFFFFCF7), surfaceContainerLow = Color(0xFFF0E3D4),
    surfaceContainer = Color(0xFFEBDBCA), surfaceContainerHigh = Color(0xFFE5D1BC),
    surfaceContainerHighest = oat, surfaceDim = Color(0xFFDAC8B5), surfaceBright = Color(0xFFFFFCF7),
    outline = Color(0xFF866A53), outlineVariant = Color(0xFFB99E85), surfaceTint = mocha,
    inverseSurface = coffeeInk, inverseOnSurface = milk, inversePrimary = caramel,
)
private val night = darkColorScheme(
    primary = caramel, onPrimary = Color(0xFF342013),
    primaryContainer = Color(0xFF654733), onPrimaryContainer = Color(0xFFFFF3E4),
    secondary = Color(0xFFE0C3A8), onSecondary = cocoa,
    secondaryContainer = Color(0xFF584233), onSecondaryContainer = milk,
    tertiary = Color(0xFFE9B887), onTertiary = Color(0xFF362414),
    tertiaryContainer = Color(0xFF503B29), onTertiaryContainer = Color(0xFFFFDCB6),
    background = cocoa, onBackground = milk, surface = cocoa, onSurface = milk,
    surfaceVariant = Color(0xFF4F3E32), onSurfaceVariant = Color(0xFFE0C9B6),
    surfaceContainerLowest = Color(0xFF342820), surfaceContainerLow = Color(0xFF30251E),
    surfaceContainer = Color(0xFF3B2E25), surfaceContainerHigh = Color(0xFF45362B),
    surfaceContainerHighest = Color(0xFF4F3E32), surfaceDim = cocoa, surfaceBright = Color(0xFF594638),
    outline = Color(0xFFB4967D), outlineVariant = Color(0xFF836A56), surfaceTint = caramel,
    inverseSurface = oat, inverseOnSurface = coffeeInk, inversePrimary = mocha,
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
    val dark = isSystemInDarkTheme()
    val accent = JournalAccent.read(LocalContext.current)
    MaterialTheme(
        colorScheme = accent.applyTo(if (dark) night else paper, dark),
        typography = journalType,
        content = content,
    )
}
