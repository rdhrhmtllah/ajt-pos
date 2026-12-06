package id.ajtelektronik.pos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val SHOWN_CATEGORIES = 12

@Composable
private fun AddChip(label: String, enabled: Boolean, onClick: () -> Unit) {
    AssistChip(onClick = onClick, enabled = enabled, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) })
}

/**
 * Kategori dari master: ketik untuk menyaring, ketuk untuk memilih. Bila belum ada, tambahkan langsung dari sini
 * sehingga kategori tersimpan permanen tanpa halaman pengelolaan terpisah.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoryPicker(model: StoreViewModel, value: String, onChange: (String) -> Unit) {
    val categories by model.categories.collectAsStateWithLifecycle()
    val query = value.trim()
    val exact = categories.firstOrNull { it.equals(query, ignoreCase = true) }
    val matches = categories.filter { query.isEmpty() || exact != null || it.contains(query, ignoreCase = true) }
    Field("Kategori", value, change = onChange)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        matches.take(SHOWN_CATEGORIES).forEach { c ->
            FilterChip(selected = c == exact, onClick = { onChange(c) }, label = { Text(c, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
        if (query.isNotEmpty() && exact == null) AddChip("Tambah kategori “$query”", !model.busy) { model.addCategory(query, onChange) }
    }
    val hidden = matches.size - SHOWN_CATEGORIES
    when {
        categories.isEmpty() && query.isEmpty() -> Hint("Belum ada kategori. Ketik nama kategori, lalu ketuk Tambah.")
        hidden > 0 -> Hint("$hidden kategori lain. Ketik untuk mencari.")
        query.isNotEmpty() && exact == null && matches.isEmpty() -> Hint("Kategori ini belum ada. Ketuk Tambah agar tersimpan di daftar.")
    }
}

/** Satuan jual dari master. Satuan baru ditambah di tempat, dengan aturan jumlah harus bulat atau boleh desimal. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UnitPicker(model: StoreViewModel, selected: UnitOfSale, enabled: Boolean, onSelect: (UnitOfSale) -> Unit) {
    val units by model.units.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var decimal by rememberSaveable { mutableStateOf(false) }
    Text("Satuan jual", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        (units + listOf(selected).filter { s -> units.none { it.name == s.name } }).forEach { unit ->
            FilterChip(selected = unit.name == selected.name, onClick = { onSelect(unit) }, enabled = enabled, label = { Text(unit.label) })
        }
        if (enabled && !adding) AddChip("Satuan baru", !model.busy) { adding = true }
    }
    Hint(if (selected.decimal) "Jumlah ${selected.label} boleh desimal, sampai 2 angka di belakang koma." else "Jumlah ${selected.label} harus bilangan bulat.")
    if (enabled && adding) OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("Satuan baru", style = MaterialTheme.typography.titleSmall)
            Field("Nama satuan (mis. roll, box, kg)", name) { name = it }
            Text("Jumlah untuk satuan ini", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                FilterChip(selected = !decimal, onClick = { decimal = false }, label = { Text("Harus bulat (pcs, box, roll)") })
                FilterChip(selected = decimal, onClick = { decimal = true }, label = { Text("Boleh desimal (m, kg, liter)") })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { adding = false; name = "" }, enabled = !model.busy, modifier = Modifier.heightIn(min = Space.tap)) { Text("Batal") }
                Button(onClick = {
                    model.addUnit(name, decimal) { unit -> onSelect(unit); adding = false; name = ""; decimal = false }
                }, enabled = name.isNotBlank() && !model.busy, modifier = Modifier.weight(1f).heightIn(min = Space.tap)) {
                    Text("Tambah satuan", maxLines = 1)
                }
            }
        }
    }
}

/** Satuan beli (mis. gulungan, dus) memakai master satuan bulat; yang belum ada bisa langsung disimpan ke daftar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PurchaseUnitField(model: StoreViewModel, value: String, saleUnit: UnitOfSale, onChange: (String) -> Unit) {
    val units by model.units.collectAsStateWithLifecycle()
    val query = value.trim()
    val options = units.filter { !it.decimal && it.name != saleUnit.name && it != UnitOfSale.PCS }
    val exact = options.firstOrNull { it.label.equals(query, ignoreCase = true) }
    Field("Satuan beli (opsional, mis. gulungan)", value, change = onChange)
    val matches = options.filter { query.isEmpty() || exact != null || it.label.contains(query, ignoreCase = true) }
    if (matches.isNotEmpty() || (query.isNotEmpty() && exact == null)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            matches.take(SHOWN_CATEGORIES).forEach { u ->
                FilterChip(selected = u == exact, onClick = { onChange(u.label) }, label = { Text(u.label) })
            }
            if (query.isNotEmpty() && exact == null && UnitOfSale.builtIns.none { it.label.equals(query, true) })
                AddChip("Simpan “$query” ke daftar satuan", !model.busy) { model.addUnit(query, false) { onChange(it.label) } }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
