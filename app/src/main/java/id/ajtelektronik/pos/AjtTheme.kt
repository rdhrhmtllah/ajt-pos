package id.ajtelektronik.pos

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Skala spasi (grid 4dp). */
internal object Space {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val huge = 48.dp
    val twoPane = 720.dp
    val railWidth = 840.dp
    val contentMax = 720.dp
    val tap = 48.dp
    val primaryTap = 56.dp
}

/** Satu peran warna semantik: warna isi, kontainer, dan teks di atas kontainer. */
@Immutable
internal class ToneColors(val color: Color, val container: Color, val onContainer: Color)

internal enum class Tone { Neutral, Success, Warning, Danger, Info }

@Immutable
internal class AjtColors(
    val success: ToneColors,
    val warning: ToneColors,
    val danger: ToneColors,
    val info: ToneColors,
    val neutral: ToneColors,
    val received: ToneColors,
    val collected: ToneColors,
) {
    fun tone(tone: Tone): ToneColors = when (tone) {
        Tone.Neutral -> neutral
        Tone.Success -> success
        Tone.Warning -> warning
        Tone.Danger -> danger
        Tone.Info -> info
    }
}

private val lightAjt = AjtColors(
    success = ToneColors(Color(0xFF1B7F4B), Color(0xFFDDF5E7), Color(0xFF0B4A2B)),
    warning = ToneColors(Color(0xFF9A5B00), Color(0xFFFFEFC7), Color(0xFF5C3600)),
    danger = ToneColors(Color(0xFFB3261E), Color(0xFFFFE3E0), Color(0xFF7A1710)),
    info = ToneColors(Color(0xFF0B6CA8), Color(0xFFDCEFFB), Color(0xFF064265)),
    neutral = ToneColors(Color(0xFF505871), Color(0xFFEEF0F6), Color(0xFF3A4260)),
    received = ToneColors(Color(0xFF2B3466), Color(0xFFE4E7F4), Color(0xFF2B3466)),
    collected = ToneColors(Color(0xFF4A5168), Color(0xFFECEEF3), Color(0xFF4A5168)),
)

private val darkAjt = AjtColors(
    success = ToneColors(Color(0xFF6FD79C), Color(0xFF0F4A2D), Color(0xFFBFF0D4)),
    warning = ToneColors(Color(0xFFF2B84B), Color(0xFF5A3A00), Color(0xFFFFE2A8)),
    danger = ToneColors(Color(0xFFFFB4AB), Color(0xFF93000A), Color(0xFFFFDAD6)),
    info = ToneColors(Color(0xFF7CC4F2), Color(0xFF073F63), Color(0xFFCDE9FA)),
    neutral = ToneColors(Color(0xFFA9B0C9), Color(0xFF262D45), Color(0xFFDDE1F5)),
    received = ToneColors(Color(0xFFC3C9E8), Color(0xFF2A3150), Color(0xFFDDE1F5)),
    collected = ToneColors(Color(0xFF9AA1BC), Color(0xFF1D2338), Color(0xFF9AA1BC)),
)

internal val LocalAjtColors = staticCompositionLocalOf { lightAjt }

/** True bila tema gelap sedang aktif (mengikuti pilihan di Setelan, bukan hanya sistem). */
internal val LocalDarkTheme = staticCompositionLocalOf { false }

/** Pilihan tampilan di Setelan. Bawaan aplikasi: Terang. */
internal enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("sistem", "Ikuti sistem"),
    LIGHT("terang", "Terang"),
    DARK("gelap", "Gelap");

    companion object {
        val DEFAULT = LIGHT
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

@Composable
internal fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

internal object Ajt {
    val colors: AjtColors
        @Composable @ReadOnlyComposable get() = LocalAjtColors.current
}

private val lightScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF4035B3), onPrimary = Color.White,
    primaryContainer = Color(0xFFE8E5FF), onPrimaryContainer = Color(0xFF241C80),
    secondary = Color(0xFF5B6385), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4E7F4), onSecondaryContainer = Color(0xFF1B2140),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE9B8), onTertiaryContainer = Color(0xFF3B2600),
    background = Color(0xFFF6F7FB), onBackground = Color(0xFF151B2E),
    surface = Color.White, onSurface = Color(0xFF151B2E),
    surfaceVariant = Color(0xFFEEF0F6), onSurfaceVariant = Color(0xFF505871),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F7FB),
    surfaceContainer = Color(0xFFEEF0F6), surfaceContainerHigh = Color(0xFFE7EAF2),
    surfaceContainerHighest = Color(0xFFDFE3EE),
    outline = Color(0xFF6B7391), outlineVariant = Color(0xFFD5D9E8),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFFFE3E0), onErrorContainer = Color(0xFF7A1710),
)

private val darkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFC3BDFF), onPrimary = Color(0xFF2A2090),
    primaryContainer = Color(0xFF4035B3), onPrimaryContainer = Color(0xFFE8E5FF),
    secondary = Color(0xFFB9C0E0), onSecondary = Color(0xFF232A47),
    secondaryContainer = Color(0xFF2A3150), onSecondaryContainer = Color(0xFFDDE1F5),
    tertiary = Color(0xFFF2B84B), onTertiary = Color(0xFF3B2600),
    tertiaryContainer = Color(0xFF5A3A00), onTertiaryContainer = Color(0xFFFFE2A8),
    background = Color(0xFF0E1120), onBackground = Color(0xFFE6E9F5),
    surface = Color(0xFF141829), onSurface = Color(0xFFE6E9F5),
    surfaceVariant = Color(0xFF1D2338), onSurfaceVariant = Color(0xFFA9B0C9),
    surfaceContainerLowest = Color(0xFF0B0E1B), surfaceContainerLow = Color(0xFF181D31),
    surfaceContainer = Color(0xFF1D2338), surfaceContainerHigh = Color(0xFF262D45),
    surfaceContainerHighest = Color(0xFF30385A),
    outline = Color(0xFF7C85A6), outlineVariant = Color(0xFF323A57),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Angka rata (tabular) agar kolom rupiah dan jumlah sejajar. */
private fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private fun typography(): Typography {
    val b = Typography()
    fun TextStyle.s(size: Int, line: Int, weight: FontWeight) =
        copy(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight).tabular()
    return Typography(
        displaySmall = b.displaySmall.s(36, 44, FontWeight.SemiBold),
        headlineMedium = b.headlineMedium.s(28, 36, FontWeight.SemiBold),
        headlineSmall = b.headlineSmall.s(24, 32, FontWeight.SemiBold),
        titleLarge = b.titleLarge.s(20, 28, FontWeight.SemiBold),
        titleMedium = b.titleMedium.s(16, 24, FontWeight.Medium),
        titleSmall = b.titleSmall.s(14, 20, FontWeight.Medium),
        bodyLarge = b.bodyLarge.s(16, 24, FontWeight.Normal),
        bodyMedium = b.bodyMedium.s(14, 20, FontWeight.Normal),
        bodySmall = b.bodySmall.s(13, 18, FontWeight.Normal),
        labelLarge = b.labelLarge.s(14, 20, FontWeight.Medium),
        labelMedium = b.labelMedium.s(12, 16, FontWeight.Medium),
        labelSmall = b.labelSmall.s(12, 16, FontWeight.Medium),
    )
}

@Composable
internal fun AjtTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAjtColors provides if (dark) darkAjt else lightAjt, LocalDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = if (dark) darkScheme else lightScheme,
            shapes = shapes,
            typography = appTypography,
            content = content,
        )
    }
}

private val appTypography = typography()
