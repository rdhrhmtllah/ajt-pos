package id.ajtelektronik.pos

import android.content.Context
import android.database.Cursor
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.room.InvalidationTracker
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Data terpusat (lihat docs/data-terpusat.md). Server pusat sumber kebenaran; database di HP adalah salinan untuk tampil cepat
 * dan bekerja offline.
 *
 * - Setiap tindakan di HP dicatat sebagai **peristiwa** (`SyncEvent`) beserta kunci baris yang berubah (`SyncOutbox`, diisi trigger).
 * - `SyncShadow` menyimpan baris resmi terakhir dari server. Saat kirim, HP mengirim kolom yang berubah dibanding bayangan itu,
 *   sehingga server bisa mendeteksi tabrakan per kolom.
 * - Server menjawab per peristiwa (diterima/ditolak + baris resmi). Lalu HP menarik semua perubahan sejak posisi terakhir.
 * - Saat menulis data dari server, `SyncApplying` berisi satu baris agar trigger tidak mencatatnya sebagai perubahan HP.
 */
internal object SyncSchema {
    class Table(val name: String, val keys: List<String>, val intKey: Boolean = false)

    /** Tabel yang diubah HP lewat peristiwa, berurutan induk lalu anak. */
    val tables = listOf(
        Table("Category", listOf("name")),
        Table("UnitDef", listOf("code")),
        Table("Product", listOf("id")),
        Table("StockReceipt", listOf("id")),
        Table("StockMovement", listOf("id")),
        Table("Sale", listOf("id")),
        Table("SaleLine", listOf("id")),
        Table("Ticket", listOf("id")),
        Table("RepairPart", listOf("ticketId", "productId")),
        Table("CashEntry", listOf("id")),
        Table("CashCount", listOf("id")),
        Table("SaleReturn", listOf("id")),
        Table("AuditEvent", listOf("id")),
    )
    val byName = tables.associateBy { it.name }

    /** Tabel yang hanya ditarik dari server (daftar petugas). Setelan toko bersama ditulis ke ReceiptSettings. */
    val pullOnly = listOf(Table("Operator", listOf("id")))
    fun keysOf(table: String): List<String> = (byName[table] ?: pullOnly.firstOrNull { it.name == table })?.keys ?: listOf("id")

    /** Kolom yang hanya diisi server: tidak pernah dikirim HP. */
    val serverColumns = setOf("number")

    private fun keyValues(prefix: String, t: Table) =
        "'${t.name}', $prefix.`${t.keys[0]}`, " + (t.keys.getOrNull(1)?.let { "$prefix.`$it`" } ?: "NULL")

    private const val CURRENT_EVENT = "(SELECT seq FROM SyncEvent WHERE open = 1 ORDER BY seq DESC LIMIT 1)"
    private const val NOT_APPLYING = "WHEN NOT EXISTS (SELECT 1 FROM SyncApplying)"

    fun install(db: SupportSQLiteDatabase) {
        // Trigger versi lama (sinkron satu arah) diganti.
        for (t in tables + pullOnly + Table("ReceiptSettings", listOf("id"))) for (s in listOf("ins", "upd", "del")) db.execSQL("DROP TRIGGER IF EXISTS ajt_sync_${t.name}_$s")
        db.execSQL("CREATE TABLE IF NOT EXISTS SyncOutbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, tbl TEXT NOT NULL, k1 TEXT NOT NULL, k2 TEXT)")
        if (!hasColumn(db, "SyncOutbox", "ev")) db.execSQL("ALTER TABLE SyncOutbox ADD COLUMN ev INTEGER")
        db.execSQL("CREATE INDEX IF NOT EXISTS SyncOutbox_ev ON SyncOutbox(ev)")
        db.execSQL("CREATE INDEX IF NOT EXISTS SyncOutbox_key ON SyncOutbox(tbl, k1, k2)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS SyncEvent (seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL, kind TEXT NOT NULL,
            user TEXT NOT NULL, approver TEXT, createdAt INTEGER NOT NULL, offline INTEGER NOT NULL DEFAULT 0, open INTEGER NOT NULL DEFAULT 1)""")
        db.execSQL("CREATE TABLE IF NOT EXISTS SyncShadow (tbl TEXT NOT NULL, k1 TEXT NOT NULL, k2 TEXT NOT NULL DEFAULT '', rev INTEGER NOT NULL, row TEXT NOT NULL, PRIMARY KEY (tbl, k1, k2))")
        db.execSQL("CREATE TABLE IF NOT EXISTS SyncApplying (x INTEGER)")
        db.execSQL("DELETE FROM SyncApplying")
        db.execSQL("CREATE TABLE IF NOT EXISTS SyncNotice (seq INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, text TEXT NOT NULL, ref TEXT, seen INTEGER NOT NULL DEFAULT 0)")
        for (t in tables) {
            val n = t.name
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ajt_v2_${n}_ins AFTER INSERT ON `$n` $NOT_APPLYING BEGIN " +
                "INSERT INTO SyncOutbox(ev, tbl, k1, k2) VALUES ($CURRENT_EVENT, ${keyValues("NEW", t)}); END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ajt_v2_${n}_upd AFTER UPDATE ON `$n` $NOT_APPLYING BEGIN " +
                "INSERT INTO SyncOutbox(ev, tbl, k1, k2) SELECT $CURRENT_EVENT, ${keyValues("OLD", t)} WHERE ${t.keys.joinToString(" OR ") { "OLD.`$it` IS NOT NEW.`$it`" }}; " +
                "INSERT INTO SyncOutbox(ev, tbl, k1, k2) VALUES ($CURRENT_EVENT, ${keyValues("NEW", t)}); END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ajt_v2_${n}_del AFTER DELETE ON `$n` $NOT_APPLYING BEGIN " +
                "INSERT INTO SyncOutbox(ev, tbl, k1, k2) VALUES ($CURRENT_EVENT, ${keyValues("OLD", t)}); END")
        }
        installed = true
    }

    fun uninstall(db: SupportSQLiteDatabase) {
        for (t in tables) for (s in listOf("ins", "upd", "del")) {
            db.execSQL("DROP TRIGGER IF EXISTS ajt_v2_${t.name}_$s")
            db.execSQL("DROP TRIGGER IF EXISTS ajt_sync_${t.name}_$s")
        }
        installed = false
    }

    @Volatile var installed = false

    fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean =
        db.query("PRAGMA table_info(`$table`)").use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.any { it == column } }
}

/**
 * Jalankan [block] sebagai satu peristiwa (satu tindakan bisnis) atas nama akun [user]. Semua baris yang berubah di dalamnya
 * dikirim ke server bersama-sama dan diterima atau ditolak bersama-sama. Peristiwa bersarang digabung ke yang terluar.
 */
internal suspend fun <T> StoreDatabase.event(kind: String, user: String, approver: String? = null, block: suspend () -> T): T = withTransaction {
    val db = openHelper.writableDatabase
    val owner = SyncSchema.installed && db.query("SELECT COUNT(*) FROM SyncEvent WHERE open = 1").use { it.moveToFirst() && it.getInt(0) == 0 }
    if (owner) {
        db.execSQL("INSERT INTO SyncEvent(id, kind, user, approver, createdAt, offline, open) VALUES (?, ?, ?, ?, ?, 0, 1)",
            arrayOf<Any?>(java.util.UUID.randomUUID().toString(), kind, user, approver?.takeIf { it.isNotBlank() }, System.currentTimeMillis()))
    }
    try {
        block()
    } finally {
        if (owner) db.execSQL("UPDATE SyncEvent SET open = 0 WHERE open = 1")
    }
}

/** Status sinkron untuk layar Setelan. */
internal data class SyncStatus(
    val paired: Boolean = false,
    val server: String = "",
    val pending: Int = 0,
    val sending: Boolean = false,
    val lastSuccessAt: Long = 0,
    val lastError: String? = null,
    /** Sedang mendaftar otomatis ke server (HP baru, tanpa kode pairing). */
    val enrolling: Boolean = false,
    /** Bisa mendaftar otomatis: APK membawa kunci pendaftaran dan HP tidak sengaja diputuskan. */
    val canEnroll: Boolean = false,
    /** Sudah pernah menarik seluruh data dari server (HP siap dipakai). */
    val ready: Boolean = false,
    /** Sedang menarik data pertama kali. */
    val loading: Boolean = false,
)

/** Hasil login akun di HP. */
internal class LoginResult(val session: String, val account: JSONObject, val deviceCode: String)

internal class ServerSync(
    context: Context, private val database: StoreDatabase, private val scope: CoroutineScope,
    prefsName: String = PREFS,
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var retryJob: Job? = null
    private var pullJob: Job? = null
    private var backoff = 0

    var status by mutableStateOf(SyncStatus())
        private set

    /** Jumlah pemberitahuan penolakan yang belum dibaca (untuk badge/snackbar). */
    var unseenNotices by mutableStateOf(0)
        private set
    /** Pemberitahuan terakhir untuk snackbar. */
    var latestNotice by mutableStateOf<String?>(null)
    /** Akun yang sedang memakai HP; dipakai untuk peristiwa tanpa akun (mis. migrasi). */
    var currentUser: String? = null

    private val observer = object : InvalidationTracker.Observer(SyncSchema.tables.map { it.name }.toTypedArray()) {
        override fun onInvalidated(tables: Set<String>) = kick()
    }

    fun start() {
        refreshStatus()
        if (prefs.getString(KEY_TOKEN, null) != null) installNow()
        database.invalidationTracker.addObserver(observer)
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = kick()
            })
        }
        kick()
        enrollIfNeeded()
        // Tarik perubahan dari HP lain secara berkala selama aplikasi terbuka.
        pullJob = scope.launch {
            while (true) {
                delay(PULL_EVERY_MS)
                if (prefs.getString(KEY_TOKEN, null) != null && status.ready) kick()
            }
        }
    }

    private fun installNow() {
        scope.launch(Dispatchers.IO) { database.withTransaction { SyncSchema.install(database.openHelper.writableDatabase) } }
    }

    // ---------- pendaftaran HP ----------

    fun enrollIfNeeded() {
        if (!autoEnroll()) return
        scope.launch {
            var attempt = 0
            while (autoEnroll()) {
                val result = runCatching { enroll() }
                if (result.isSuccess) return@launch
                val error = result.exceptionOrNull()
                if (error is CancellationException) throw error
                status = status.copy(enrolling = false, lastError = describe(error))
                if (error is ServerError && error.status == 403) return@launch
                delay(RETRY_STEPS[attempt.coerceAtMost(RETRY_STEPS.lastIndex)])
                attempt++
            }
        }
    }

    fun reconnect() {
        prefs.edit().remove(KEY_MANUAL_OFF).apply()
        refreshStatus()
        enrollIfNeeded()
    }

    private val underTest = runCatching { Class.forName("org.robolectric.Robolectric") }.isSuccess

    /** Unit test (Robolectric) tidak boleh mendaftar ke server pusat sungguhan walau kuncinya tertanam di build. */
    val hasEnrollKey get() = BuildConfig.ENROLL_KEY.isNotBlank() && !underTest

    private fun autoEnroll() = hasEnrollKey && prefs.getString(KEY_TOKEN, null) == null && !prefs.getBoolean(KEY_MANUAL_OFF, false)

    private suspend fun enroll() = lock.withLock {
        withContext(Dispatchers.IO) {
            if (!autoEnroll()) return@withContext
            status = status.copy(enrolling = true, lastError = null)
            val name = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
            val response = post("$DEFAULT_SERVER/api/v1/daftar", JSONObject().put("key", BuildConfig.ENROLL_KEY).put("name", name), null)
            connect(DEFAULT_SERVER, response)
        }
        kick()
    }

    private suspend fun connect(server: String, response: JSONObject) {
        val token = response.optString("token").takeIf { it.isNotBlank() } ?: error("Server tidak mengirim token.")
        prefs.edit().putString(KEY_SERVER, server).putString(KEY_TOKEN, token).remove(KEY_LAST_OK).remove(KEY_MANUAL_OFF)
            .remove(KEY_SINCE).remove(KEY_READY).apply()
        database.withTransaction { SyncSchema.install(database.openHelper.writableDatabase) }
        status = SyncStatus(paired = true, server = server, enrolling = false)
        refreshStatus()
    }

    suspend fun pair(serverInput: String, code: String, deviceName: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            val server = normalizeServer(serverInput)
            val response = post("$server/api/v1/pair", JSONObject().put("code", code.trim()).put("name", deviceName), null)
            connect(server, response)
        }
        kick()
    }

    suspend fun unpair() = lock.withLock {
        withContext(Dispatchers.IO) {
            retryJob?.cancel()
            database.withTransaction { SyncSchema.uninstall(database.openHelper.writableDatabase) }
            prefs.edit().remove(KEY_TOKEN).remove(KEY_LAST_OK).remove(KEY_SINCE).remove(KEY_READY).putBoolean(KEY_MANUAL_OFF, true).apply()
            status = SyncStatus(server = prefs.getString(KEY_SERVER, "") ?: "")
        }
    }

    /** Hanya untuk uji: pakai server dan token perangkat yang sudah didaftarkan. */
    internal suspend fun useServerForTest(server: String, token: String) {
        prefs.edit().putString(KEY_SERVER, server).putString(KEY_TOKEN, token).commit()
        database.withTransaction { SyncSchema.install(database.openHelper.writableDatabase) }
        refreshStatus()
    }

    private fun creds(): Pair<String, String>? {
        val token = prefs.getString(KEY_TOKEN, null) ?: return null
        val server = prefs.getString(KEY_SERVER, null) ?: return null
        return server to token
    }

    // ---------- akun ----------

    /** Tunggu HP terdaftar di server (pendaftaran otomatis), paling lama [ms]. */
    suspend fun awaitDevice(ms: Long = 20_000): Boolean {
        enrollIfNeeded()
        return withTimeoutOrNull(ms) {
            while (prefs.getString(KEY_TOKEN, null) == null) delay(200)
            true
        } ?: false
    }

    /** Login akun (sandi sama dengan web admin). Lempar [ServerError] dengan pesan untuk ditampilkan. */
    suspend fun login(username: String, password: String): LoginResult = withContext(Dispatchers.IO) {
        if (prefs.getString(KEY_TOKEN, null) == null && !awaitDevice()) {
            throw ServerError(status.lastError ?: "HP belum terhubung ke server pusat. Periksa internet lalu coba lagi.")
        }
        val (server, token) = creds() ?: throw ServerError("HP belum terhubung ke server pusat.")
        val r = try {
            post("$server/api/v2/masuk", JSONObject().put("nama", username).put("sandi", password), token)
        } catch (e: Unauthorized) {
            throw ServerError(e.message ?: "Nama pengguna atau sandi salah.", 401)
        }
        val device = r.optJSONObject("perangkat")
        val code = device?.optString("kode").orEmpty()
        if (code.isNotBlank()) prefs.edit().putString(KEY_DEVICE_CODE, code).apply()
        LoginResult(r.getString("sesi"), r.getJSONObject("akun"), code)
    }

    /** Perbarui hak akses akun dari server. Null bila offline; lempar [Unauthorized] bila sesi berakhir/akun nonaktif. */
    suspend fun refreshAccount(session: String): JSONObject? = withContext(Dispatchers.IO) {
        val (server, token) = creds() ?: return@withContext null
        try {
            get("$server/api/v2/saya", token, session).getJSONObject("akun")
        } catch (e: ServerError) {
            if (e.status == 403) throw Unauthorized(e.message ?: "Sesi berakhir.") else null
        } catch (e: java.io.IOException) {
            null
        }
    }

    suspend fun logout(session: String) = withContext(Dispatchers.IO) {
        val (server, token) = creds() ?: return@withContext
        runCatching { post("$server/api/v2/keluar", JSONObject(), token, session) }
    }

    /** Nomor sementara untuk nota/tiket yang dibuat di HP ini: S-<kode HP>-<urut>. Urutan tidak pernah diulang. */
    @Synchronized
    fun nextTempNumber(): String {
        val code = prefs.getString(KEY_DEVICE_CODE, null) ?: "HP"
        val next = prefs.getLong(KEY_TEMP_SEQ, 0) + 1
        prefs.edit().putLong(KEY_TEMP_SEQ, next).commit()
        return "S-$code-${next.toString().padStart(4, '0')}"
    }

    // ---------- kirim + tarik ----------

    @Volatile private var again = false
    @Volatile private var running = false

    /**
     * Minta sinkron. Bila sedang berjalan, cukup ditandai agar diulang setelah selesai: sinkron yang sedang berjalan tidak
     * pernah dibatalkan (jawaban server yang sudah diterapkan di server tidak boleh hilang di HP).
     */
    fun kick() {
        if (prefs.getString(KEY_TOKEN, null) == null) return
        backoff = 0
        if (running) {
            again = true
            return
        }
        retryJob?.cancel() // hanya jeda tunggu-ulang
        retryJob = scope.launch { pump() }
    }

    private suspend fun pump() {
        running = true
        try {
            pumpLoop()
        } finally {
            running = false
        }
    }

    private suspend fun pumpLoop() {
        while (true) {
            again = false
            val result = runCatching { syncOnce() }
            if (result.isSuccess) {
                backoff = 0
                if (again && pendingEvents() > 0) continue
                return
            }
            val error = result.exceptionOrNull()
            if (error is CancellationException) throw error
            status = status.copy(sending = false, loading = false, lastError = describe(error))
            if (error is Unauthorized) return
            // Jeda tunggu-ulang boleh diputus kick() berikutnya (mis. jaringan kembali).
            running = false
            delay(RETRY_STEPS[backoff.coerceAtMost(RETRY_STEPS.lastIndex)])
            running = true
            backoff++
        }
    }

    /** Kirim semua peristiwa lalu tarik perubahan. Kirim dulu agar perubahan HP ini tidak tertimpa salinan lama. */
    suspend fun syncOnce() = lock.withLock {
        withContext(Dispatchers.IO) {
            val token = prefs.getString(KEY_TOKEN, null) ?: return@withContext
            val server = prefs.getString(KEY_SERVER, null) ?: return@withContext
            if (!SyncSchema.installed) database.withTransaction { SyncSchema.install(database.openHelper.writableDatabase) }
            flushLegacy(server, token)
            if (!prefs.getBoolean(KEY_MIGRATED, false)) {
                val user = currentUser ?: return@withContext // migrasi menunggu akun login
                enqueueMigration(user)
                prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
            }
            sendAll(server, token)
            pullAll(server, token)
            status = status.copy(sending = false, loading = false, lastError = null, lastSuccessAt = System.currentTimeMillis(), ready = true)
            prefs.edit().putLong(KEY_LAST_OK, status.lastSuccessAt).putBoolean(KEY_READY, true).apply()
            refreshStatus()
        }
    }

    /** Antrean versi lama (aplikasi 0.8.x, sinkron satu arah) yang belum terkirim: kirim lewat jalur lama sekali, lalu kosongkan. */
    private fun flushLegacy(server: String, token: String) {
        val db = database.openHelper.writableDatabase
        while (true) {
            val keys = LinkedHashMap<Triple<String, String, String?>, Unit>()
            var maxSeq = -1L
            db.query("SELECT seq, tbl, k1, k2 FROM SyncOutbox WHERE ev IS NULL AND seq <= (SELECT COALESCE(MAX(seq), 0) FROM SyncOutbox WHERE ev IS NULL) ORDER BY seq LIMIT 300").use { c ->
                while (c.moveToNext()) {
                    maxSeq = c.getLong(0)
                    keys[Triple(c.getString(1), c.getString(2), if (c.isNull(3)) null else c.getString(3))] = Unit
                }
            }
            if (maxSeq < 0 || !prefs.getBoolean(KEY_LEGACY_ONLY, true)) {
                // Setelah peralihan, baris tanpa peristiwa (mis. tulis di luar event) diikat ke peristiwa umum.
                if (maxSeq >= 0) adoptOrphans(db)
                return
            }
            val changes = JSONArray()
            for ((tbl, k1, k2) in keys.keys) {
                val keysOf = SyncSchema.keysOf(tbl)
                val where = keysOf.joinToString(" AND ") { "`$it` = ?" }
                val args: Array<Any?> = if (k2 == null) arrayOf(k1) else arrayOf(k1, k2)
                val row = runCatching { db.query("SELECT * FROM `$tbl` WHERE $where", args).use { c -> if (c.moveToFirst()) rowJson(c) else null } }.getOrNull()
                val key = JSONArray().put(if (tbl == "ReceiptSettings") k1.toLong() else k1)
                if (k2 != null) key.put(k2)
                row?.let { r -> listOf("pinSalt", "pinHash", "recoverySalt", "recoveryHash", "printerAddress").forEach { r.remove(it) } }
                changes.put(JSONObject().put("t", tbl).put("k", key).apply { if (row == null) put("op", "d") else put("op", "u").put("r", row) })
            }
            try {
                post("$server/api/v1/sync", JSONObject().put("seq", maxSeq).put("changes", changes), token)
            } catch (e: ServerError) {
                if (e.status != 403) throw e
                // Jalur lama tertutup untuk HP ini: kirim sebagai peristiwa biasa atas nama akun yang login.
                prefs.edit().putBoolean(KEY_LEGACY_ONLY, false).apply()
                continue
            }
            db.execSQL("DELETE FROM SyncOutbox WHERE ev IS NULL AND seq <= $maxSeq")
        }
    }

    private fun adoptOrphans(db: SupportSQLiteDatabase) {
        val user = currentUser ?: return
        db.beginTransaction()
        try {
            db.execSQL("INSERT INTO SyncEvent(id, kind, user, createdAt, offline, open) VALUES (?, 'ubah', ?, ?, 0, 0)",
                arrayOf<Any?>(java.util.UUID.randomUUID().toString(), user, System.currentTimeMillis()))
            db.execSQL("UPDATE SyncOutbox SET ev = (SELECT MAX(seq) FROM SyncEvent) WHERE ev IS NULL")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Sekali saat HP pertama memakai data terpusat: seluruh data lama di HP dikirim sebagai migrasi (server hanya menambah yang belum ada). */
    private suspend fun enqueueMigration(user: String) {
        prefs.edit().putBoolean(KEY_LEGACY_ONLY, false).apply()
        database.withTransaction {
            val db = database.openHelper.writableDatabase
            for (t in SyncSchema.tables) {
                val keyCols = t.keys.joinToString(", ") { "`$it`" }
                // Baris yang sudah punya peristiwa sendiri (mis. penjualan sesaat setelah login) tidak ikut dipindahkan.
                val own = t.keys.withIndex().joinToString(" AND ") { (i, k) -> "o.k${i + 1} = `${t.name}`.`$k`" }
                val rows = db.query("SELECT $keyCols FROM `${t.name}` WHERE NOT EXISTS (SELECT 1 FROM SyncOutbox o WHERE o.tbl = '${t.name}' AND o.ev IS NOT NULL AND $own)").use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to if (t.keys.size > 1) c.getString(1) else null) } }
                rows.chunked(100).forEach { chunk ->
                    db.execSQL("INSERT INTO SyncEvent(id, kind, user, createdAt, offline, open) VALUES (?, 'migrasi', ?, ?, 1, 0)",
                        arrayOf<Any?>(java.util.UUID.randomUUID().toString(), user, System.currentTimeMillis()))
                    for ((k1, k2) in chunk) {
                        db.execSQL("INSERT INTO SyncOutbox(ev, tbl, k1, k2) VALUES ((SELECT MAX(seq) FROM SyncEvent), ?, ?, ?)", arrayOf<Any?>(t.name, k1, k2))
                    }
                }
            }
        }
    }

    /** Peristiwa yang sudah dikirim ulang karena struknya tercetak (lihat sendAll); penolakan berikutnya berlaku. */
    private val resent = HashSet<String>()

    private class PendingEvent(val seq: Long, val id: String, val kind: String, val user: String, val approver: String?, val createdAt: Long, val offline: Boolean)

    private fun sendAll(server: String, token: String) {
        val db = database.openHelper.writableDatabase
        db.execSQL("DELETE FROM SyncEvent WHERE open = 0 AND NOT EXISTS (SELECT 1 FROM SyncOutbox o WHERE o.ev = SyncEvent.seq)")
        while (true) {
            val events = db.query("SELECT seq, id, kind, user, approver, createdAt, offline FROM SyncEvent WHERE open = 0 ORDER BY seq LIMIT 50").use { c ->
                buildList { while (c.moveToNext()) add(PendingEvent(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), if (c.isNull(4)) null else c.getString(4), c.getLong(5), c.getInt(6) != 0)) }
            }
            if (events.isEmpty()) return
            status = status.copy(sending = true)
            // Peristiwa yang menyentuh baris yang sama dengan peristiwa sebelumnya di kiriman ini menunggu kiriman berikut,
            // supaya nilai pembandingnya (bayangan) sudah diperbarui dari jawaban server.
            val batch = JSONArray()
            val sent = mutableListOf<PendingEvent>()
            val touched = HashSet<String>()
            for (e in events) {
                val keys = eventKeys(db, e.seq)
                if (sent.isNotEmpty() && keys.any { it.id in touched }) break
                touched += keys.map { it.id }
                val changes = JSONArray()
                for (k in keys) buildChange(db, k, e.kind == "migrasi")?.let { changes.put(it) }
                batch.put(JSONObject().put("id", e.id).put("user", e.user).put("approver", e.approver ?: "").put("createdAt", e.createdAt)
                    .put("offline", e.offline).put("kind", e.kind).put("changes", changes))
                sent += e
            }
            val response = post("$server/api/v2/kirim", JSONObject().put("peristiwa", batch), token)
            val results = response.optJSONArray("hasil") ?: JSONArray()
            val byId = (0 until results.length()).map { results.getJSONObject(it) }.associateBy { it.optString("id") }
            for (e in sent) {
                val r = byId[e.id] ?: continue
                database.runInTransaction {
                    val printed = printedKeys(db, e.seq)
                    val rejected = r.optString("status") == "ditolak"
                    // Struk sementara tercetak saat kiriman ini berjalan, jadi server menilainya sebagai penjualan online.
                    // Pelanggan sudah memegang struknya: kirim ulang sekali sebagai peristiwa offline.
                    if (rejected && printed.isNotEmpty() && e.id !in resent) {
                        val id = java.util.UUID.randomUUID().toString()
                        resent += id
                        db.execSQL("UPDATE SyncEvent SET id = ?, offline = 1 WHERE seq = ?", arrayOf<Any?>(id, e.seq))
                        return@runInTransaction
                    }
                    val temps = printed.mapNotNull { k ->
                        db.query("SELECT tempNumber FROM `${k.tbl}` WHERE id = ?", arrayOf(k.k1)).use { if (it.moveToFirst()) it.getString(0) else null }
                    }
                    applyOfficial(db, r.optJSONArray("baris"), excludeEvent = e.seq, keepMissing = e.kind == "migrasi")
                    if (rejected) {
                        val reason = r.text("alasan").ifBlank { "Ditolak server." }
                        val label = kindLabel(e.kind) + if (temps.isEmpty()) "" else " ${temps.joinToString()}"
                        notice(db, "$label tidak disimpan: $reason", e.id)
                    } else {
                        // Penanda struk belum ikut di kiriman tadi: susulkan.
                        for (k in printed) {
                            val kept = db.query("SELECT 1 FROM `${k.tbl}` WHERE id = ? AND tempPrinted IS NULL", arrayOf(k.k1)).use { it.moveToFirst() }
                            if (kept) queuePrinted(db, k.tbl, k.k1, e.user)
                        }
                    }
                    db.execSQL("DELETE FROM SyncOutbox WHERE ev = ${e.seq}")
                    db.execSQL("DELETE FROM SyncEvent WHERE seq = ${e.seq}")
                }
            }
            refreshStatus()
        }
    }

    private class Key(val tbl: String, val k1: String, val k2: String?) {
        val id get() = "$tbl|$k1|${k2.orEmpty()}"
    }

    private fun eventKeys(db: SupportSQLiteDatabase, seq: Long): List<Key> =
        db.query("SELECT tbl, k1, k2, MIN(seq) AS first FROM SyncOutbox WHERE ev = $seq GROUP BY tbl, k1, k2 ORDER BY first").use { c ->
            buildList { while (c.moveToNext()) add(Key(c.getString(0), c.getString(1), if (c.isNull(2)) null else c.getString(2))) }
        }.sortedBy { k -> SyncSchema.tables.indexOfFirst { it.name == k.tbl }.let { if (it < 0) 99 else it } }

    /** Perubahan satu baris dibanding bayangan resmi: i (baru), u (kolom berubah), d (hapus), atau null bila tidak ada beda. */
    private fun buildChange(db: SupportSQLiteDatabase, k: Key, migration: Boolean): JSONObject? {
        val t = SyncSchema.byName[k.tbl] ?: return null
        val where = t.keys.joinToString(" AND ") { "`$it` = ?" }
        val args: Array<Any?> = if (k.k2 == null) arrayOf(k.k1) else arrayOf(k.k1, k.k2)
        val row = db.query("SELECT * FROM `${t.name}` WHERE $where", args).use { c -> if (c.moveToFirst()) rowJson(c) else null }
        val shadow = db.query("SELECT rev, row FROM SyncShadow WHERE tbl = ? AND k1 = ? AND k2 = ?", arrayOf(k.tbl, k.k1, k.k2.orEmpty())).use { c ->
            if (c.moveToFirst()) c.getLong(0) to JSONObject(c.getString(1)) else null
        }
        val key = JSONArray().put(k.k1)
        if (k.k2 != null) key.put(k.k2)
        val change = JSONObject().put("t", t.name).put("k", key).put("base", shadow?.first ?: 0)
        if (row == null) {
            if (shadow == null || migration) return null
            return change.put("op", "d")
        }
        SyncSchema.serverColumns.forEach { row.remove(it) }
        if (shadow == null || migration) return change.put("op", "i").put("set", row)
        val set = JSONObject()
        val was = JSONObject()
        for (col in row.keys()) {
            if (!shadow.second.has(col)) continue // kolom lokal saja
            val mine = row.opt(col)
            val official = shadow.second.opt(col)
            if (!sameValue(mine, official)) {
                set.put(col, mine)
                was.put(col, official ?: JSONObject.NULL)
            }
        }
        if (set.length() == 0) return null
        return change.put("op", "u").put("set", set).put("was", was)
    }

    private fun sameValue(a: Any?, b: Any?): Boolean {
        val x = if (a == JSONObject.NULL) null else a
        val y = if (b == JSONObject.NULL) null else b
        if (x == null || y == null) return x == y
        if (x is Number && y is Number) return x.toLong() == y.toLong()
        if (x is Boolean || y is Boolean) return asLong(x) == asLong(y)
        return x.toString() == y.toString()
    }

    private fun asLong(v: Any?): Long? = when (v) {
        is Boolean -> if (v) 1 else 0
        is Number -> v.toLong()
        is String -> v.toLongOrNull()
        else -> null
    }

    private fun kindLabel(kind: String) = when (kind) {
        "jual" -> "Penjualan"
        "batal" -> "Pembatalan nota"
        "stok_masuk" -> "Stok masuk"
        "stok_koreksi" -> "Koreksi stok"
        "barang" -> "Perubahan barang"
        "servis" -> "Perubahan servis"
        "retur" -> "Retur"
        "kas" -> "Catatan kas"
        "migrasi" -> "Pengiriman data lama"
        "struk" -> "Penanda struk sementara"
        else -> "Perubahan"
    }

    private fun notice(db: SupportSQLiteDatabase, text: String, ref: String?) {
        db.execSQL("INSERT INTO SyncNotice(at, text, ref) VALUES (?, ?, ?)", arrayOf<Any?>(System.currentTimeMillis(), text, ref))
        latestNotice = text
        unseenNotices++
    }

    /** Pemberitahuan penolakan terbaru (untuk layar Setelan). */
    fun notices(limit: Int = 30): List<Pair<Long, String>> = runCatching {
        database.openHelper.readableDatabase.query("SELECT at, text FROM SyncNotice ORDER BY seq DESC LIMIT $limit").use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) }
        }
    }.getOrDefault(emptyList())

    fun markNoticesSeen() {
        unseenNotices = 0
        latestNotice = null
    }

    private fun pullAll(server: String, token: String) {
        val db = database.openHelper.writableDatabase
        // Setelan toko yang ditarik versi lama belum memuat gaya struk dan situs: tarik penuh sekali lagi.
        val stale = prefs.getInt(KEY_PROFILE_FIELDS, 0) < PROFILE_FIELDS
        var since = if (stale) 0L else prefs.getLong(KEY_SINCE, 0)
        val full = since == 0L
        if (full) status = status.copy(loading = true)
        val changes = mutableListOf<JSONObject>()
        while (true) {
            val r = get("$server/api/v2/tarik?sejak=$since&batas=1000", token)
            val list = r.optJSONArray("perubahan") ?: JSONArray()
            for (i in 0 until list.length()) changes += list.getJSONObject(i)
            since = r.optLong("sampai", since)
            if (!r.optBoolean("lagi")) break
        }
        if (changes.isEmpty() && !full) return
        database.runInTransaction {
            db.query("PRAGMA defer_foreign_keys = ON").close()
            // Induk dulu, lalu anak; dalam tabel yang sama mengikuti urutan versi.
            val order = (SyncSchema.pullOnly + SyncSchema.tables).map { it.name }
            val rows = changes.filter { it.has("r") }.sortedWith(compareBy({ order.indexOf(it.optString("t")).let { i -> if (i < 0) -1 else i } }, { it.optLong("rev") }))
            val seen = HashMap<String, HashSet<String>>()
            applyRows(db, rows, seen)
            for (c in changes.filter { it.has("hapus") }.sortedByDescending { order.indexOf(it.optString("t")) }) {
                val k = c.getJSONArray("hapus")
                applyDelete(db, c.getString("t"), k.getString(0), if (k.length() > 1) k.getString(1) else null)
            }
            if (full) reportLocalOnly(db, seen)
        }
        prefs.edit().putLong(KEY_SINCE, since).putInt(KEY_PROFILE_FIELDS, PROFILE_FIELDS).apply()
    }

    /** Baris resmi dari jawaban kirim (null = tidak ada di server). [keepMissing]: data lama yang tidak diterima server tetap disimpan di HP. */
    private fun applyOfficial(db: SupportSQLiteDatabase, rows: JSONArray?, excludeEvent: Long, keepMissing: Boolean) {
        if (rows == null) return
        db.query("PRAGMA defer_foreign_keys = ON").close()
        val list = (0 until rows.length()).map { rows.getJSONObject(it) }
        val present = list.filter { !it.isNull("r") }.map { JSONObject().put("t", it.getString("t")).put("rev", it.optLong("rev")).put("r", it.getJSONObject("r")) }
        applyRows(db, present, HashMap(), excludeEvent)
        if (keepMissing) return
        for (x in list.filter { it.isNull("r") }.reversed()) {
            val k = x.getJSONArray("k")
            applyDelete(db, x.getString("t"), k.get(0).toString(), if (k.length() > 1) k.get(1).toString() else null, excludeEvent)
        }
    }

    private val columnCache = HashMap<String, List<Pair<String, Boolean>>>()

    /** Kolom tabel lokal beserta tanda NOT NULL. */
    private fun columns(db: SupportSQLiteDatabase, table: String) = columnCache.getOrPut(table) {
        db.query("PRAGMA table_info(`$table`)").use { c -> buildList { while (c.moveToNext()) add(c.getString(1) to (c.getInt(3) != 0)) } }
    }

    /** Ada perubahan HP ini yang belum terkirim untuk baris ini (selain peristiwa [exclude])? Bila ya, salinan lokal tidak ditimpa. */
    private fun pending(db: SupportSQLiteDatabase, table: String, k1: String, k2: String?, exclude: Long = -1): Boolean =
        db.query("SELECT 1 FROM SyncOutbox WHERE tbl = ? AND k1 = ? AND (k2 IS ? OR k2 = ?) AND (ev IS NULL OR ev != ?) LIMIT 1",
            arrayOf<Any?>(table, k1, k2, k2.orEmpty(), exclude)).use { it.moveToFirst() }

    private fun applyRows(db: SupportSQLiteDatabase, rows: List<JSONObject>, seen: HashMap<String, HashSet<String>>, exclude: Long = -1) {
        db.execSQL("INSERT INTO SyncApplying(x) VALUES (1)")
        try {
            for (c in rows) {
                val table = c.getString("t")
                val row = c.getJSONObject("r")
                if (table == "StoreProfile") {
                    applyStoreProfile(db, row)
                    continue
                }
                val keys = SyncSchema.keysOf(table)
                val k1 = row.opt(keys[0])?.toString() ?: continue
                val k2 = keys.getOrNull(1)?.let { row.opt(it)?.toString() }
                seen.getOrPut(table) { HashSet() }.add("$k1|${k2.orEmpty()}")
                if (SyncSchema.byName.containsKey(table)) {
                    db.execSQL("INSERT OR REPLACE INTO SyncShadow(tbl, k1, k2, rev, row) VALUES (?, ?, ?, ?, ?)",
                        arrayOf<Any?>(table, k1, k2.orEmpty(), c.optLong("rev"), row.toString()))
                }
                if (pending(db, table, k1, k2, exclude)) {
                    // Perubahan HP ini belum terkirim: salinan lokal dipertahankan, kecuali kolom milik server (nomor resmi).
                    if (row.has("number") && !row.isNull("number")) {
                        db.execSQL("UPDATE `$table` SET number = ? WHERE `${keys[0]}` = ?", arrayOf<Any?>(row.getString("number"), k1))
                    }
                    continue
                }
                upsert(db, table, keys, row)
            }
        } finally {
            db.execSQL("DELETE FROM SyncApplying")
        }
    }

    private fun upsert(db: SupportSQLiteDatabase, table: String, keys: List<String>, row: JSONObject) {
        val cols = columns(db, table)
        if (cols.isEmpty()) return
        val names = mutableListOf<String>()
        val values = mutableListOf<Any?>()
        for ((name, notNull) in cols) {
            val v = if (row.has(name)) row.opt(name).takeUnless { it == JSONObject.NULL } else null
            if (!row.has(name) && !notNull) continue
            names += name
            values += when (v) {
                null -> if (notNull) defaultFor(table, name) else null
                is Boolean -> if (v) 1L else 0L
                is Number -> if (v is Double || v is Float) v.toDouble() else v.toLong()
                else -> v.toString()
            }
        }
        val keyWhere = keys.joinToString(" AND ") { "`$it` = ?" }
        val keyArgs = keys.map { row.opt(it)?.toString() }
        val sets = names.filter { it !in keys }
        val updated = if (sets.isEmpty()) 0 else {
            val st = db.compileStatement("UPDATE `$table` SET ${sets.joinToString(", ") { "`$it` = ?" }} WHERE $keyWhere")
            var i = 1
            for (n in sets) bind(st, i++, values[names.indexOf(n)])
            for (k in keyArgs) bind(st, i++, k)
            st.executeUpdateDelete()
        }
        if (updated == 0) {
            val st = db.compileStatement("INSERT OR IGNORE INTO `$table` (${names.joinToString(", ") { "`$it`" }}) VALUES (${names.joinToString(", ") { "?" }})")
            values.forEachIndexed { i, v -> bind(st, i + 1, v) }
            st.executeInsert()
        }
    }

    private fun defaultFor(table: String, column: String): Any = when {
        table == "Operator" -> ""
        column in setOf("createdAt", "quantity", "price", "total", "subtotal", "discount", "cashReceived", "averageCost", "minimum",
            "revision", "allowsDecimal", "cancelled", "quantityDelta", "amountPaid", "amount", "counted", "expected", "resellable") -> 0L
        else -> ""
    }

    private fun bind(st: androidx.sqlite.db.SupportSQLiteStatement, i: Int, v: Any?) {
        when (v) {
            null -> st.bindNull(i)
            is Long -> st.bindLong(i, v)
            is Int -> st.bindLong(i, v.toLong())
            is Double -> st.bindDouble(i, v)
            else -> st.bindString(i, v.toString())
        }
    }

    private fun applyDelete(db: SupportSQLiteDatabase, table: String, k1: String, k2: String?, exclude: Long = -1) {
        db.execSQL("DELETE FROM SyncShadow WHERE tbl = ? AND k1 = ? AND k2 = ?", arrayOf<Any?>(table, k1, k2.orEmpty()))
        if (pending(db, table, k1, k2, exclude)) return
        val keys = SyncSchema.keysOf(table)
        if (columns(db, table).isEmpty()) return
        db.execSQL("INSERT INTO SyncApplying(x) VALUES (1)")
        try {
            val where = keys.joinToString(" AND ") { "`$it` = ?" }
            db.execSQL("DELETE FROM `$table` WHERE $where", if (k2 == null) arrayOf<Any?>(k1) else arrayOf<Any?>(k1, k2))
        } finally {
            db.execSQL("DELETE FROM SyncApplying")
        }
    }

    /**
     * Setelah tarik penuh pertama: data lama yang hanya ada di HP ini (migrasinya ditolak server) TIDAK dihapus, supaya tidak
     * ada data hilang. HP hanya memberi tahu jumlahnya; pemilik memeriksa di web admin (log "Server menolak").
     */
    private fun reportLocalOnly(db: SupportSQLiteDatabase, seen: Map<String, Set<String>>) {
        var count = 0
        for (t in SyncSchema.tables) {
            val server = seen[t.name].orEmpty()
            val cols = t.keys.joinToString(", ") { "`$it`" }
            db.query("SELECT $cols FROM `${t.name}`").use { c ->
                while (c.moveToNext()) {
                    val k1 = c.getString(0)
                    val k2 = if (t.keys.size > 1) c.getString(1) else null
                    if ("$k1|${k2.orEmpty()}" !in server && !pending(db, t.name, k1, k2)) count++
                }
            }
        }
        if (count > 0) notice(db, "$count data lama di HP ini belum ada di server pusat. Data tetap disimpan di HP; hubungi pemilik.", null)
    }

    /** Setelan toko bersama dari web admin: ditulis ke bagian identitas toko di setelan struk HP ini (printer tetap milik HP). */
    private fun applyStoreProfile(db: SupportSQLiteDatabase, row: JSONObject) {
        db.execSQL("INSERT OR IGNORE INTO ReceiptSettings(id, paperColumns, autoPrint, cutPaper, storeName, address, phone, footer, openHours, serviceWarranty) " +
            "VALUES (1, 32, 0, 0, '', '', '', '', '', '')")
        db.execSQL("UPDATE ReceiptSettings SET storeName = ?, address = ?, phone = ?, footer = ?, openHours = ?, serviceWarranty = ?, returnDays = ?, receiptStyle = ?, website = ? WHERE id = 1",
            arrayOf<Any?>(row.text("storeName").ifBlank { DEFAULT_RECEIPT_NAME }, row.text("address"), row.text("phone"),
                row.text("footer"), row.text("openHours"), row.text("serviceWarranty"), row.optLong("returnDays", DEFAULT_RETURN_DAYS),
                ReceiptStyle.ofServer(row.text("receiptStyle")).code, row.text("website")))
        prefs.edit().putBoolean(KEY_SHARED_PROFILE, true).apply()
    }

    /** Setelan identitas toko sudah diatur dari web admin (HP tidak mengubahnya). */
    val sharedProfile get() = prefs.getBoolean(KEY_SHARED_PROFILE, false)

    // ---------- nomor resmi ----------

    /**
     * Setelah menyimpan nota/tiket: kirim segera dan tunggu nomor resmi paling lama [ms].
     * Hasil: nomor resmi, null bila tidak sempat (struk sementara), atau [Rejected] bila server menolak.
     */
    suspend fun awaitNumber(table: String, id: String, ms: Long): NumberResult {
        if (prefs.getString(KEY_TOKEN, null) == null) return NumberResult.Pending
        kick()
        val dao = database.openHelper
        val result = withTimeoutOrNull(ms) {
            while (true) {
                val row = withContext(Dispatchers.IO) {
                    dao.readableDatabase.query("SELECT number FROM `$table` WHERE id = ?", arrayOf(id)).use { c -> if (c.moveToFirst()) (if (c.isNull(0)) "" else c.getString(0)) else null }
                }
                when {
                    row == null -> {
                        val reason = withContext(Dispatchers.IO) {
                            dao.readableDatabase.query("SELECT text FROM SyncNotice ORDER BY seq DESC LIMIT 1").use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        }
                        return@withTimeoutOrNull NumberResult.Rejected(reason ?: "Ditolak server.")
                    }
                    row.isNotEmpty() -> return@withTimeoutOrNull NumberResult.Final(row)
                }
                delay(150)
            }
            @Suppress("UNREACHABLE_CODE") NumberResult.Pending
        }
        return result ?: NumberResult.Pending
    }

    /** Tunggu server memutuskan baris [id] (retur, pengembalian uang) sebelum uang diserahkan. Pending = server belum terjangkau. */
    suspend fun awaitSent(table: String, id: String, ms: Long): NumberResult {
        if (prefs.getString(KEY_TOKEN, null) == null) return NumberResult.Pending
        kick()
        return withTimeoutOrNull(ms) {
            var result: NumberResult? = null
            while (result == null) {
                result = withContext(Dispatchers.IO) {
                    val db = database.openHelper.readableDatabase
                    val waiting = db.query("SELECT 1 FROM SyncOutbox WHERE tbl = ? AND k1 = ? LIMIT 1", arrayOf(table, id)).use { it.moveToFirst() }
                    val exists = db.query("SELECT 1 FROM `$table` WHERE id = ?", arrayOf(id)).use { it.moveToFirst() }
                    when {
                        !exists -> NumberResult.Rejected(db.query("SELECT text FROM SyncNotice ORDER BY seq DESC LIMIT 1")
                            .use { c -> if (c.moveToFirst()) c.getString(0) else "Ditolak server." })
                        waiting -> null
                        else -> NumberResult.Final("")
                    }
                }
                if (result == null) delay(150)
            }
            result
        } ?: NumberResult.Pending
    }

    /**
     * Struk bernomor sementara sudah dicetak untuk nota/tiket ini. Peristiwanya ditandai offline agar server menerimanya walau stok
     * ternyata kurang, dan `tempPrinted` dicatat supaya nomor di tangan pelanggan bisa dilacak dari semua HP dan web.
     */
    suspend fun markOffline(table: String, id: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                database.runInTransaction {
                    val db = database.openHelper.writableDatabase
                    val waiting = db.query("SELECT 1 FROM SyncOutbox WHERE tbl = ? AND k1 = ? AND ev IS NOT NULL LIMIT 1", arrayOf(table, id)).use { it.moveToFirst() }
                    if (waiting) {
                        // Belum terkirim, atau sedang dikirim (lihat sendAll): ikut peristiwa yang ada.
                        db.execSQL("UPDATE SyncEvent SET offline = 1 WHERE seq IN (SELECT ev FROM SyncOutbox WHERE tbl = ? AND k1 = ?)", arrayOf<Any?>(table, id))
                        db.execSQL("INSERT INTO SyncApplying(x) VALUES (1)")
                        try {
                            db.execSQL("UPDATE `$table` SET tempPrinted = 1 WHERE id = ?", arrayOf<Any?>(id))
                        } finally {
                            db.execSQL("DELETE FROM SyncApplying")
                        }
                    } else {
                        currentUser?.let { queuePrinted(db, table, id, it) }
                    }
                }
            }
        }
        kick()
    }

    /** Kirim penanda `tempPrinted` sebagai peristiwa tersendiri (nota/tiketnya sudah diterima server). */
    private fun queuePrinted(db: SupportSQLiteDatabase, table: String, id: String, user: String) {
        db.execSQL("INSERT INTO SyncEvent(id, kind, user, createdAt, offline, open) VALUES (?, 'struk', ?, ?, 1, 1)",
            arrayOf<Any?>(java.util.UUID.randomUUID().toString(), user, System.currentTimeMillis()))
        db.execSQL("UPDATE `$table` SET tempPrinted = 1 WHERE id = ?", arrayOf<Any?>(id))
        db.execSQL("UPDATE SyncEvent SET open = 0 WHERE open = 1")
    }

    /** Nota/tiket di peristiwa ini yang struknya sudah dicetak dengan nomor sementara. */
    private fun printedKeys(db: SupportSQLiteDatabase, seq: Long): List<Key> = eventKeys(db, seq).filter { k ->
        (k.tbl == "Sale" || k.tbl == "Ticket") &&
            db.query("SELECT 1 FROM `${k.tbl}` WHERE id = ? AND tempPrinted = 1", arrayOf(k.k1)).use { it.moveToFirst() }
    }

    private fun pendingEvents(): Int = runCatching {
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM SyncEvent WHERE open = 0").use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }.getOrDefault(0)

    fun refreshStatus() {
        val paired = prefs.getString(KEY_TOKEN, null) != null
        val pending = if (!paired) 0 else runCatching {
            database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM SyncEvent WHERE open = 0").use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        status = status.copy(paired = paired, server = prefs.getString(KEY_SERVER, null) ?: DEFAULT_SERVER, pending = pending,
            lastSuccessAt = prefs.getLong(KEY_LAST_OK, 0), canEnroll = autoEnroll(), ready = prefs.getBoolean(KEY_READY, false))
    }

    // ---------- HTTP ----------

    class Unauthorized(message: String) : Exception(message)
    class ServerError(message: String, val status: Int = 0) : Exception(message)

    private fun rowJson(c: Cursor): JSONObject {
        val o = JSONObject()
        for (i in 0 until c.columnCount) {
            val name = c.getColumnName(i)
            when (c.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> o.put(name, JSONObject.NULL)
                Cursor.FIELD_TYPE_INTEGER -> o.put(name, c.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> o.put(name, c.getDouble(i))
                Cursor.FIELD_TYPE_STRING -> o.put(name, c.getString(i))
                else -> {}
            }
        }
        return o
    }

    private fun post(url: String, body: JSONObject, token: String?, session: String? = null) = request("POST", url, body, token, session)
    private fun get(url: String, token: String?, session: String? = null) = request("GET", url, null, token, session)

    private fun request(method: String, url: String, body: JSONObject?, token: String?, session: String?): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("Accept", "application/json")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (session != null) conn.setRequestProperty("X-Sesi", session)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            val message = json.optString("error").ifBlank { "Server menjawab $code." }
            return when {
                code in 200..299 -> json
                code == 401 -> throw Unauthorized(message)
                else -> throw ServerError(message, code)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun describe(error: Throwable?): String = when (error) {
        is Unauthorized -> "${error.message} Hubungkan ulang HP ini."
        is ServerError -> error.message ?: "Server menolak kiriman."
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException ->
            "Tidak tersambung ke server. Data aman di HP dan akan dikirim otomatis."
        is javax.net.ssl.SSLException -> "Sambungan aman ke server gagal. Periksa alamat server."
        else -> error?.message ?: "Gagal mengirim."
    }

    companion object {
        val DEFAULT_SERVER: String = BuildConfig.SERVER_URL
        private const val KEY_SERVER = "server"
        private const val KEY_TOKEN = "token"
        private const val KEY_LAST_OK = "terakhir-ok"
        private const val KEY_MANUAL_OFF = "diputus-manual"
        private const val KEY_SINCE = "tarik-sejak"
        private const val KEY_READY = "siap"
        private const val KEY_MIGRATED = "migrasi-terpusat"
        private const val KEY_LEGACY_ONLY = "antrean-lama"
        private const val KEY_DEVICE_CODE = "kode-hp"
        private const val KEY_TEMP_SEQ = "urut-sementara"
        private const val KEY_SHARED_PROFILE = "setelan-toko-pusat"
        private const val KEY_PROFILE_FIELDS = "isi-setelan-toko"

        /** Naikkan bila [applyStoreProfile] membaca kolom baru. */
        private const val PROFILE_FIELDS = 2
        private const val PULL_EVERY_MS = 30_000L
        private val RETRY_STEPS = longArrayOf(5_000, 15_000, 30_000, 60_000, 120_000, 300_000)

        private const val PREFS = "server-pusat"
        fun prefsFor(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun credentials(context: Context): Pair<String, String>? {
            val prefs = prefsFor(context)
            val token = prefs.getString(KEY_TOKEN, null) ?: return null
            val server = prefs.getString(KEY_SERVER, null) ?: return null
            return server to token
        }

        /** Dipanggil setiap database dibuka: pastikan antrean dan trigger terpasang bila HP sudah terhubung. */
        fun onDatabaseOpen(context: Context, db: SupportSQLiteDatabase) {
            if (prefsFor(context).getString(KEY_TOKEN, null) != null) SyncSchema.install(db)
        }

        fun normalizeServer(input: String): String {
            val s = input.trim().trimEnd('/')
            val url = runCatching { URL(s) }.getOrNull()
            require(url != null && url.protocol == "https" && !url.host.isNullOrBlank()) { "Alamat server harus diawali https://" }
            return s
        }
    }
}

internal sealed interface NumberResult {
    data class Final(val number: String) : NumberResult
    data object Pending : NumberResult
    data class Rejected(val reason: String) : NumberResult
}

/** Teks dari JSON server. optString bawaan Android mengubah null menjadi tulisan "null". */
internal fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
