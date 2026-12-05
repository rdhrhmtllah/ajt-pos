package id.ajtelektronik.pos

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Ikon tambahan bergaya garis agar sepadan dengan ikon inti Material. */
internal object AjtIcons {
    private fun outline(name: String, draw: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw,
        ).build()

    val Stock: ImageVector by lazy {
        outline("Stok") {
            moveTo(12f, 2.8f); lineTo(20.5f, 7.4f); lineTo(20.5f, 16.6f); lineTo(12f, 21.2f)
            lineTo(3.5f, 16.6f); lineTo(3.5f, 7.4f); close()
            moveTo(3.8f, 7.6f); lineTo(12f, 12f); lineTo(20.2f, 7.6f)
            moveTo(12f, 12f); lineTo(12f, 21f)
        }
    }
    val File: ImageVector by lazy {
        outline("Berkas") {
            moveTo(6f, 3f); lineTo(14f, 3f); lineTo(19f, 8f); lineTo(19f, 21f); lineTo(6f, 21f); close()
            moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
            moveTo(9f, 13f); lineTo(16f, 13f)
            moveTo(9f, 17f); lineTo(16f, 17f)
        }
    }
    val Download: ImageVector by lazy {
        outline("Unduh") {
            moveTo(12f, 4f); lineTo(12f, 15f)
            moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f)
            moveTo(5f, 20f); lineTo(19f, 20f)
        }
    }
    val Report: ImageVector by lazy {
        outline("Laporan") {
            moveTo(6f, 20f); lineTo(6f, 12f)
            moveTo(12f, 20f); lineTo(12f, 5f)
            moveTo(18f, 20f); lineTo(18f, 9f)
        }
    }
}

/** Pil status: ikon + kata, tidak hanya warna. */
@Composable
internal fun StatusChip(tone: Tone, label: String, icon: ImageVector? = null, modifier: Modifier = Modifier) {
    val c = Ajt.colors.tone(tone)
    Surface(color = c.container, contentColor = c.onContainer, shape = MaterialTheme.shapes.extraSmall, modifier = modifier) {
        Row(Modifier.padding(horizontal = Space.sm, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun stageIcon(stage: Stage): ImageVector = when (stage) {
    Stage.RECEIVED -> Icons.Default.Add
    Stage.WORKING -> Icons.Default.Build
    Stage.WAITING -> Icons.Default.Phone
    Stage.READY -> Icons.Default.CheckCircle
    Stage.COLLECTED -> Icons.Default.Check
}

@Composable
internal fun stageColors(stage: Stage): ToneColors = with(Ajt.colors) {
    when (stage) {
        Stage.RECEIVED -> received
        Stage.WORKING -> info
        Stage.WAITING -> warning
        Stage.READY -> success
        Stage.COLLECTED -> collected
    }
}

@Composable
internal fun StageChip(ticket: Ticket, modifier: Modifier = Modifier) {
    val stage = Stage.valueOf(ticket.stage)
    val c = stageColors(stage)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Surface(color = c.container, contentColor = c.onContainer, shape = MaterialTheme.shapes.extraSmall) {
            Row(Modifier.padding(horizontal = Space.sm, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Icon(stageIcon(stage), contentDescription = null, modifier = Modifier.size(14.dp))
                Text(stage.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
        if (ticket.cancelled) StatusChip(Tone.Danger, "Batal servis", Icons.Default.Close)
    }
}

/** Lima titik tahap; tahap sekarang tebal, tahap lewat terisi. */
@Composable
internal fun StageStepper(ticket: Ticket, modifier: Modifier = Modifier) {
    val current = Stage.valueOf(ticket.stage).ordinal
    val done = if (ticket.cancelled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Stage.entries.forEachIndexed { index, stage ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).height(2.dp).background(
                        if (index == 0) Color.Transparent else if (index <= current) done else MaterialTheme.colorScheme.outlineVariant))
                    Box(Modifier.size(if (index == current) 14.dp else 10.dp).background(
                        if (index <= current) done else MaterialTheme.colorScheme.outlineVariant, CircleShape))
                    Box(Modifier.weight(1f).height(2.dp).background(
                        if (index == Stage.entries.lastIndex) Color.Transparent else if (index < current) done else MaterialTheme.colorScheme.outlineVariant))
                }
                Text(shortStage(stage), style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (index == current) FontWeight.Bold else FontWeight.Normal,
                    color = if (index == current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = Space.xs))
            }
        }
    }
}

private fun shortStage(stage: Stage) = when (stage) {
    Stage.RECEIVED -> "Masuk"
    Stage.WORKING -> "Kerja"
    Stage.WAITING -> "Setuju"
    Stage.READY -> "Siap"
    Stage.COLLECTED -> "Ambil"
}

/** Aman = tidak tampil; Menipis = peringatan; Habis = bahaya. Selalu dengan kata. */
@Composable
internal fun StockBadge(available: Long, minimum: Long) {
    when {
        available <= 0 -> StatusChip(Tone.Danger, "Habis", Icons.Default.Close)
        minimum > 0 && available <= minimum -> StatusChip(Tone.Warning, "Menipis", Icons.Default.Warning)
    }
}

@Composable
internal fun EmptyState(
    icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier,
    actionLabel: String? = null, onAction: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().padding(Space.xl), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction, modifier = Modifier.heightIn(min = Space.tap)) { Text(actionLabel) }
        }
    }
}

/** Kerangka baris sebelum data siap, supaya tidak berkedip "kosong". */
@Composable
internal fun LoadingList(rows: Int = 4, modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "memuat").animateFloat(
        0.35f, 0.8f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alfa")
    Column(modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Space.md)) {
        repeat(rows) {
            Row(Modifier.fillMaxWidth().alpha(pulse), horizontalArrangement = Arrangement.spacedBy(Space.md),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Box(Modifier.fillMaxWidth(0.6f).height(14.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.extraSmall))
                    Box(Modifier.fillMaxWidth(0.35f).height(12.dp).background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.extraSmall))
                }
            }
        }
    }
}

@Composable
internal fun InlineBanner(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.Danger) {
    val c = Ajt.colors.tone(tone)
    val icon = when (tone) {
        Tone.Success -> Icons.Default.CheckCircle
        Tone.Info, Tone.Neutral -> Icons.Default.Info
        else -> Icons.Default.Warning
    }
    Surface(color = c.container, contentColor = c.onContainer, shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth().semantics {
            liveRegion = if (tone == Tone.Danger) LiveRegionMode.Assertive else LiveRegionMode.Polite
        }) {
        Row(Modifier.padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AmountRow(label: String, amount: String, emphasis: Boolean = false, modifier: Modifier = Modifier, struck: Boolean = false) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = if (emphasis) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            color = if (struck) dim else androidx.compose.ui.graphics.Color.Unspecified)
        Text(amount, style = if (emphasis) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
            fontWeight = if (emphasis) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
            color = if (struck) dim else androidx.compose.ui.graphics.Color.Unspecified,
            textDecoration = if (struck) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
    }
}

/**
 * Pola "kolom cari + tombol" yang sama di semua layar: satu baris, ikon kaca pembesar, tinggi 56dp.
 * Tombol aksi menjadi ikon saja pada layar sempit atau font besar.
 */
@Composable
internal fun SearchRow(
    value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
    actionLabel: String? = null, actionIcon: ImageVector = Icons.Default.Add, onAction: (() -> Unit)? = null,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 400.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(
                value = value, onValueChange = { if (it.length <= 2048) onValueChange(it) },
                modifier = Modifier.weight(1f).heightIn(min = Space.primaryTap)
                    .semantics { contentDescription = placeholder },
                placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true, shape = MaterialTheme.shapes.medium,
                keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
            )
            if (onAction != null && actionLabel != null) {
                if (compact) androidx.compose.material3.FilledIconButton(onClick = onAction, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.size(Space.primaryTap).semantics { contentDescription = actionLabel }) {
                    Icon(actionIcon, contentDescription = null)
                } else Button(onClick = onAction, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.height(Space.primaryTap)) {
                    Icon(actionIcon, null, Modifier.padding(end = Space.xs)); Text(actionLabel, maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun ErrorText(message: String?) {
    if (message != null) InlineBanner(message)
}

/** Kartu angka ringkasan dengan delta opsional. */
@Composable
internal fun SummaryCard(
    label: String, value: String, modifier: Modifier = Modifier, icon: ImageVector? = null,
    note: String? = null, delta: Pair<Tone, String>? = null, onClick: (() -> Unit)? = null,
) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(value, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (delta != null) StatusChip(delta.first, delta.second)
            if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (onClick != null) Card(onClick, modifier, colors = colors, border = border, shape = MaterialTheme.shapes.large) { body() }
    else Card(modifier, colors = colors, border = border, shape = MaterialTheme.shapes.large) { body() }
}

/** Kartu datar berbingkai tipis (elevasi tonal level 0). */
@Composable
internal fun OutlinedPanel(
    modifier: Modifier = Modifier, onClick: (() -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.surface, content: @Composable () -> Unit,
) {
    val colors = CardDefaults.cardColors(containerColor = container, disabledContainerColor = container)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick != null) Card(onClick, modifier, colors = colors, border = border, shape = MaterialTheme.shapes.large) { content() }
    else Card(modifier, colors = colors, border = border, shape = MaterialTheme.shapes.large) { content() }
}

/** Ubin ikon tonal untuk baris barang. */
@Composable
internal fun IconTile(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(modifier.size(size).background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(size / 2), tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

internal class AjtSnackbarVisuals(
    override val message: String, val tone: Tone = Tone.Success, override val actionLabel: String? = null,
) : SnackbarVisuals {
    override val duration = SnackbarDuration.Short
    override val withDismissAction = false
}

/** Kirim pesan; mengembalikan true bila tombol aksi (mis. Urungkan) diketuk. */
internal suspend fun SnackbarHostState.show(message: String, tone: Tone = Tone.Success, action: String? = null): Boolean {
    currentSnackbarData?.dismiss()
    return showSnackbar(AjtSnackbarVisuals(message, tone, action)) == SnackbarResult.ActionPerformed
}

@Composable
internal fun AjtSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        val visuals = data.visuals as? AjtSnackbarVisuals
        val tone = visuals?.tone ?: Tone.Neutral
        val c = Ajt.colors.tone(tone)
        val icon = when (tone) {
            Tone.Success -> Icons.Default.CheckCircle
            Tone.Danger, Tone.Warning -> Icons.Default.Warning
            else -> Icons.Default.Info
        }
        Surface(color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp,
            modifier = Modifier.padding(horizontal = Space.lg, vertical = Space.sm).widthIn(max = 560.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }) {
            Row(Modifier.padding(start = Space.md, top = Space.xs, bottom = Space.xs, end = Space.xs),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Icon(icon, null, Modifier.size(20.dp), tint = if (tone == Tone.Neutral) MaterialTheme.colorScheme.inverseOnSurface else c.color.forInverse(tone))
                Text(data.visuals.message, Modifier.weight(1f, fill = false).padding(vertical = Space.sm), style = MaterialTheme.typography.bodyMedium)
                data.visuals.actionLabel?.let { label ->
                    TextButton(onClick = data::performAction) { Text(label, color = MaterialTheme.colorScheme.inversePrimary) }
                }
            }
        }
    }
}

private fun Color.forInverse(tone: Tone): Color = when (tone) {
    Tone.Success -> Color(0xFF6FD79C)
    Tone.Danger -> Color(0xFFFFB4AB)
    Tone.Warning -> Color(0xFFF2B84B)
    else -> Color(0xFF7CC4F2)
}

private var secureCount = 0

/**
 * Menahan tangkapan layar dan pratinjau aplikasi terbaru selama PIN atau kode pemulihan tampil
 * (FLAG_SECURE pada jendela aktivitas dan jendela dialog).
 */
@Composable
internal fun SecureScreen() {
    val view = androidx.compose.ui.platform.LocalView.current
    // Build debug (debuggable) tidak memakai FLAG_SECURE agar tangkapan layar uji bisa diambil; build rilis selalu memakainya.
    val debuggable = (view.context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    androidx.compose.runtime.DisposableEffect(view, debuggable) {
        if (debuggable) return@DisposableEffect onDispose {}
        var context = view.context
        var activity: android.app.Activity? = null
        while (context is android.content.ContextWrapper) {
            if (context is android.app.Activity) { activity = context; break }
            context = context.baseContext
        }
        val dialog = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dialog?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        secureCount++
        onDispose {
            secureCount--
            if (secureCount <= 0) {
                secureCount = 0
                activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            dialog?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
