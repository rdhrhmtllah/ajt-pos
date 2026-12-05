package id.ajtelektronik.pos

import android.database.Cursor
import androidx.room.withTransaction
import java.io.*
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The table order also defines the foreign-key insertion order for recovery. */
internal class OperationalBackup(private val db: StoreDatabase) {
    private val tables = listOf("Operator", "Product", "StockReceipt", "Sale", "SaleLine",
        "StockMovement", "AuditEvent", "Ticket", "RepairPart")
    private val magic = "AJTPOS02".toByteArray(Charsets.US_ASCII)
    private val maxBytes = 32 * 1024 * 1024

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray): Cipher {
        require(password.length >= 10) { "Gunakan sandi cadangan minimal 10 karakter." }
        val spec = PBEKeySpec(password.toCharArray(), salt, 210_000, 256)
        return try {
            val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                updateAAD(magic)
            }
        } finally { spec.clearPassword() }
    }

    suspend fun export(output: OutputStream, password: String) {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val encryption = cipher(Cipher.ENCRYPT_MODE, password, salt, iv)
        output.write(magic)
        output.write(salt)
        output.write(iv)
        DataOutputStream(BufferedOutputStream(CipherOutputStream(output, encryption))).use { out ->
            db.withTransaction {
                val sql = db.openHelper.writableDatabase
                for (table in tables) sql.query("SELECT * FROM `$table`").use { rows ->
                    out.writeUTF(table)
                    out.writeInt(rows.columnCount)
                    rows.columnNames.forEach(out::writeUTF)
                    while (rows.moveToNext()) {
                        out.writeBoolean(true)
                        for (i in 0 until rows.columnCount) {
                            val type = rows.getType(i)
                            out.writeByte(type)
                            when (type) {
                                Cursor.FIELD_TYPE_INTEGER -> out.writeLong(rows.getLong(i))
                                Cursor.FIELD_TYPE_STRING -> {
                                    val bytes = rows.getString(i).toByteArray()
                                    out.writeInt(bytes.size)
                                    out.write(bytes)
                                }
                                Cursor.FIELD_TYPE_NULL -> Unit
                                else -> error("Tipe kolom tidak dikenal.")
                            }
                        }
                        require(out.size() < maxBytes - 1024) { "Data melebihi batas cadangan 32 MiB." }
                    }
                    out.writeBoolean(false)
                }
            }
        }
    }

    suspend fun restore(input: InputStream, password: String, ownerPin: String) {
        val stream = DataInputStream(input)
        fun bytes(n: Int) = ByteArray(n).also(stream::readFully)
        require(bytes(magic.size).contentEquals(magic)) { "Format cadangan tidak dikenal." }
        val decrypt = cipher(Cipher.DECRYPT_MODE, password, bytes(16), bytes(12))
        val encrypted = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            require(encrypted.size() + n <= maxBytes) { "Berkas cadangan terlalu besar." }
            encrypted.write(buffer, 0, n)
        }
        val plain = try { decrypt.doFinal(encrypted.toByteArray()) }
            catch (_: java.security.GeneralSecurityException) { throw IllegalArgumentException("Sandi salah atau cadangan rusak.") }
        DataInputStream(ByteArrayInputStream(plain)).use { data ->
            db.withTransaction {
                val sql = db.openHelper.writableDatabase
                for (table in tables) {
                    require(sql.query("SELECT 1 FROM `$table` LIMIT 1").use { !it.moveToFirst() }) {
                        "Pemulihan hanya tersedia pada basis data kosong."
                    }
                    val columns = sql.query("SELECT * FROM `$table` LIMIT 0").use { it.columnNames.toList() }
                    require(data.readUTF() == table) { "Struktur cadangan berbeda." }
                    val count = data.readInt()
                    require(count in 1..columns.size) { "Jumlah kolom cadangan berbeda." }
                    val incoming = List(count) { data.readUTF() }
                    val expected = if (table == "Ticket" && count == columns.size - 1) columns - "paymentMethod" else columns
                    require(incoming.size == expected.size && incoming.toSet() == expected.toSet()) { "Kolom cadangan berbeda." }
                    val names = incoming.joinToString { "`$it`" }
                    val marks = incoming.joinToString { "?" }
                    sql.compileStatement("INSERT INTO `$table` ($names) VALUES ($marks)").use { insert ->
                        while (data.readBoolean()) {
                            for (i in 1..incoming.size) when (data.readUnsignedByte()) {
                                Cursor.FIELD_TYPE_INTEGER -> insert.bindLong(i, data.readLong())
                                Cursor.FIELD_TYPE_STRING -> {
                                    val n = data.readInt()
                                    require(n in 0..data.available()) { "Isi cadangan tidak lengkap." }
                                    insert.bindString(i, ByteArray(n).also(data::readFully).toString(Charsets.UTF_8))
                                }
                                Cursor.FIELD_TYPE_NULL -> insert.bindNull(i)
                                else -> throw IllegalArgumentException("Isi cadangan tidak valid.")
                            }
                            insert.executeInsert()
                        }
                    }
                }
                sql.execSQL("UPDATE Ticket SET paymentMethod='Tunai' WHERE stage='COLLECTED' AND paymentMethod IS NULL")
                require(data.read() == -1 && sql.query("PRAGMA foreign_key_check").use { !it.moveToFirst() }) {
                    "Relasi pada cadangan tidak valid."
                }
                require(sql.query("SELECT COUNT(*) FROM Operator").use { it.moveToFirst(); it.getLong(0) == 1L }) { "Jumlah pemilik cadangan tidak sesuai." }
                val owner = StoreRepository(db).authenticate(ownerPin)
                db.dao().insertAudit(AuditEvent(java.util.UUID.randomUUID().toString(), owner.id, owner.name,
                    owner.id, "Memulihkan cadangan operasional", System.currentTimeMillis()))
            }
        }
    }
}

