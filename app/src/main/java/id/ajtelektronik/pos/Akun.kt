package id.ajtelektronik.pos

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Akun di HP. Satu akun untuk web admin dan aplikasi kasir; peran dan kebijakan dikelola di web admin, server yang memutuskan.
 *
 * - Login online: nama + sandi ke server. HP menyimpan pemeriksa sandi lokal (PBKDF2, bukan sandinya) agar akun yang sama
 *   bisa login offline sampai [OFFLINE_DAYS] hari sejak login online terakhir, dengan hak akses terakhir.
 * - PIN 6 angka per orang per HP untuk berganti petugas cepat dan untuk menyetujui tindakan di luar izin petugas lain.
 */
internal data class Account(
    val username: String,
    val name: String,
    val roleName: String,
    val permissions: Set<String>,
    val maxDiscountPct: Long?,
    val voidSameDay: Boolean,
    val voidOwnOnly: Boolean,
) {
    fun can(permission: String) = permission in permissions

    fun toJson(): JSONObject = JSONObject().put("username", username).put("name", name).put("roleName", roleName)
        .put("izin", JSONArray(permissions.toList())).put("diskonMaksPersen", maxDiscountPct ?: JSONObject.NULL)
        .put("batalHariSama", voidSameDay).put("batalMilikSendiri", voidOwnOnly)

    companion object {
        /** Dari jawaban server (`akun`) atau simpanan lokal. */
        fun fromJson(o: JSONObject): Account {
            val perms = o.optJSONArray("izin") ?: JSONArray()
            val policy = o.optJSONObject("kebijakan") ?: o
            return Account(
                username = o.getString("username"),
                name = o.optString("name").ifBlank { o.getString("username") },
                roleName = o.optString("roleName"),
                permissions = (0 until perms.length()).map { perms.getString(it) }.toSet(),
                maxDiscountPct = if (policy.has("diskonMaksPersen") && !policy.isNull("diskonMaksPersen")) policy.optLong("diskonMaksPersen") else null,
                voidSameDay = policy.optBoolean("batalHariSama"),
                voidOwnOnly = policy.optBoolean("batalMilikSendiri"),
            )
        }
    }
}

/** Izin yang dipakai aplikasi (sama dengan server, lihat admin-server/src/akses.rs). */
internal object Perm {
    const val SELL = "jual"
    const val DISCOUNT = "diskon"
    const val VOID = "batal_nota"
    const val RETURN = "retur"
    const val CASH = "kas"
    const val STOCK_IN = "stok_masuk"
    const val STOCK_FIX = "stok_koreksi"
    const val PRODUCTS = "barang_kelola"
    const val SERVICE_IN = "servis_terima"
    const val SERVICE_WORK = "servis_kelola"
    const val SERVICE_OUT = "servis_ambil"
    const val HISTORY = "riwayat_lihat"
    const val REPORTS = "laporan_lihat"
    const val ADMIN = "admin_kelola"

    fun label(p: String) = when (p) {
        SELL -> "jualan"
        DISCOUNT -> "memberi diskon"
        VOID -> "membatalkan nota"
        RETURN -> "melakukan retur"
        CASH -> "mencatat kas"
        STOCK_IN -> "mencatat stok masuk"
        STOCK_FIX -> "koreksi stok"
        PRODUCTS -> "mengubah barang dan harga"
        SERVICE_IN -> "menerima servis"
        SERVICE_WORK -> "mengerjakan servis"
        SERVICE_OUT -> "menyerahkan servis"
        HISTORY -> "melihat riwayat"
        REPORTS -> "melihat laporan"
        else -> p
    }
}

internal class AccountStore(context: Context, name: String = "akun") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Akun yang sedang memakai HP, atau null (layar login). */
    var current: Account? = prefs.getString(KEY_CURRENT, null)?.let { u -> known(u)?.account }
        private set

    /** Token sesi server untuk akun saat ini (untuk memperbarui hak akses). */
    val session: String? get() = current?.let { prefs.getString("sesi:${it.username.lowercase()}", null) }

    class Known(val account: Account, val lastOnline: Long, val hasPin: Boolean)

    fun known(username: String): Known? {
        val raw = prefs.getString("kenal:${username.lowercase()}", null) ?: return null
        val o = JSONObject(raw)
        return Known(Account.fromJson(o.getJSONObject("akun")), o.optLong("online"), o.has("pinHash"))
    }

    /** Akun yang pernah login di HP ini, terbaru dulu. */
    fun knownAccounts(): List<Known> = prefs.all.keys.filter { it.startsWith("kenal:") }.mapNotNull { known(it.removePrefix("kenal:")) }
        .sortedByDescending { it.lastOnline }

    /** Simpan hasil login online: akun, sesi, dan pemeriksa sandi untuk login offline. */
    fun saveOnline(account: Account, session: String, password: String) {
        val key = account.username.lowercase()
        val old = prefs.getString("kenal:$key", null)?.let(::JSONObject) ?: JSONObject()
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        old.put("akun", account.toJson()).put("online", System.currentTimeMillis())
            .put("sandiSalt", enc(salt)).put("sandiHash", enc(hash(password, salt, PASSWORD_ROUNDS)))
        prefs.edit().putString("kenal:$key", old.toString()).putString("sesi:$key", session).putString(KEY_CURRENT, account.username).apply()
        current = account
    }

    /** Hak akses terbaru dari server (tanpa mengubah pemeriksa sandi). */
    fun updateAccount(account: Account) {
        val key = account.username.lowercase()
        val o = prefs.getString("kenal:$key", null)?.let(::JSONObject) ?: return
        o.put("akun", account.toJson()).put("online", System.currentTimeMillis())
        prefs.edit().putString("kenal:$key", o.toString()).apply()
        if (current?.username.equals(account.username, true)) current = account
    }

    /** Login tanpa internet: akun pernah login online di HP ini dalam [OFFLINE_DAYS] hari terakhir. */
    fun loginOffline(username: String, password: String): Account {
        val key = username.trim().lowercase()
        checkWait(key)
        val o = prefs.getString("kenal:$key", null)?.let(::JSONObject)
            ?: throw IllegalArgumentException("Tidak tersambung ke server. Akun ini belum pernah login di HP ini, jadi perlu internet untuk login pertama.")
        val age = System.currentTimeMillis() - o.optLong("online")
        require(age <= OFFLINE_DAYS * DAY_MS) { "Tidak tersambung ke server, dan login offline akun ini sudah lewat $OFFLINE_DAYS hari. Sambungkan internet untuk login." }
        val ok = MessageDigest.isEqual(dec(o.getString("sandiHash")), hash(password, dec(o.getString("sandiSalt")), PASSWORD_ROUNDS))
        if (!ok) {
            fail(key)
            throw IllegalArgumentException("Nama pengguna atau sandi salah.")
        }
        clearFail(key)
        val account = Account.fromJson(o.getJSONObject("akun"))
        prefs.edit().putString(KEY_CURRENT, account.username).apply()
        current = account
        return account
    }

    fun setPin(username: String, pin: String) {
        require(pin.length == 6 && pin.all { it in '0'..'9' }) { "PIN terdiri dari 6 angka." }
        require(pin.toSet().size > 1 && pin !in setOf("123456", "654321")) { "PIN terlalu mudah ditebak. Pilih angka lain." }
        val key = username.lowercase()
        val o = prefs.getString("kenal:$key", null)?.let(::JSONObject) ?: throw IllegalArgumentException("Login dengan sandi dahulu.")
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        o.put("pinSalt", enc(salt)).put("pinHash", enc(hash(pin, salt, PIN_ROUNDS)))
        prefs.edit().putString("kenal:$key", o.toString()).apply()
    }

    private fun pinMatches(o: JSONObject, pin: String) = o.has("pinHash") &&
        MessageDigest.isEqual(dec(o.getString("pinHash")), hash(pin, dec(o.getString("pinSalt")), PIN_ROUNDS))

    /** Ganti petugas dengan PIN (akun yang pernah login di HP ini dan masih dalam batas login offline). */
    fun loginPin(username: String, pin: String): Account {
        val key = username.lowercase()
        checkWait(key)
        val o = prefs.getString("kenal:$key", null)?.let(::JSONObject) ?: throw IllegalArgumentException("Akun belum pernah login di HP ini.")
        require(o.has("pinHash")) { "Akun ini belum membuat PIN. Login dengan sandi." }
        require(System.currentTimeMillis() - o.optLong("online") <= OFFLINE_DAYS * DAY_MS) { "Sudah lebih dari $OFFLINE_DAYS hari sejak login online. Login dengan sandi." }
        if (!pinMatches(o, pin)) {
            fail(key)
            throw IllegalArgumentException("PIN salah.")
        }
        clearFail(key)
        val account = Account.fromJson(o.getJSONObject("akun"))
        prefs.edit().putString(KEY_CURRENT, account.username).apply()
        current = account
        return account
    }

    /**
     * Persetujuan atasan: cari akun lain di HP ini yang punya [permission] dan PIN-nya cocok. Mengembalikan akun penyetuju.
     */
    fun approve(permission: String, pin: String): Account {
        require(pin.length == 6) { "Masukkan PIN 6 angka milik atasan." }
        checkWait("setuju")
        val match = knownAccounts().firstOrNull { k ->
            k.account.can(permission) && System.currentTimeMillis() - k.lastOnline <= OFFLINE_DAYS * DAY_MS &&
                prefs.getString("kenal:${k.account.username.lowercase()}", null)?.let { pinMatches(JSONObject(it), pin) } == true
        }
        if (match == null) {
            fail("setuju")
            throw IllegalArgumentException("PIN tidak cocok dengan akun yang boleh ${Perm.label(permission)} di HP ini.")
        }
        clearFail("setuju")
        return match.account
    }

    /** Kunci layar (ganti petugas): akun tetap dikenal HP. */
    fun lock() {
        prefs.edit().remove(KEY_CURRENT).apply()
        current = null
    }

    /** Keluar penuh: sesi dihapus, akun harus login dengan sandi lagi. */
    fun logout(username: String) {
        val key = username.lowercase()
        prefs.edit().remove("sesi:$key").remove("kenal:$key").remove(KEY_CURRENT).apply()
        if (current?.username.equals(username, true)) current = null
    }

    // ---- batas percobaan: 5 kali salah lalu tunggu 1 menit (bertambah) ----

    private fun checkWait(key: String) {
        val until = prefs.getLong("tunggu:$key", 0)
        val left = until - System.currentTimeMillis()
        require(left <= 0) { "Terlalu banyak percobaan. Tunggu ${(left + 999) / 1000} detik." }
    }

    private fun fail(key: String) {
        val n = prefs.getInt("gagal:$key", 0) + 1
        val edit = prefs.edit().putInt("gagal:$key", n)
        if (n % 5 == 0) edit.putLong("tunggu:$key", System.currentTimeMillis() + 60_000L * (n / 5))
        edit.apply()
    }

    private fun clearFail(key: String) {
        prefs.edit().remove("gagal:$key").remove("tunggu:$key").apply()
    }

    private fun hash(secret: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(secret.toCharArray(), salt, rounds, 256)).encoded

    private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun dec(s: String) = Base64.decode(s, Base64.NO_WRAP)

    companion object {
        const val OFFLINE_DAYS = 7L
        private const val DAY_MS = 86_400_000L
        private const val KEY_CURRENT = "sekarang"
        private const val PASSWORD_ROUNDS = 60_000
        private const val PIN_ROUNDS = 120_000
    }
}

/**
 * Izin tindakan di HP. Server tetap memutuskan; ini agar petugas langsung tahu bila perlu persetujuan atasan.
 * Mengembalikan null bila akun saat ini berizin, nama akun atasan bila disetujui dengan PIN atasan, atau melempar bila tidak.
 */
interface Authority {
    fun authorize(permission: String, pin: String): String?
    /** Selalu minta persetujuan atasan dengan PIN (mis. di luar kebijakan akun yang bertugas). */
    fun approve(permission: String, pin: String): String?
    /** Diskon: perlu izin diskon dan tidak melebihi batas persen peran; bila tidak, perlu PIN atasan yang batasnya cukup. */
    fun discount(discount: Long, subtotal: Long, pin: String): String?

    /** Tanpa pembatasan (unit test, aplikasi tanpa server). */
    object Open : Authority {
        override fun authorize(permission: String, pin: String): String? = null
        override fun approve(permission: String, pin: String): String? = null
        override fun discount(discount: Long, subtotal: Long, pin: String): String? = null
    }
}

internal class AccountAuthority(private val accounts: AccountStore) : Authority {
    override fun authorize(permission: String, pin: String): String? {
        val me = requireNotNull(accounts.current) { "Masuk terlebih dahulu." }
        if (me.can(permission)) return null
        require(pin.isNotBlank()) { "Akun ${me.name} tidak boleh ${Perm.label(permission)}. Minta atasan memasukkan PIN-nya." }
        return accounts.approve(permission, pin).username
    }

    override fun approve(permission: String, pin: String): String = accounts.approve(permission, pin).username

    override fun discount(discount: Long, subtotal: Long, pin: String): String? {
        if (discount <= 0) return null
        val me = requireNotNull(accounts.current) { "Masuk terlebih dahulu." }
        fun within(a: Account) = a.can(Perm.DISCOUNT) && (a.maxDiscountPct == null || discount * 100 <= a.maxDiscountPct * subtotal)
        if (within(me)) return null
        require(pin.isNotBlank()) {
            if (me.can(Perm.DISCOUNT)) "Diskon melebihi batas ${me.maxDiscountPct}% untuk akun ${me.name}. Minta atasan memasukkan PIN-nya."
            else "Akun ${me.name} tidak boleh memberi diskon. Minta atasan memasukkan PIN-nya."
        }
        val approver = accounts.approve(Perm.DISCOUNT, pin)
        require(within(approver)) { "Diskon melebihi batas ${approver.maxDiscountPct}% untuk ${approver.name}." }
        return approver.username
    }
}
