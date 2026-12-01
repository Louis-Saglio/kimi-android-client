package fr.louissaglio.kimi.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Dynamic color is deliberately off: wallpaper tinting would break brand parity with
// the web client.
private val kimiLightColorScheme = lightColorScheme(
    primary = KimiBlueLightPrimary,
    primaryContainer = KimiBlueLightContainer,
    onPrimaryContainer = KimiBlueLightOnContainer,
)

private val kimiDarkColorScheme = darkColorScheme(
    primary = KimiBlueDarkPrimary,
    onPrimary = KimiBlueDarkOnPrimary,
    primaryContainer = KimiBlueDarkContainer,
    onPrimaryContainer = KimiBlueDarkOnContainer,
)

// M3 has no success or warning role.
val LocalSuccessColor = staticCompositionLocalOf { KimiSuccessLight }

val MaterialTheme.successColor: Color
    @Composable
    get() = LocalSuccessColor.current

val LocalWarningColor = staticCompositionLocalOf { KimiWarningLight }

val MaterialTheme.warningColor: Color
    @Composable
    get() = LocalWarningColor.current

class DiffColors(
    val addedContainer: Color,
    val addedContent: Color,
    val removedContainer: Color,
    val removedContent: Color,
)

val LocalDiffColors = staticCompositionLocalOf {
    DiffColors(
        KimiDiffAddedLightContainer,
        KimiDiffAddedLightContent,
        KimiDiffRemovedLightContainer,
        KimiDiffRemovedLightContent,
    )
}

val MaterialTheme.diffColors: DiffColors
    @Composable
    get() = LocalDiffColors.current

@Composable
fun KimiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalSuccessColor provides if (darkTheme) KimiSuccessDark else KimiSuccessLight,
        LocalWarningColor provides if (darkTheme) KimiWarningDark else KimiWarningLight,
        LocalDiffColors provides if (darkTheme) {
            DiffColors(
                KimiDiffAddedDarkContainer,
                KimiDiffAddedDarkContent,
                KimiDiffRemovedDarkContainer,
                KimiDiffRemovedDarkContent,
            )
        } else {
            DiffColors(
                KimiDiffAddedLightContainer,
                KimiDiffAddedLightContent,
                KimiDiffRemovedLightContainer,
                KimiDiffRemovedLightContent,
            )
        },
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) kimiDarkColorScheme else kimiLightColorScheme,
            content = content,
        )
    }
}
