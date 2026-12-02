package com.aline.jier.jier.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.aline.jier.jier.model.AppI18n
import com.aline.jier.jier.model.AppLanguageOption
import com.aline.jier.jier.model.LocalUiLang
import com.aline.jier.jier.model.ThemeModeOption
import com.aline.jier.jier.model.ThemePaletteOption
import java.util.Locale

val LocalMaskAmounts = staticCompositionLocalOf { false }

val ChaoxiShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val ChaoxiTypography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
    headlineLarge = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    headlineSmall = TextStyle(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

val ColorScheme.isDark: Boolean get() = background.luminance() < 0.5f

val ColorScheme.incomeColor: Color
    get() = if (isDark) Color(0xFF80CBC4) else Color(0xFF006E61)

val ColorScheme.expenseColor: Color
    get() = if (isDark) Color(0xFFF1A19E) else Color(0xFFBB2525)

val ColorScheme.transferColor: Color
    get() = if (isDark) Color(0xFFABB4DF) else Color(0xFF303F9F)

val ColorScheme.warningColor: Color
    get() = if (isDark) Color(0xFFFFB74D) else Color(0xFFAD3B00)

val ColorScheme.successColor: Color
    get() = if (isDark) Color(0xFF81C784) else Color(0xFF286F2C)

@Composable
@ReadOnlyComposable
fun isAppInDarkTheme(): Boolean = MaterialTheme.colorScheme.isDark

private fun paletteScheme(palette: ThemePaletteOption, dark: Boolean): ColorScheme {
    return when (palette) {
        ThemePaletteOption.tidal -> if (dark) darkColorScheme(
            primary = Color(0xFF90CAF9),
            onPrimary = Color(0xFF003258),
            primaryContainer = Color(0xFF1E3A5F),
            onPrimaryContainer = Color(0xFFD1E4FF),
            secondary = Color(0xFFFFB74D),
            onSecondary = Color(0xFF4A2800),
            secondaryContainer = Color(0xFF5D3200),
            onSecondaryContainer = Color(0xFFFFDDB3),
            tertiary = Color(0xFF5DD4FC),
            onTertiary = Color(0xFF00344F),
            tertiaryContainer = Color(0xFF004C6F),
            onTertiaryContainer = Color(0xFFCAE6FF),
            background = Color(0xFF111318),
            onBackground = Color(0xFFE2E2E9),
            surface = Color(0xFF111318),
            onSurface = Color(0xFFE2E2E9),
            surfaceContainerLowest = Color(0xFF0C0E13),
            surfaceContainerLow = Color(0xFF191C22),
            surfaceContainer = Color(0xFF1D2026),
            surfaceContainerHigh = Color(0xFF282A30),
            surfaceContainerHighest = Color(0xFF33353B),
        ) else lightColorScheme(
            primary = Color(0xFF1565C0),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFD1E4FF),
            onPrimaryContainer = Color(0xFF001D36),
            secondary = Color(0xFFF57C00),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFFFE0B2),
            onSecondaryContainer = Color(0xFF2C1600),
            tertiary = Color(0xFF0277BD),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFCAE6FF),
            onTertiaryContainer = Color(0xFF001E30),
            background = Color(0xFFF5F6FA),
            onBackground = Color(0xFF141821),
            surface = Color(0xFFF5F6FA),
            onSurface = Color(0xFF141821),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFF0F3F9),
            surfaceContainerHigh = Color(0xFFE7ECF5),
            surfaceContainerHighest = Color(0xFFDEE4F0),
            outlineVariant = Color(0xFFD5DCE8),
        )

        ThemePaletteOption.greenApple -> if (dark) darkColorScheme(
            primary = Color(0xFF8CD9A3),
            onPrimary = Color(0xFF00391B),
            primaryContainer = Color(0xFF0B512B),
            onPrimaryContainer = Color(0xFFA7F5BE),
            tertiaryContainer = Color(0xFF1C4E4A),
            onTertiaryContainer = Color(0xFFB4EFE9),
            background = Color(0xFF101511),
            surface = Color(0xFF101511),
            surfaceContainerLow = Color(0xFF181D19),
            surfaceContainer = Color(0xFF1C221D),
            surfaceContainerHigh = Color(0xFF262C27),
            surfaceContainerHighest = Color(0xFF313732),
        ) else lightColorScheme(
            primary = Color(0xFF1B7A4B),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFC2F0D3),
            onPrimaryContainer = Color(0xFF00210E),
            tertiaryContainer = Color(0xFFCEEEEA),
            onTertiaryContainer = Color(0xFF00201E),
            background = Color(0xFFF7FBF7),
            surface = Color(0xFFF7FBF7),
            surfaceContainerLow = Color(0xFFF0F5F0),
            surfaceContainer = Color(0xFFEAF0EA),
            surfaceContainerHigh = Color(0xFFE3EAE4),
            surfaceContainerHighest = Color(0xFFDCE3DD),
        )

        ThemePaletteOption.lavender -> if (dark) darkColorScheme(
            primary = Color(0xFFD0BCFF),
            onPrimary = Color(0xFF381E72),
            primaryContainer = Color(0xFF4F378B),
            onPrimaryContainer = Color(0xFFEADDFF),
            tertiaryContainer = Color(0xFF633B48),
            onTertiaryContainer = Color(0xFFFFD8E4),
            background = Color(0xFF141218),
            surface = Color(0xFF141218),
            surfaceContainerLow = Color(0xFF1D1B22),
            surfaceContainer = Color(0xFF211F26),
            surfaceContainerHigh = Color(0xFF2B2930),
            surfaceContainerHighest = Color(0xFF36343B),
        ) else lightColorScheme(
            primary = Color(0xFF6750A4),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFE9DDFF),
            onPrimaryContainer = Color(0xFF22005D),
            tertiaryContainer = Color(0xFFFFD8E4),
            onTertiaryContainer = Color(0xFF31111D),
            background = Color(0xFFFCF8FF),
            surface = Color(0xFFFCF8FF),
            surfaceContainerLow = Color(0xFFF5F1FA),
            surfaceContainer = Color(0xFFEEEAF4),
            surfaceContainerHigh = Color(0xFFE8E4EE),
            surfaceContainerHighest = Color(0xFFE2DDE8),
        )

        ThemePaletteOption.catppuccin -> if (dark) darkColorScheme(
            primary = Color(0xFF89B4FA),
            onPrimary = Color(0xFF11111B),
            primaryContainer = Color(0xFF313244),
            onPrimaryContainer = Color(0xFFCDD6F4),
            tertiaryContainer = Color(0xFF45475A),
            onTertiaryContainer = Color(0xFFF5E0DC),
            background = Color(0xFF1E1E2E),
            surface = Color(0xFF1E1E2E),
            surfaceContainerLow = Color(0xFF242437),
            surfaceContainer = Color(0xFF2A2B3D),
            surfaceContainerHigh = Color(0xFF313244),
            surfaceContainerHighest = Color(0xFF45475A),
        ) else lightColorScheme(
            primary = Color(0xFF1E66F5),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFDCE4FA),
            onPrimaryContainer = Color(0xFF0F2557),
            tertiaryContainer = Color(0xFFEADCF8),
            onTertiaryContainer = Color(0xFF35194D),
            background = Color(0xFFEFF1F5),
            surface = Color(0xFFEFF1F5),
            surfaceContainerLow = Color(0xFFE6E9EF),
            surfaceContainer = Color(0xFFDCE0E8),
            surfaceContainerHigh = Color(0xFFCCD0DA),
            surfaceContainerHighest = Color(0xFFBCC0CC),
        )

        ThemePaletteOption.tokyoNight -> if (dark) darkColorScheme(
            primary = Color(0xFF7AA2F7),
            onPrimary = Color(0xFF15161E),
            primaryContainer = Color(0xFF292E42),
            onPrimaryContainer = Color(0xFFC0CAF5),
            tertiaryContainer = Color(0xFF343B58),
            onTertiaryContainer = Color(0xFFBB9AF7),
            background = Color(0xFF1A1B26),
            surface = Color(0xFF1A1B26),
            surfaceContainerLow = Color(0xFF202231),
            surfaceContainer = Color(0xFF24283B),
            surfaceContainerHigh = Color(0xFF292E42),
            surfaceContainerHighest = Color(0xFF3B4261),
        ) else lightColorScheme(
            primary = Color(0xFF34548A),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFD8E2F7),
            onPrimaryContainer = Color(0xFF0E1D3B),
            tertiaryContainer = Color(0xFFE7DFF8),
            onTertiaryContainer = Color(0xFF2E1E59),
            background = Color(0xFFF5F6FA),
            surface = Color(0xFFF5F6FA),
            surfaceContainerLow = Color(0xFFECEEF5),
            surfaceContainer = Color(0xFFE4E7F0),
            surfaceContainerHigh = Color(0xFFDCE0EB),
            surfaceContainerHighest = Color(0xFFD3D8E6),
        )

        ThemePaletteOption.strawberry -> if (dark) darkColorScheme(
            primary = Color(0xFFFFB1C8),
            onPrimary = Color(0xFF5E1133),
            primaryContainer = Color(0xFF7B2949),
            onPrimaryContainer = Color(0xFFFFD9E2),
            tertiaryContainer = Color(0xFF5B3F24),
            onTertiaryContainer = Color(0xFFFFDDB8),
            background = Color(0xFF1A1114),
            surface = Color(0xFF1A1114),
            surfaceContainerLow = Color(0xFF22191C),
            surfaceContainer = Color(0xFF271D20),
            surfaceContainerHigh = Color(0xFF32272A),
            surfaceContainerHighest = Color(0xFF3D3235),
        ) else lightColorScheme(
            primary = Color(0xFFB83B5E),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFFFD9E2),
            onPrimaryContainer = Color(0xFF3E001D),
            tertiaryContainer = Color(0xFFFFE0C2),
            onTertiaryContainer = Color(0xFF2B1700),
            background = Color(0xFFFFF8F8),
            surface = Color(0xFFFFF8F8),
            surfaceContainerLow = Color(0xFFFCF0F2),
            surfaceContainer = Color(0xFFF7E9EC),
            surfaceContainerHigh = Color(0xFFF0E2E5),
            surfaceContainerHighest = Color(0xFFE9DBDF),
        )

        ThemePaletteOption.midnight -> if (dark) darkColorScheme(
            primary = Color(0xFFF0B4D8),
            onPrimary = Color(0xFF4B183B),
            primaryContainer = Color(0xFF642F52),
            onPrimaryContainer = Color(0xFFFFD8EC),
            background = Color(0xFF16121A),
            surface = Color(0xFF16121A),
            surfaceContainerLow = Color(0xFF1E1922),
            surfaceContainer = Color(0xFF231E28),
            surfaceContainerHigh = Color(0xFF2E2833),
            surfaceContainerHighest = Color(0xFF3A3340),
        ) else lightColorScheme(
            primary = Color(0xFF7C3E66),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFFFD8EE),
            onPrimaryContainer = Color(0xFF320926),
            background = Color(0xFFFDF8FC),
            surface = Color(0xFFFDF8FC),
            surfaceContainerLow = Color(0xFFF6F0F6),
            surfaceContainer = Color(0xFFEFE9F0),
            surfaceContainerHigh = Color(0xFFE8E2EA),
            surfaceContainerHighest = Color(0xFFE1DBE4),
        )

        ThemePaletteOption.monochrome -> if (dark) darkColorScheme(
            primary = Color(0xFFE2E2E6),
            onPrimary = Color(0xFF1B1B1E),
            primaryContainer = Color(0xFF38383D),
            onPrimaryContainer = Color(0xFFF0F0F4),
            tertiaryContainer = Color(0xFF2F2F34),
            onTertiaryContainer = Color(0xFFE2E2E6),
            background = Color(0xFF121214),
            surface = Color(0xFF121214),
            surfaceContainerLow = Color(0xFF1A1A1D),
            surfaceContainer = Color(0xFF202024),
            surfaceContainerHigh = Color(0xFF2A2A2E),
            surfaceContainerHighest = Color(0xFF353539),
        ) else lightColorScheme(
            primary = Color(0xFF2C2C30),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFE4E4E8),
            onPrimaryContainer = Color(0xFF141416),
            tertiaryContainer = Color(0xFFECECF0),
            onTertiaryContainer = Color(0xFF1C1C20),
            background = Color(0xFFFAFAFC),
            surface = Color(0xFFFAFAFC),
            surfaceContainerLow = Color(0xFFF2F2F5),
            surfaceContainer = Color(0xFFEBEBEF),
            surfaceContainerHigh = Color(0xFFE4E4E8),
            surfaceContainerHighest = Color(0xFFDDDDE2),
        )
    }
}

/**
 * Keeps Material You dynamic accent colors (primary, containers, secondary, tertiary) vibrant
 * while blending surface tokens with clean neutral bases so wallpapers never tint the whole app muddy yellow/green.
 */
private fun ColorScheme.withRefinedDynamicSurfaces(dark: Boolean): ColorScheme = if (dark) {
    val bg = lerp(Color(0xFF0F1116), this.background, 0.35f)
    copy(
        background = bg,
        surface = bg,
        onBackground = Color(0xFFE6E8F0),
        onSurface = Color(0xFFE6E8F0),
        onSurfaceVariant = Color(0xFFA0A7B8),
        surfaceContainerLowest = lerp(Color(0xFF13161D), this.surfaceContainerLowest, 0.35f),
        surfaceContainerLow = lerp(Color(0xFF1A1E28), this.surfaceContainerLow, 0.42f),
        surfaceContainer = lerp(Color(0xFF212633), this.surfaceContainer, 0.48f),
        surfaceContainerHigh = lerp(Color(0xFF282E3D), this.surfaceContainerHigh, 0.52f),
        surfaceContainerHighest = lerp(Color(0xFF32394A), this.surfaceContainerHighest, 0.56f),
        outlineVariant = lerp(Color(0xFF2E3442), this.outlineVariant, 0.55f),
    )
} else {
    val bg = lerp(Color(0xFFF6F7FB), this.primaryContainer, 0.10f)
    copy(
        background = bg,
        surface = bg,
        onBackground = Color(0xFF141821),
        onSurface = Color(0xFF141821),
        onSurfaceVariant = Color(0xFF5D6577),
        primaryContainer = lerp(Color.White, this.primaryContainer, 0.88f),
        secondaryContainer = lerp(Color.White, this.secondaryContainer, 0.85f),
        tertiaryContainer = lerp(Color.White, this.tertiaryContainer, 0.85f),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = lerp(Color(0xFFFFFFFF), this.primaryContainer, 0.03f),
        surfaceContainer = lerp(Color(0xFFF0F2F7), this.primaryContainer, 0.18f),
        surfaceContainerHigh = lerp(Color(0xFFE8ECF4), this.primaryContainer, 0.26f),
        surfaceContainerHighest = lerp(Color(0xFFE0E5F0), this.primaryContainer, 0.34f),
        outlineVariant = lerp(Color(0xFFD6DCE8), this.outlineVariant, 0.45f),
    )
}

private fun ColorScheme.withAmoledSurfaces(): ColorScheme = copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF121214),
    surfaceContainer = Color(0xFF18181B),
    surfaceContainerHigh = Color(0xFF212125),
    surfaceContainerHighest = Color(0xFF2B2B30),
)

@Composable
fun ChaoxiTheme(
    themeMode: ThemeModeOption = ThemeModeOption.system,
    palette: ThemePaletteOption = ThemePaletteOption.tidal,
    useDynamicColor: Boolean = true,
    amoledDark: Boolean = false,
    maskAmounts: Boolean = false,
    language: AppLanguageOption = AppLanguageOption.system,
    content: @Composable () -> Unit,
) {
    val resolvedLang = AppI18n.sync(language, Locale.getDefault())
    val darkTheme = when (themeMode) {
        ThemeModeOption.system -> isSystemInDarkTheme()
        ThemeModeOption.light -> false
        ThemeModeOption.dark -> true
    }
    val context = LocalContext.current
    val baseScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dyn = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dyn.withRefinedDynamicSurfaces(darkTheme)
    } else {
        paletteScheme(palette, darkTheme)
    }
    val finalScheme = if (darkTheme && amoledDark) baseScheme.withAmoledSurfaces() else baseScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalMaskAmounts provides maskAmounts,
        LocalUiLang provides resolvedLang,
    ) {
        MaterialTheme(
            colorScheme = finalScheme,
            typography = ChaoxiTypography,
            shapes = ChaoxiShapes,
            content = content,
        )
    }
}
