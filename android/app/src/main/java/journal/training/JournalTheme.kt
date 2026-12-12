package journal.training

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils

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

private val tangerine = Color(0xFFFF851B)
private val burntOrange = Color(0xFFBA4700)
private val orangeInk = Color(0xFF301600)
private val apricot = Color(0xFFFFD6A8)
private val paleApricot = Color(0xFFFFEBD3)
private val charcoal = Color(0xFF171B20)
private val orangePaper = lightColorScheme(
    primary = burntOrange, onPrimary = Color.White,
    primaryContainer = tangerine, onPrimaryContainer = orangeInk,
    secondary = Color(0xFF805019), onSecondary = Color.White,
    secondaryContainer = apricot, onSecondaryContainer = orangeInk,
    tertiary = Color(0xFF53653C), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDAEABF), onTertiaryContainer = Color(0xFF24321A),
    background = paleApricot, onBackground = orangeInk, surface = paleApricot, onSurface = orangeInk,
    surfaceVariant = apricot, onSurfaceVariant = Color(0xFF65442B),
    surfaceContainerLowest = Color(0xFFFFFCF8), surfaceContainerLow = Color(0xFFFFE2BE),
    surfaceContainer = Color(0xFFFFDAB1), surfaceContainerHigh = apricot,
    surfaceContainerHighest = Color(0xFFFFCC94), surfaceDim = Color(0xFFF2C693), surfaceBright = Color(0xFFFFF6E9),
    surfaceTint = burntOrange, outline = Color(0xFF936A48), outlineVariant = Color(0xFFDAB590),
    inverseSurface = charcoal, inverseOnSurface = Color.White, inversePrimary = tangerine,
)
private val orangeNight = darkColorScheme(
    primary = tangerine, onPrimary = orangeInk,
    primaryContainer = Color(0xFF934000), onPrimaryContainer = Color.White,
    secondary = Color(0xFFFFBE70), onSecondary = orangeInk,
    secondaryContainer = Color(0xFF513822), onSecondaryContainer = apricot,
    tertiary = Color(0xFFB7CF99), onTertiary = Color(0xFF253319),
    tertiaryContainer = Color(0xFF38492B), onTertiaryContainer = Color(0xFFDAEABF),
    background = charcoal, onBackground = Color(0xFFFFF3E6), surface = charcoal, onSurface = Color(0xFFFFF3E6),
    surfaceVariant = Color(0xFF41464C), onSurfaceVariant = Color(0xFFDBD5CD),
    surfaceContainerLowest = Color(0xFF101317), surfaceContainerLow = Color(0xFF20252B),
    surfaceContainer = Color(0xFF282D33), surfaceContainerHigh = Color(0xFF33383F),
    surfaceContainerHighest = Color(0xFF41464C), surfaceDim = Color(0xFF14181D), surfaceBright = Color(0xFF494E55),
    surfaceTint = tangerine, outline = Color(0xFFABA59D), outlineVariant = Color(0xFF64615D),
    inverseSurface = paleApricot, inverseOnSurface = orangeInk, inversePrimary = burntOrange,
)
internal fun JournalThemeColor.scheme(dark: Boolean): ColorScheme {
    if (this == JournalThemeColor.Orange) {
        val palette = if (dark) orangeNight else orangePaper
        return palette.copy(
            primaryFixed = apricot, primaryFixedDim = tangerine, onPrimaryFixed = orangeInk, onPrimaryFixedVariant = Color(0xFF532700),
            secondaryFixed = paleApricot, secondaryFixedDim = apricot, onSecondaryFixed = orangeInk, onSecondaryFixedVariant = Color(0xFF61401F),
            tertiaryFixed = orangePaper.tertiaryContainer, tertiaryFixedDim = orangeNight.tertiary,
            onTertiaryFixed = orangePaper.onTertiaryContainer, onTertiaryFixedVariant = orangeNight.tertiaryContainer,
        )
    }
    val base = if (dark) night else paper
    val hue = hue ?: return base
    val hsl = FloatArray(3)
    fun tint(color: Color): Color {
        ColorUtils.colorToHSL(color.toArgb(), hsl)
        hsl[0] = hue
        if (this == JournalThemeColor.Graphite) hsl[1] = minOf(hsl[1], 0.07f)
        return Color(ColorUtils.HSLToColor(hsl))
    }
    val primary = when (this) {
        JournalThemeColor.Red -> if (dark) Color(0xFFFFA09C) else Color(0xFFA42B27)
        else -> tint(base.primary)
    }
    val fixed = tint(paper.secondaryContainer)
    val fixedDim = tint(paper.surfaceDim)
    val onFixed = tint(paper.onSurface)
    val onFixedVariant = tint(paper.onSurfaceVariant)
    return base.copy(
        primary = primary, onPrimary = tint(base.onPrimary),
        primaryContainer = tint(base.primaryContainer), onPrimaryContainer = tint(base.onPrimaryContainer),
        secondary = tint(base.secondary), onSecondary = tint(base.onSecondary),
        secondaryContainer = tint(base.secondaryContainer), onSecondaryContainer = tint(base.onSecondaryContainer),
        tertiary = tint(base.tertiary), onTertiary = tint(base.onTertiary),
        tertiaryContainer = tint(base.tertiaryContainer), onTertiaryContainer = tint(base.onTertiaryContainer),
        background = tint(base.background), onBackground = tint(base.onBackground),
        surface = tint(base.surface), onSurface = tint(base.onSurface),
        surfaceVariant = tint(base.surfaceVariant), onSurfaceVariant = tint(base.onSurfaceVariant),
        surfaceContainerLowest = tint(base.surfaceContainerLowest), surfaceContainerLow = tint(base.surfaceContainerLow),
        surfaceContainer = tint(base.surfaceContainer), surfaceContainerHigh = tint(base.surfaceContainerHigh),
        surfaceContainerHighest = tint(base.surfaceContainerHighest),
        surfaceDim = tint(base.surfaceDim), surfaceBright = tint(base.surfaceBright),
        outline = tint(base.outline), outlineVariant = tint(base.outlineVariant), surfaceTint = primary,
        inverseSurface = tint(base.inverseSurface), inverseOnSurface = tint(base.inverseOnSurface),
        inversePrimary = tint(base.inversePrimary),
        primaryFixed = fixed, primaryFixedDim = fixedDim, onPrimaryFixed = onFixed, onPrimaryFixedVariant = onFixedVariant,
        secondaryFixed = fixed, secondaryFixedDim = fixedDim, onSecondaryFixed = onFixed, onSecondaryFixedVariant = onFixedVariant,
        tertiaryFixed = fixed, tertiaryFixedDim = fixedDim, onTertiaryFixed = onFixed, onTertiaryFixedVariant = onFixedVariant,
    )
}

private val base = Typography()
// All journal headings share the History title's sans-serif face and weight.
private val journalHeading = base.titleLarge.copy(fontWeight = FontWeight.SemiBold)
private val journalType = Typography(
    headlineLarge = journalHeading.copy(fontSize = 32.sp, lineHeight = 38.sp),
    headlineMedium = journalHeading.copy(fontSize = base.headlineMedium.fontSize, lineHeight = base.headlineMedium.lineHeight),
    headlineSmall = journalHeading.copy(fontSize = base.headlineSmall.fontSize, lineHeight = base.headlineSmall.lineHeight),
    titleLarge = journalHeading,
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
internal fun JournalTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val themeColor = JournalThemeColor.read(LocalContext.current)
    MaterialTheme(
        colorScheme = remember(themeColor, dark) { themeColor.scheme(dark) },
        typography = journalType,
        content = content,
    )
}

@Composable
internal fun Modifier.journalGlass(shape: Shape): Modifier {
    val colors = MaterialTheme.colorScheme
    val fill = remember(colors) {
        Brush.linearGradient(listOf(
            colors.surfaceBright.copy(alpha = 0.90f),
            colors.surfaceContainerLow.copy(alpha = 0.79f),
            colors.surfaceContainer.copy(alpha = 0.84f),
        ))
    }
    val edge = remember(colors) {
        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.52f), colors.outlineVariant.copy(alpha = 0.40f)))
    }
    return background(fill, shape).border(1.dp, edge, shape)
}
