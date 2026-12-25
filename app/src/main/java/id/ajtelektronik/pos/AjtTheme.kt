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

/**
 * Warna merek dari banner toko AJT (keluarga hijau teal + putih + hitam). Nama token sama dengan
 * design/admin-svelte/src/tokens.css: brand, primary, primary-dark, primary-light, primary-pale,
 * background, surface, text, text-muted.
 * - brand (#0B9C8F) = hijau utama banner. Kontras teks putih hanya 3,4:1, jadi hanya untuk bidang besar
 *   dan grafik, bukan teks kecil atau tombol.
 * - primary (#00796D) = hijau banner yang digelapkan untuk tombol dan teks berwarna (putih di atasnya 5,3:1).
 */
internal object AjtBrand {
    val brand = Color(0xFF0B9C8F)
    val primary = Color(0xFF00796D)
    val primaryDark = Color(0xFF005C53)
    val primaryLight = Color(0xFF42BAB0)
    val primaryPale = Color(0xFFC7E2DF)
    val background = Color(0xFFF4F8F7)
    val surface = Color.White
    val text = Color(0xFF101A19)
    val textMuted = Color(0xFF475553)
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
    neutral = ToneColors(Color(0xFF475553), Color(0xFFECF2F1), Color(0xFF33403E)),
    received = ToneColors(Color(0xFF22504B), Color(0xFFD9E6E4), Color(0xFF22504B)),
    collected = ToneColors(Color(0xFF4D5A58), Color(0xFFEBF0EF), Color(0xFF4D5A58)),
)

private val darkAjt = AjtColors(
    success = ToneColors(Color(0xFF6FD79C), Color(0xFF0F4A2D), Color(0xFFBFF0D4)),
    warning = ToneColors(Color(0xFFF2B84B), Color(0xFF5A3A00), Color(0xFFFFE2A8)),
    danger = ToneColors(Color(0xFFFFB4AB), Color(0xFF93000A), Color(0xFFFFDAD6)),
    info = ToneColors(Color(0xFF7CC4F2), Color(0xFF073F63), Color(0xFFCDE9FA)),
    neutral = ToneColors(Color(0xFFA5B6B3), Color(0xFF23302E), Color(0xFFD5E3E0)),
    received = ToneColors(Color(0xFFB8D3CF), Color(0xFF2A4441), Color(0xFFD5E3E0)),
    collected = ToneColors(Color(0xFF91A3A0), Color(0xFF1A2524), Color(0xFF91A3A0)),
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
    primary = AjtBrand.primary, onPrimary = Color.White,
    primaryContainer = AjtBrand.primaryPale, onPrimaryContainer = Color(0xFF00302B),
    secondary = Color(0xFF4A6360), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E6E4), onSecondaryContainer = Color(0xFF0B2421),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE9B8), onTertiaryContainer = Color(0xFF3B2600),
    background = AjtBrand.background, onBackground = AjtBrand.text,
    surface = AjtBrand.surface, onSurface = AjtBrand.text,
    surfaceVariant = Color(0xFFECF2F1), onSurfaceVariant = AjtBrand.textMuted,
    surfaceContainerLowest = Color.White, surfaceContainerLow = AjtBrand.background,
    surfaceContainer = Color(0xFFECF2F1), surfaceContainerHigh = Color(0xFFE5ECEB),
    surfaceContainerHighest = Color(0xFFDDE6E4),
    outline = Color(0xFF6B7A78), outlineVariant = Color(0xFFD2DDDB),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFFFE3E0), onErrorContainer = Color(0xFF7A1710),
)

private val darkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF8EE3DC), onPrimary = Color(0xFF00372F),
    primaryContainer = Color(0xFF00504A), onPrimaryContainer = Color(0xFFC7F2EE),
    secondary = Color(0xFFB1CCC8), onSecondary = Color(0xFF1C3532),
    secondaryContainer = Color(0xFF2A4441), onSecondaryContainer = Color(0xFFCDE8E4),
    tertiary = Color(0xFFF2B84B), onTertiary = Color(0xFF3B2600),
    tertiaryContainer = Color(0xFF5A3A00), onTertiaryContainer = Color(0xFFFFE2A8),
    background = Color(0xFF0B1312), onBackground = Color(0xFFE1EBE9),
    surface = Color(0xFF111A19), onSurface = Color(0xFFE1EBE9),
    surfaceVariant = Color(0xFF1A2524), onSurfaceVariant = Color(0xFFA5B6B3),
    surfaceContainerLowest = Color(0xFF08100F), surfaceContainerLow = Color(0xFF152020),
    surfaceContainer = Color(0xFF1A2524), surfaceContainerHigh = Color(0xFF23302E),
    surfaceContainerHighest = Color(0xFF2D3B39),
    outline = Color(0xFF7C8E8B), outlineVariant = Color(0xFF2F3D3B),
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
