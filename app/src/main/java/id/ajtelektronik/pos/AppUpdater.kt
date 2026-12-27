package id.ajtelektronik.pos

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** APK terbaru yang diterbitkan di server pusat (terbitkan-apk.sh). */
internal data class UpdateInfo(val versionCode: Long, val versionName: String, val size: Long, val sha256: String, val notes: String) {
    companion object {
        fun parse(json: JSONObject): UpdateInfo {
            val info = UpdateInfo(
                versionCode = json.getLong("versionCode"),
                versionName = json.getString("versionName"),
                size = json.getLong("size"),
                sha256 = json.getString("sha256").lowercase(),
                notes = json.optString("notes"),
            )
            require(info.versionCode > 0 && info.size > 0 && info.sha256.matches(Regex("[0-9a-f]{64}"))) { "Data pembaruan dari server tidak valid." }
            return info
        }
    }
}

internal sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data object Checking : UpdatePhase
    data object NotPaired : UpdatePhase
    data class UpToDate(val checkedAt: Long) : UpdatePhase
    data class Available(val info: UpdateInfo, val message: String? = null) : UpdatePhase
    data class Downloading(val info: UpdateInfo, val done: Long) : UpdatePhase
    /** APK sudah terunduh dan cocok, tinggal izin "Instal aplikasi tidak dikenal" untuk AJT POS. */
    data class NeedsPermission(val info: UpdateInfo) : UpdatePhase
    data class Installing(val info: UpdateInfo) : UpdatePhase
    data class Failed(val message: String, val info: UpdateInfo? = null) : UpdatePhase
}

/**
 * Pembaruan dari dalam aplikasi: cek versi di server pusat, unduh APK, cocokkan ukuran dan SHA-256,
 * lalu pasang lewat PackageInstaller. Android sendiri memastikan APK ditandatangani kunci yang sama,
 * dan pembaruan tidak menghapus data. Pengguna tetap mengetuk "Perbarui" di dialog Android.
 */
internal object AppUpdater {
    var phase by mutableStateOf<UpdatePhase>(UpdatePhase.Idle)
        private set

    private val lock = Mutex()

    fun installedVersionCode(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0)

    /** Cek server. [quiet]: pengecekan otomatis; tidak menimpa proses yang sedang berjalan dan tidak menampilkan galat jaringan. */
    suspend fun check(context: Context, quiet: Boolean = false): UpdateInfo? {
        val busy = phase.let { it is UpdatePhase.Downloading || it is UpdatePhase.Installing || it is UpdatePhase.NeedsPermission }
        if (busy) return null
        val app = context.applicationContext
        val credentials = ServerSync.credentials(app) ?: run { phase = UpdatePhase.NotPaired; return null }
        if (!quiet) phase = UpdatePhase.Checking
        val result = withContext(Dispatchers.IO) { runCatching { fetchLatest(credentials) } }
        if (phase.let { it is UpdatePhase.Downloading || it is UpdatePhase.Installing }) return null
        val info = result.getOrElse { error ->
            if (!quiet || phase is UpdatePhase.Checking) phase = UpdatePhase.Failed(describe(error))
            return null
        }
        val newer = info?.takeIf { it.versionCode > installedVersionCode(app) }
        phase = if (newer != null) UpdatePhase.Available(newer) else UpdatePhase.UpToDate(System.currentTimeMillis())
        return newer
    }

    /** Pemeriksaan saat aplikasi dibuka melewati batas waktu: jangan biarkan Setelan menampilkan "Memeriksa…" terus. */
    fun stopChecking() {
        if (phase == UpdatePhase.Checking) phase = UpdatePhase.Idle
    }

    /** Unduh, periksa, lalu pasang. Bila izin pemasangan belum ada, buka layar izin Android dan tunggu [resume]. */
    suspend fun update(context: Context, info: UpdateInfo) = lock.withLock {
        val app = context.applicationContext
        val credentials = ServerSync.credentials(app) ?: run { phase = UpdatePhase.NotPaired; return@withLock }
        phase = UpdatePhase.Downloading(info, 0)
        val file = withContext(Dispatchers.IO) { runCatching { download(app, credentials, info) } }.getOrElse { error ->
            phase = UpdatePhase.Failed(describe(error), info)
            return@withLock
        }
        if (!app.packageManager.canRequestPackageInstalls()) {
            phase = UpdatePhase.NeedsPermission(info)
            openPermission(context)
            return@withLock
        }
        install(app, info, file)
    }

    /** Dipanggil saat layar Setelan tampil lagi: lanjutkan pemasangan setelah izin diberikan. */
    suspend fun resume(context: Context) = lock.withLock {
        val p = phase as? UpdatePhase.NeedsPermission ?: return@withLock
        val app = context.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) return@withLock
        val file = apkFile(app, p.info)
        if (!file.exists() || file.length() != p.info.size) {
            phase = UpdatePhase.Available(p.info, "Berkas unduhan hilang. Unduh lagi.")
            return@withLock
        }
        install(app, p.info, file)
    }

    fun openPermission(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    private fun apkFile(context: Context, info: UpdateInfo) = File(File(context.cacheDir, "pembaruan"), "ajt-pos-${info.versionCode}.apk")

    private fun fetchLatest(credentials: Pair<String, String>): UpdateInfo? {
        val (server, token) = credentials
        val conn = open("$server/api/v1/aplikasi/terbaru", token)
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            return when (code) {
                in 200..299 -> UpdateInfo.parse(JSONObject(text))
                404 -> null
                401 -> throw UpdateError("HP ini belum terhubung ke server pusat atau aksesnya dicabut. Hubungkan ulang di Setelan > Server pusat.")
                else -> throw UpdateError(runCatching { JSONObject(text).optString("error") }.getOrNull()?.ifBlank { null } ?: "Server menjawab $code.")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun download(context: Context, credentials: Pair<String, String>, info: UpdateInfo): File {
        val dir = File(context.cacheDir, "pembaruan").apply { mkdirs() }
        val target = apkFile(context, info)
        dir.listFiles()?.filter { it != target }?.forEach { it.delete() }
        if (target.exists() && target.length() == info.size && sha256(target) == info.sha256) return target
        val part = File(dir, target.name + ".part")
        val conn = open("${credentials.first}/api/v1/aplikasi/unduh", credentials.second)
        try {
            conn.readTimeout = 60_000
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw UpdateError(runCatching { JSONObject(text).optString("error") }.getOrNull()?.ifBlank { null } ?: "Server menjawab $code.")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var shown = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > info.size) throw UpdateError("Unduhan lebih besar dari seharusnya. Coba lagi.")
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        if (done - shown >= 256 * 1024) {
                            shown = done
                            phase = UpdatePhase.Downloading(info, done)
                        }
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (done != info.size || sha != info.sha256) {
                part.delete()
                throw UpdateError("Unduhan tidak utuh. Coba lagi di jaringan yang stabil.")
            }
            if (!part.renameTo(target)) throw UpdateError("Gagal menyimpan unduhan di HP.")
            return target
        } finally {
            conn.disconnect()
            part.delete()
        }
    }

    private fun install(context: Context, info: UpdateInfo, file: File) {
        phase = UpdatePhase.Installing(info)
        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(file.length())
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("ajt-pos.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
            }
        }.onFailure { phase = UpdatePhase.Failed("Android menolak memulai pemasangan: ${it.message ?: it.javaClass.simpleName}", info) }
    }

    /** Hasil dari PackageInstaller (lewat [UpdateReceiver]). */
    internal fun onInstallResult(context: Context, status: Int, message: String?, confirm: Intent?) {
        val info = (phase as? UpdatePhase.Installing)?.info
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> confirm?.let {
                runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { phase = UpdatePhase.Failed("Dialog pemasangan tidak bisa dibuka. Buka AJT POS lalu coba lagi.", info) }
            }
            PackageInstaller.STATUS_SUCCESS -> phase = UpdatePhase.UpToDate(System.currentTimeMillis())
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                phase = info?.let { UpdatePhase.Available(it, "Pemasangan dibatalkan. Data tidak berubah.") } ?: UpdatePhase.Idle
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                phase = UpdatePhase.Failed("Android menolak APK ini karena tanda tangannya beda dengan aplikasi yang terpasang. Data tidak berubah; minta APK dari build yang sama.", info)
            PackageInstaller.STATUS_FAILURE_STORAGE -> phase = UpdatePhase.Failed("Ruang HP tidak cukup untuk memasang pembaruan.", info)
            else -> phase = UpdatePhase.Failed("Pemasangan gagal${message?.let { ": $it" } ?: "."} Data tidak berubah.", info)
        }
    }

    private fun open(url: String, token: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("Authorization", "Bearer $token")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class UpdateError(message: String) : Exception(message)

    private fun describe(error: Throwable): String = when (error) {
        is UpdateError -> error.message.orEmpty()
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException ->
            "Tidak tersambung ke server pusat. Periksa internet, lalu coba lagi."
        is javax.net.ssl.SSLException -> "Sambungan aman ke server gagal."
        is org.json.JSONException, is IllegalArgumentException -> "Data pembaruan dari server tidak valid."
        else -> error.message ?: "Gagal memeriksa pembaruan."
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
        AppUpdater.onInstallResult(context, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), confirm)
    }

    companion object {
        const val ACTION = "id.ajtelektronik.pos.HASIL_PEMBARUAN"
    }
}
