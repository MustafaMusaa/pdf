package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.ThemeMode
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsFor

private val LightColorScheme = lightColorScheme(
    primary = VermilionPrimary,
    onPrimary = VermilionOnPrimary,
    primaryContainer = VermilionContainerLight,
    onPrimaryContainer = VermilionOnContainerLight,
    secondary = SlateSecondary,
    onSecondary = SlateOnSecondary,
    secondaryContainer = SlateContainerLight,
    onSecondaryContainer = SlateOnContainerLight,
    tertiary = TealTertiary,
    onTertiary = TealOnTertiary,
    tertiaryContainer = TealContainerLight,
    onTertiaryContainer = TealOnContainerLight,
    background = PaperBackgroundLight,
    onBackground = InkOnPaperLight,
    surface = PaperSurfaceLight,
    onSurface = InkOnPaperLight,
    surfaceVariant = PaperSurfaceVariantLight,
    onSurfaceVariant = InkMutedLight,
    surfaceContainerLowest = PaperSurfaceContainerLowestLight,
    surfaceContainerLow = PaperSurfaceContainerLowLight,
    surfaceContainer = PaperSurfaceContainerLight,
    surfaceContainerHigh = PaperSurfaceContainerHighLight,
    outline = HairlineOutlineLight,
    outlineVariant = HairlineVariantLight
)

private val DarkColorScheme = darkColorScheme(
    primary = VermilionDark,
    onPrimary = VermilionOnDark,
    primaryContainer = VermilionContainerDark,
    onPrimaryContainer = VermilionOnContainerDark,
    secondary = SlateDark,
    onSecondary = SlateOnDark,
    secondaryContainer = SlateContainerDark,
    onSecondaryContainer = SlateOnContainerDark,
    tertiary = TealDark,
    onTertiary = TealOnDark,
    tertiaryContainer = TealContainerDark,
    onTertiaryContainer = TealOnContainerDark,
    background = CharcoalBackgroundDark,
    onBackground = InkOnCharcoalDark,
    surface = CharcoalSurfaceDark,
    onSurface = InkOnCharcoalDark,
    surfaceVariant = CharcoalSurfaceVariantDark,
    onSurfaceVariant = InkMutedDark,
    surfaceContainerLowest = CharcoalContainerLowestDark,
    surfaceContainerLow = CharcoalContainerLowDark,
    surfaceContainer = CharcoalContainerDark,
    surfaceContainerHigh = CharcoalContainerHighDark,
    outline = HairlineOutlineDark,
    outlineVariant = HairlineVariantDark
)

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PDFStudioTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    language: AppLanguage = AppLanguage.ARABIC,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val layoutDirection = if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val strings = stringsFor(language)

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalAppStrings provides strings
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}
