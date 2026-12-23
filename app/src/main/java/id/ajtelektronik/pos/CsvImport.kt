package id.ajtelektronik.pos

/** Impor barang dan stok awal dari CSV. Seluruh logika di berkas ini murni (tanpa Android) agar bisa diuji di JVM. */

const val IMPORT_MAX_BYTES = 2 * 1024 * 1024
const val IMPORT_MAX_ROWS = 5_000

/** Templat dengan titik koma (aman untuk Excel bahasa Indonesia) dan BOM agar UTF-8 terbaca. */
const val TEMPLATE_CSV = "\uFEFFnama;kategori;satuan;harga jual;modal;stok awal;stok minimum;barcode\r\n" +
    "Kabel NYM 2x1,5 mm;Kabel;m;8.000;5.500;100,5;20;\r\n" +
    "Lampu LED 12W;Lampu;pcs;32.000;24.000;24;5;8999001000012\r\n"

class CsvRecord(val line: Int, val cells: List<String>)

object CsvParser {
    /** Mendekode UTF-8 (dengan atau tanpa BOM) dan menolak berkas yang terlalu besar atau bukan UTF-8. */
    fun decode(bytes: ByteArray): String {
        require(bytes.size <= IMPORT_MAX_BYTES) { "Berkas lebih dari 2 MB. Pecah menjadi beberapa berkas." }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        val text = try { decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
            catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("Berkas bukan CSV UTF-8. Di Excel pilih Simpan Sebagai, CSV UTF-8.") }
        return text.removePrefix("\uFEFF")
    }

    /** Memilih pemisah dari baris judul: titik koma, koma, atau tab. */
    fun detectDelimiter(text: String): Char {
        var inQuotes = false
        var commas = 0; var semis = 0; var tabs = 0
        for (c in text) {
            if (c == '"') inQuotes = !inQuotes
            else if (!inQuotes) when (c) {
                ',' -> commas++
                ';' -> semis++
                '\t' -> tabs++
                '\n' -> return pick(commas, semis, tabs)
            }
        }
        return pick(commas, semis, tabs)
    }

    private fun pick(commas: Int, semis: Int, tabs: Int): Char = when {
        semis > commas && semis >= tabs -> ';'
        tabs > commas && tabs > semis -> '\t'
        else -> ','
    }

    /** Parser RFC 4180: kutip ganda, kutip yang digandakan, pemisah dan baris baru di dalam kutip. Baris kosong dilewati. */
    fun parse(text: String, delimiter: Char = detectDelimiter(text)): List<CsvRecord> {
        val records = ArrayList<CsvRecord>()
        var cells = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var line = 1
        var startLine = 1
        var i = 0
        fun endCell() { cells.add(cell.toString()); cell.setLength(0) }
        fun endRecord() {
            endCell()
            if (cells.any { it.isNotBlank() }) {
                records.add(CsvRecord(startLine, cells))
                require(records.size <= IMPORT_MAX_ROWS + 1) { "Lebih dari $IMPORT_MAX_ROWS baris. Pecah menjadi beberapa berkas." }
            }
            cells = ArrayList()
        }
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                when {
                    c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                    c == '"' -> inQuotes = false
                    else -> { cell.append(c); if (c == '\n') line++ }
                }
            } else when {
                c == '"' && cell.isEmpty() -> inQuotes = true
                c == delimiter -> endCell()
                c == '\r' -> {}
                c == '\n' -> { endRecord(); line++; startLine = line }
                else -> cell.append(c)
            }
            i++
        }
        require(!inQuotes) { "Tanda kutip tidak ditutup di baris $startLine." }
        if (cell.isNotEmpty() || cells.isNotEmpty()) endRecord()
        return records
    }
}

/** Rupiah bulat: 8000, 8.000, Rp 8.000, 8.000,00. Mengembalikan null bila tidak valid atau di luar batas. */
fun parseRupiahCell(raw: String): Long? {
    var t = raw.trim().removePrefix("Rp").removePrefix("rp").trim().replace(" ", "")
    if (t.isEmpty()) return null
    t = Regex(",0{1,2}$").replace(t, "")
    val digits = when {
        Regex("\\d+").matches(t) -> t
        Regex("\\d{1,3}(\\.\\d{3})+").matches(t) -> t.replace(".", "")
        else -> return null
    }
    return digits.toLongOrNull()?.takeIf { it in 0..MAX_RUPIAH }
}

/** Jumlah dalam satuan jual (hasil dikali 100 seperti seluruh aplikasi). Kosong dianggap 0. 1.234,5 dan 2.5 sama-sama dikenali. */
fun parseQuantityCell(raw: String, unit: UnitOfSale): Long? {
    val t = raw.trim().replace(" ", "")
    if (t.isEmpty()) return 0L
    val plain: String = when {
        ',' in t -> {
            val left = t.substringBefore(',')
            val right = t.substringAfter(',')
            if (!(Regex("\\d+").matches(left) || Regex("\\d{1,3}(\\.\\d{3})+").matches(left)) || !Regex("\\d{1,2}").matches(right)) return null
            left.replace(".", "") + "." + right
        }
        Regex("\\d{1,3}(\\.\\d{3})+").matches(t) -> t.replace(".", "")
        Regex("\\d+(\\.\\d{1,2})?").matches(t) -> t
        else -> return null
    }
    val normalized = if (!unit.decimal) {
        val frac = plain.substringAfter('.', "")
        if (frac.isNotEmpty() && frac.any { it != '0' }) return null
        plain.substringBefore('.')
    } else plain
    return runCatching { quantity(normalized, unit, allowZero = true) }.getOrNull()
}

class ImportRow(
    val line: Int, val name: String, val category: String, val unit: UnitOfSale,
    val price: Long, val cost: Long, val stock: Long, val minimum: Long, val barcode: String?,
)

/** Galat satu baris. [short] adalah pesan ringkas untuk daftar; [column] dan [value] menunjuk isian yang bermasalah. */
class ImportError(val line: Int, val reason: String, val short: String = reason, val column: String? = null, val value: String? = null)

class ParsedImport(val rows: List<ImportRow>, val errors: List<ImportError>, val dataRows: Int)

private val headerAliases = mapOf(
    "nama" to "name", "nama barang" to "name", "kategori" to "category", "satuan" to "unit",
    "harga jual" to "price", "harga" to "price", "modal" to "cost", "modal per satuan" to "cost", "harga modal" to "cost",
    "stok awal" to "stock", "stok" to "stock", "stok minimum" to "minimum", "minimum" to "minimum", "barcode" to "barcode",
)
private val requiredColumns = listOf("name", "category", "unit", "price", "cost", "stock", "minimum")

private fun normalizeHeader(cell: String) = cell.trim().lowercase().replace('_', ' ').replace(Regex("\\s+"), " ")

/**
 * Membaca CSV barang. Galat per baris dikumpulkan; galat berkas (judul, ukuran, encoding) dilempar.
 * [units] berisi satuan master selain pcs dan m yang boleh dipakai di kolom satuan.
 */
fun parseProductCsv(bytes: ByteArray, units: List<UnitOfSale> = emptyList()): ParsedImport {
    val records = CsvParser.parse(CsvParser.decode(bytes))
    require(records.isNotEmpty()) { "Berkas kosong." }
    val header = records.first().cells.map { headerAliases[normalizeHeader(it)] }
    val missing = requiredColumns.filter { it !in header }
    require(missing.isEmpty()) {
        "Baris judul tidak lengkap. Kolom yang dibutuhkan: nama, kategori, satuan, harga jual, modal, stok awal, stok minimum, barcode (opsional)."
    }
    val index = header.withIndex().filter { it.value != null }.associate { it.value!! to it.index }
    val rows = ArrayList<ImportRow>()
    val errors = ArrayList<ImportError>()
    val firstByName = HashMap<String, Int>()
    val firstByBarcode = HashMap<String, Int>()
    for (record in records.drop(1)) {
        fun cell(key: String) = index[key]?.let { record.cells.getOrNull(it) }.orEmpty().trim()
        fun fail(reason: String, short: String = reason, column: String? = null, value: String? = null) { errors.add(ImportError(record.line, reason, short, column, value)) }
        if (record.cells.size > header.size && record.cells.drop(header.size).any { it.isNotBlank() }) {
            fail("Kolom lebih banyak dari judul. Beri tanda kutip bila nama memuat pemisah.", "Kolom lebih banyak dari judul", value = record.cells.drop(header.size).filter { it.isNotBlank() }.joinToString(" ; ")); continue
        }
        val name = cell("name").replace(Regex("\\s+"), " ")
        val category = cell("category").replace(Regex("\\s+"), " ")
        if (name.isEmpty()) { fail("Nama kosong.", "Nama kosong", "nama"); continue }
        if (name.length > 120) { fail("Nama lebih dari 120 karakter.", "Nama lebih dari 120 karakter", "nama", name.take(40) + "…"); continue }
        if (category.isEmpty()) { fail("Kategori kosong.", "Kategori kosong", "kategori"); continue }
        val unitCell = cell("unit").replace(Regex("\\s+"), " ")
        val unit = when (unitCell.lowercase()) {
            "pcs", "pc" -> UnitOfSale.PCS
            "m", "meter" -> UnitOfSale.METER
            else -> units.firstOrNull { it.label.equals(unitCell, ignoreCase = true) } ?: run {
                fail(if (unitCell.isEmpty()) "Satuan kosong. Isi pcs, m, atau satuan yang sudah terdaftar."
                    else "Satuan \"$unitCell\" belum terdaftar. Isi pcs, m, atau tambahkan satuan lewat form barang.",
                    if (unitCell.isEmpty()) "Satuan kosong" else "Satuan belum terdaftar", "satuan", unitCell)
                null
            } ?: continue
        }
        val price = parseRupiahCell(cell("price")) ?: run { fail("Harga jual \"${cell("price")}\" bukan rupiah bulat yang valid (maksimal Rp1.000.000.000).", "Harga jual bukan rupiah bulat (maks Rp1.000.000.000)", "harga jual", cell("price")); null } ?: continue
        val cost = parseRupiahCell(cell("cost")) ?: run { fail("Modal \"${cell("cost")}\" bukan rupiah bulat yang valid (maksimal Rp1.000.000.000).", "Modal bukan rupiah bulat (maks Rp1.000.000.000)", "modal", cell("cost")); null } ?: continue
        val stock = parseQuantityCell(cell("stock"), unit) ?: run {
            fail(if (!unit.decimal) "Stok awal \"${cell("stock")}\" harus bilangan bulat." else "Stok awal \"${cell("stock")}\" tidak valid. Satuan ${unit.label} boleh sampai 2 desimal.",
                if (!unit.decimal) "Stok awal harus bilangan bulat" else "Stok awal tidak valid (maks 2 desimal)", "stok awal", cell("stock"))
            null
        } ?: continue
        val minimum = parseQuantityCell(cell("minimum"), unit) ?: run {
            fail(if (!unit.decimal) "Stok minimum \"${cell("minimum")}\" harus bilangan bulat." else "Stok minimum \"${cell("minimum")}\" tidak valid.",
                if (!unit.decimal) "Stok minimum harus bilangan bulat" else "Stok minimum tidak valid (maks 2 desimal)", "stok minimum", cell("minimum"))
            null
        } ?: continue
        if (stock > MAX_UNITS || minimum > MAX_UNITS) { fail("Jumlah melebihi 100.000.", "Jumlah melebihi 100.000", if (stock > MAX_UNITS) "stok awal" else "stok minimum", cell(if (stock > MAX_UNITS) "stock" else "minimum")); continue }
        val barcode = cell("barcode").ifEmpty { null }
        if (barcode != null && barcode.length > 64) { fail("Barcode lebih dari 64 karakter.", "Barcode lebih dari 64 karakter", "barcode", barcode.take(40) + "…"); continue }
        val nameKey = name.lowercase()
        val duplicateOf = firstByName[nameKey]
        if (duplicateOf != null) { fail("Nama sama dengan baris $duplicateOf di berkas ini.", "Nama sama dengan baris $duplicateOf", "nama", name); continue }
        if (barcode != null) {
            val key = barcode.lowercase()
            if (key in firstByBarcode) { fail("Barcode sama dengan baris ${firstByBarcode[key]} di berkas ini.", "Barcode sama dengan baris ${firstByBarcode[key]}", "barcode", barcode); continue }
            firstByBarcode[key] = record.line
        }
        firstByName[nameKey] = record.line
        rows.add(ImportRow(record.line, name, category, unit, price, cost, stock, minimum, barcode))
    }
    return ParsedImport(rows, errors, records.size - 1)
}

enum class ExistingMode { SKIP, UPDATE }

class ImportPlan(val create: List<ImportRow>, val update: List<Pair<ImportRow, Product>>, val errors: List<ImportError>)

/** Mencocokkan baris dengan barang yang sudah ada (nama atau barcode, tanpa membedakan huruf besar kecil). */
fun planImport(rows: List<ImportRow>, existing: List<Product>): ImportPlan {
    val byName = existing.associateBy { it.name.lowercase() }
    val byBarcode = existing.filter { it.barcode != null }.associateBy { it.barcode!!.lowercase() }
    val create = ArrayList<ImportRow>()
    val update = ArrayList<Pair<ImportRow, Product>>()
    val errors = ArrayList<ImportError>()
    for (row in rows) {
        val sameName = byName[row.name.lowercase()]
        val sameBarcode = row.barcode?.let { byBarcode[it.lowercase()] }
        when {
            sameBarcode != null && sameBarcode.id != sameName?.id ->
                errors.add(ImportError(row.line, "Barcode sudah dipakai barang lain (${sameBarcode.name}).", "Barcode dipakai ${sameBarcode.name}", "barcode", row.barcode))
            sameName != null && sameName.unit != row.unit.name ->
                {
                val existingUnit = UnitOfSale.of(sameName.unit).label
                errors.add(ImportError(row.line, "Satuan berbeda dari barang yang sudah ada ($existingUnit).",
                    "Satuan beda dari barang yang ada ($existingUnit)", "satuan", row.unit.label))
            }
            sameName != null -> update.add(row to sameName)
            else -> create.add(row)
        }
    }
    return ImportPlan(create, update, errors)
}
