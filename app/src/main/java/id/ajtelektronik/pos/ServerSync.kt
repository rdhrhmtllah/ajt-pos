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
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tabel yang dikirim ke server pusat beserta kunci utamanya. PinAttempts tidak dikirim.
 * Kolom rahasia (hash PIN petugas) dan alamat printer tidak pernah ikut terkirim.
 */
internal object SyncSchema {
    class Table(val name: String, val keys: List<String>, val intKey: Boolean = false, val skip: Set<String> = emptySet())

    val tables = listOf(
        Table("Operator", listOf("id"), skip = setOf("pinSalt", "pinHash", "recoverySalt", "recoveryHash")),
        Table("Category", listOf("name")),
        Table("UnitDef", listOf("code")),
        Table("Product", listOf("id")),
        Table("StockReceipt", listOf("id")),
        Table("StockMovement", listOf("id")),
        Table("Sale", listOf("id")),
        Table("SaleLine", listOf("id")),
        Table("Ticket", listOf("id")),
        Table("RepairPart", listOf("ticketId", "productId")),
        Table("AuditEvent", listOf("id")),
        Table("ReceiptSettings", listOf("id"), intKey = true, skip = setOf("printerAddress")),
    )
    val byName = tables.associateBy { it.name }

    private fun keyValues(prefix: String, t: Table) =
        "'${t.name}', $prefix.`${t.keys[0]}`, " + (t.keys.getOrNull(1)?.let { "$prefix.`$it`" } ?: "NULL")

    /** Pasang antrean dan trigger. Dipanggil saat HP dihubungkan, dan setiap database dibuka selama masih terhubung. */
    fun install(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS SyncOutbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, tbl TEXT NOT NULL, k1 TEXT NOT NULL, k2 TEXT)")
        for (t in tables) {
            val n = t.name
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ajt_sync_${n}_ins AFTER INSERT ON `$n` BEGIN INSERT INTO SyncOutbox(tbl, k1, k2) VALUES (${keyValues("NEW", t)}); END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ajt_sync_${n}_upd AFTER UPDATE ON `$n` BEGIN " +
                "INSERT INTO SyncOutbox(tbl, k1, k2) SELECT ${keyValues("OLD", t)} WHERE ${t.keys.joinToString(" OR ") { "OLD.`$it` IS NOT NEW.`$it`" }}; " +
                "INSERT INTO SyncOutbox(tbl, k1, k2) VALUES (${keyValues("NEW", t)}); END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS ajt_sync_${n}_del AFTER DELETE ON `$n` BEGIN INSERT INTO SyncOutbox(tbl, k1, k2) VALUES (${keyValues("OLD", t)}); END")
        }
    }

    /** Antrekan seluruh isi database sekali, untuk pengiriman pertama setelah dihubungkan. */
    fun enqueueAll(db: SupportSQLiteDatabase) {
        for (t in tables) db.execSQL("INSERT INTO SyncOutbox(tbl, k1, k2) SELECT ${keyValues("x", t)} FROM `${t.name}` x")
    }

    /** Lepas trigger dan antrean saat HP diputuskan dari server, agar antrean tidak menumpuk. */
    fun uninstall(db: SupportSQLiteDatabase) {
        for (t in tables) for (s in listOf("ins", "upd", "del")) db.execSQL("DROP TRIGGER IF EXISTS ajt_sync_${t.name}_$s")
        db.execSQL("DROP TABLE IF EXISTS SyncOutbox")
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
)

/**
 * Mengirim perubahan dari antrean ke server pusat. HP tetap sumber data utama; server hanya menerima salinan.
 * Kirim langsung setiap ada perubahan; bila gagal (offline), antrean tetap tersimpan dan dicoba lagi otomatis.
 */
internal class ServerSync(context: Context, private val database: StoreDatabase, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val prefs = prefsFor(app)
    private val lock = Mutex()
    private var retryJob: Job? = null
    private var backoff = 0

    var status by mutableStateOf(SyncStatus())
        private set

    private val observer = object : InvalidationTracker.Observer(SyncSchema.tables.map { it.name }.toTypedArray()) {
        override fun onInvalidated(tables: Set<String>) = kick()
    }

    fun start() {
        refreshStatus()
        database.invalidationTracker.addObserver(observer)
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = kick()
            })
        }
        kick()
        enrollIfNeeded()
    }

    /** HP baru langsung terhubung ke server pusat tanpa kode pairing, bila APK membawa kunci pendaftaran. */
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
                // Kunci ditolak (APK lama/kunci diganti): berhenti, pemilik bisa memakai kode pairing.
                if (error is ServerError && error.status == 403) return@launch
                delay(RETRY_STEPS[attempt.coerceAtMost(RETRY_STEPS.lastIndex)])
                attempt++
            }
        }
    }

    /** Setelah sengaja diputuskan: izinkan lagi pendaftaran otomatis (tombol Hubungkan lagi). */
    fun reconnect() {
        prefs.edit().remove(KEY_MANUAL_OFF).apply()
        refreshStatus()
        enrollIfNeeded()
    }

    private val underTest = runCatching { Class.forName("org.robolectric.Robolectric") }.isSuccess

    /** Unit test (Robolectric) tidak boleh mendaftar ke server pusat sungguhan walau kuncinya tertanam di build. */
    val hasEnrollKey get() = BuildConfig.ENROLL_KEY.isNotBlank() && !underTest

    private fun autoEnroll() = BuildConfig.ENROLL_KEY.isNotBlank() && prefs.getString(KEY_TOKEN, null) == null && !prefs.getBoolean(KEY_MANUAL_OFF, false)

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

    /** Simpan token, pasang antrean, dan antrekan seluruh data lama sekali. */
    private suspend fun connect(server: String, response: JSONObject) {
        val token = response.optString("token").takeIf { it.isNotBlank() } ?: error("Server tidak mengirim token.")
        database.withTransaction {
            val db = database.openHelper.writableDatabase
            SyncSchema.uninstall(db)
            SyncSchema.install(db)
            SyncSchema.enqueueAll(db)
        }
        prefs.edit().putString(KEY_SERVER, server).putString(KEY_TOKEN, token).remove(KEY_LAST_OK).remove(KEY_MANUAL_OFF).apply()
        status = SyncStatus(paired = true, server = server)
        refreshStatus()
    }

    /** Minta pengiriman segera (perubahan baru, jaringan kembali, atau tombol Kirim sekarang). */
    fun kick() {
        if (prefs.getString(KEY_TOKEN, null) == null) return
        backoff = 0
        retryJob?.cancel()
        retryJob = scope.launch { pump() }
    }

    private suspend fun pump() {
        while (true) {
            val result = runCatching { sendAll() }
            if (result.isSuccess) {
                backoff = 0
                return
            }
            val error = result.exceptionOrNull()
            if (error is CancellationException) throw error
            status = status.copy(sending = false, lastError = describe(error))
            if (error is Unauthorized) return
            delay(RETRY_STEPS[backoff.coerceAtMost(RETRY_STEPS.lastIndex)])
            backoff++
        }
    }

    private suspend fun sendAll() = lock.withLock {
        withContext(Dispatchers.IO) {
            val token = prefs.getString(KEY_TOKEN, null) ?: return@withContext
            val server = prefs.getString(KEY_SERVER, null) ?: return@withContext
            while (true) {
                val batch = readBatch() ?: break
                status = status.copy(sending = true)
                val body = JSONObject().put("seq", batch.maxSeq).put("changes", batch.changes)
                post("$server/api/v1/sync", body, token)
                database.openHelper.writableDatabase.execSQL("DELETE FROM SyncOutbox WHERE seq <= ${batch.maxSeq}")
                status = status.copy(lastSuccessAt = System.currentTimeMillis(), lastError = null)
                prefs.edit().putLong(KEY_LAST_OK, status.lastSuccessAt).apply()
                refreshStatus()
            }
            status = status.copy(sending = false, lastError = null)
            refreshStatus()
        }
    }

    private class Batch(val maxSeq: Long, val changes: JSONArray)

    /** Baca hingga 300 antrean tertua, gabungkan yang sama, lalu ambil isi baris terkini (atau hapus bila sudah tidak ada). */
    private fun readBatch(): Batch? {
        val db = database.openHelper.writableDatabase
        val keys = LinkedHashMap<Triple<String, String, String?>, Unit>()
        var maxSeq = -1L
        db.query("SELECT seq, tbl, k1, k2 FROM SyncOutbox ORDER BY seq LIMIT 300").use { c ->
            while (c.moveToNext()) {
                maxSeq = c.getLong(0)
                keys[Triple(c.getString(1), c.getString(2), if (c.isNull(3)) null else c.getString(3))] = Unit
            }
        }
        if (maxSeq < 0) return null
        val changes = JSONArray()
        for ((tbl, k1, k2) in keys.keys) {
            val t = SyncSchema.byName[tbl] ?: continue
            val key = JSONArray().put(if (t.intKey) k1.toLong() else k1)
            if (k2 != null) key.put(k2)
            val where = t.keys.joinToString(" AND ") { "`$it` = ?" }
            val args: Array<Any?> = if (k2 == null) arrayOf(k1) else arrayOf(k1, k2)
            val row = db.query("SELECT * FROM `$tbl` WHERE $where", args).use { c -> if (c.moveToFirst()) rowJson(c, t.skip) else null }
            changes.put(JSONObject().put("t", tbl).put("k", key).apply {
                if (row == null) put("op", "d") else put("op", "u").put("r", row)
            })
        }
        return Batch(maxSeq, changes)
    }

    private fun rowJson(c: Cursor, skip: Set<String>): JSONObject {
        val o = JSONObject()
        for (i in 0 until c.columnCount) {
            val name = c.getColumnName(i)
            if (name in skip) continue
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

    /** Hubungkan HP ke server dengan kode pairing dari web admin. Seluruh data lama ikut diantrekan sekali. */
    suspend fun pair(serverInput: String, code: String, deviceName: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            val server = normalizeServer(serverInput)
            val response = post("$server/api/v1/pair", JSONObject().put("code", code.trim()).put("name", deviceName), null)
            connect(server, response)
        }
        kick()
    }

    /** Putuskan HP dari server. Data di HP tidak berubah; data di server tetap tersimpan. */
    suspend fun unpair() = lock.withLock {
        withContext(Dispatchers.IO) {
            retryJob?.cancel()
            database.withTransaction { SyncSchema.uninstall(database.openHelper.writableDatabase) }
            // Diputuskan dengan sengaja: jangan langsung mendaftar otomatis lagi.
            prefs.edit().remove(KEY_TOKEN).remove(KEY_LAST_OK).putBoolean(KEY_MANUAL_OFF, true).apply()
            status = SyncStatus(server = prefs.getString(KEY_SERVER, "") ?: "")
        }
    }

    fun refreshStatus() {
        val paired = prefs.getString(KEY_TOKEN, null) != null
        val pending = if (!paired) 0 else runCatching {
            database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM SyncOutbox").use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        status = status.copy(paired = paired, server = prefs.getString(KEY_SERVER, null) ?: DEFAULT_SERVER, pending = pending,
            lastSuccessAt = prefs.getLong(KEY_LAST_OK, 0), canEnroll = autoEnroll())
    }

    private class Unauthorized(message: String) : Exception(message)
    private class ServerError(message: String, val status: Int = 0) : Exception(message)

    private fun post(url: String, body: JSONObject, token: String?): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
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
        is Unauthorized -> "${error.message} Hubungkan ulang dengan kode baru."
        is ServerError -> error.message ?: "Server menolak kiriman."
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException ->
            "Tidak tersambung ke server. Data aman di HP dan akan dikirim otomatis."
        is javax.net.ssl.SSLException -> "Sambungan aman ke server gagal. Periksa alamat server."
        else -> error?.message ?: "Gagal mengirim."
    }

    companion object {
        const val DEFAULT_SERVER = "https://pos.ajt.my.id"
        private const val KEY_SERVER = "server"
        private const val KEY_TOKEN = "token"
        private const val KEY_LAST_OK = "terakhir-ok"
        private const val KEY_MANUAL_OFF = "diputus-manual"
        private val RETRY_STEPS = longArrayOf(5_000, 15_000, 30_000, 60_000, 120_000, 300_000)

        fun prefsFor(context: Context) = context.getSharedPreferences("server-pusat", Context.MODE_PRIVATE)

        /** Alamat server dan token HP ini, atau null bila belum terhubung. Dipakai juga untuk pembaruan aplikasi. */
        fun credentials(context: Context): Pair<String, String>? {
            val prefs = prefsFor(context)
            val token = prefs.getString(KEY_TOKEN, null) ?: return null
            val server = prefs.getString(KEY_SERVER, null) ?: return null
            return server to token
        }

        /** Dipanggil setiap database dibuka: pastikan trigger terpasang bila HP sudah terhubung. */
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
