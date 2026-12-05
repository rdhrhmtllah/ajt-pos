package id.ajtelektronik.pos

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal object Space {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val twoPane = 720.dp
}

private val colors = lightColorScheme(
    primary = Color(0xFF4035B3),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEFEDFF),
    onPrimaryContainer = Color(0xFF312984),
    surface = Color.White,
    surfaceContainer = Color(0xFFEEF0F6),
    surfaceContainerLow = Color(0xFFF6F7FB),
    onSurface = Color(0xFF151B2E),
    onSurfaceVariant = Color(0xFF505871),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF151B2E),
    secondaryContainer = Color(0xFFEFEDFF),
    onSecondaryContainer = Color(0xFF312984),
    outline = Color(0xFF757D96),
    outlineVariant = Color(0xFFE0E3F0),
)

private val shapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
)

private val typography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
internal fun AjtTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, shapes = shapes, typography = typography, content = content)
}
