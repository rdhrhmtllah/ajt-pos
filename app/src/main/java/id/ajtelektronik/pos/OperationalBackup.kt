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
internal class OperationalBackup(private val db: StoreDatabase, private val store: StoreRepository = StoreRepository(db)) {
    private class BackupPinMismatch : RuntimeException()
    private val tables = listOf("Operator", "Product", "StockReceipt", "Sale", "SaleLine",
        "StockMovement", "AuditEvent", "Ticket", "RepairPart", "Category", "UnitDef", "ReceiptSettings", "CashEntry", "CashCount", "SaleReturn")
    /** Tabel kas baru ada sejak skema 9. */
    private val cashTables = setOf("CashEntry", "CashCount", "SaleReturn")
    /** Tabel master yang baru ada sejak skema 6; cadangan lama tidak memuatnya dan diisi ulang dari data barang. */
    private val masterTables = setOf("Category", "UnitDef")
    private val magic = "AJTPOS02".toByteArray(Charsets.US_ASCII)
    private val currentMagic = "AJTPOS03".toByteArray(Charsets.US_ASCII)
    private val legacyMaxBytes = 32 * 1024 * 1024

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        require(password.length >= 10) { "Gunakan sandi cadangan minimal 10 karakter." }
        val spec = PBEKeySpec(password.toCharArray(), salt, 210_000, 256)
        return try {
            val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(key, "AES")
        } finally { spec.clearPassword() }
    }

    suspend fun export(output: OutputStream, password: String) {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val prefix = ByteArray(4).also(random::nextBytes)
        val secret = key(password, salt)
        output.write(currentMagic)
        output.write(salt)
        output.write(prefix)
        DataOutputStream(BufferedOutputStream(BackupFrames.encrypt(output, secret, prefix))).use { out ->
            out.writeInt(10)
            out.writeUTF("0.7.0")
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
                    }
                    out.writeBoolean(false)
                }
            }
        }
    }

    suspend fun restore(input: InputStream, password: String, ownerPin: String) {
        val stream = DataInputStream(input)
        fun bytes(n: Int) = ByteArray(n).also(stream::readFully)
        val format = bytes(magic.size)
        require(format.contentEquals(magic) || format.contentEquals(currentMagic)) { "Format cadangan tidak dikenal." }
        val secret = key(password, bytes(16))
        val framed = format.contentEquals(currentMagic)
        val plaintext = if (framed) BackupFrames.decrypt(stream, secret, bytes(4)) else {
            val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes(12)))
                updateAAD(magic)
            }
            legacyPlaintext(stream, decrypt)
        }
        try {
            DataInputStream(BufferedInputStream(plaintext)).use { data ->
                var schema = 4
                if (framed) {
                    schema = data.readInt()
                    require(schema in 3..10) { "Versi skema cadangan belum didukung." }
                    data.readUTF()
                }
                val incoming = tables.filter {
                    (it !in masterTables || schema >= 6) && (it != "ReceiptSettings" || schema >= 7) && (it !in cashTables || schema >= 9)
                }
                importTables(data, ownerPin, incoming)
            }
        } catch (denied: BackupPinMismatch) {
            store.recordFailedPin()
            throw IllegalArgumentException("PIN atau kode pemulihan pemilik cadangan salah.")
        } catch (failure: IOException) {
            throw IllegalArgumentException("Cadangan terpotong, rusak, atau sandinya salah.", failure)
        }
    }

    private fun legacyPlaintext(stream: InputStream, decrypt: Cipher): InputStream {
        val encrypted = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            require(encrypted.size() + n <= legacyMaxBytes) { "Berkas cadangan terlalu besar." }
            encrypted.write(buffer, 0, n)
        }
        val plain = try { decrypt.doFinal(encrypted.toByteArray()) }
            catch (_: java.security.GeneralSecurityException) { throw IllegalArgumentException("Sandi salah atau cadangan rusak.") }
        return plain.inputStream()
    }

    private suspend fun importTables(data: DataInputStream, ownerPin: String, incomingTables: List<String>) {
            db.withTransaction {
                val sql = db.openHelper.writableDatabase
                for (table in tables) require(sql.query("SELECT 1 FROM `$table` LIMIT 1").use { !it.moveToFirst() }) {
                    "Pemulihan hanya tersedia pada basis data kosong."
                }
                for (table in incomingTables) {
                    require(sql.query("SELECT 1 FROM `$table` LIMIT 1").use { !it.moveToFirst() }) {
                        "Pemulihan hanya tersedia pada basis data kosong."
                    }
                    val columns = sql.query("SELECT * FROM `$table` LIMIT 0").use { it.columnNames.toList() }
                    require(data.readUTF() == table) { "Struktur cadangan berbeda." }
                    val count = data.readInt()
                    require(count in 1..columns.size) { "Jumlah kolom cadangan berbeda." }
                    val incoming = List(count) { data.readUTF() }
                    val additions = when (table) {
                        "Ticket" -> listOf("paymentMethod", "stageChangedAt", "number", "tempNumber", "tempPrinted", "warrantyOf")
                        "Sale" -> listOf("voidedAt", "voidReason", "voidedBy", "number", "tempNumber", "tempPrinted")
                        "Operator" -> listOf("recoverySalt", "recoveryHash")
                        "RepairPart" -> listOf("unitCost")
                        "StockReceipt" -> listOf("priorCost", "reversalReason")
                        "ReceiptSettings" -> listOf("openHours", "serviceWarranty", "returnDays", "receiptStyle", "website")
                        else -> emptyList()
                    }
                    val required = columns - additions.toSet()
                    require(incoming.toSet().size == incoming.size && incoming.all { it in columns } && required.all { it in incoming }) {
                        "Kolom cadangan berbeda."
                    }
                    val names = incoming.joinToString { "`$it`" }
                    val marks = incoming.joinToString { "?" }
                    sql.compileStatement("INSERT INTO `$table` ($names) VALUES ($marks)").use { insert ->
                        while (data.readBoolean()) {
                            for (i in 1..incoming.size) when (data.readUnsignedByte()) {
                                Cursor.FIELD_TYPE_INTEGER -> insert.bindLong(i, data.readLong())
                                Cursor.FIELD_TYPE_STRING -> {
                                    val n = data.readInt()
                                    require(n in 0..(16 * 1024 * 1024)) { "Isi cadangan tidak lengkap." }
                                    insert.bindString(i, ByteArray(n).also(data::readFully).toString(Charsets.UTF_8))
                                }
                                Cursor.FIELD_TYPE_NULL -> insert.bindNull(i)
                                else -> throw IllegalArgumentException("Isi cadangan tidak valid.")
                            }
                            insert.executeInsert()
                        }
                    }
                }
                backfillMasters(sql)
                sql.execSQL("UPDATE Ticket SET paymentMethod='Tunai' WHERE stage='COLLECTED' AND paymentMethod IS NULL")
                sql.execSQL("UPDATE Ticket SET stageChangedAt = COALESCE(pickedAt, createdAt) WHERE stageChangedAt IS NULL")
                require(data.read() == -1 && sql.query("PRAGMA foreign_key_check").use { !it.moveToFirst() }) {
                    "Relasi pada cadangan tidak valid."
                }
                require(sql.query("SELECT COUNT(*) FROM Operator").use { it.moveToFirst(); it.getLong(0) == 1L }) { "Jumlah pemilik cadangan tidak sesuai." }
                val owner = requireNotNull(db.dao().operator())
                store.checkPinDelay()
                if (!store.matches(owner, ownerPin) && !store.matchesRecovery(owner, ownerPin)) throw BackupPinMismatch()
                db.dao().attempts(PinAttempts())
                db.dao().insertAudit(AuditEvent(java.util.UUID.randomUUID().toString(), owner.id, owner.name,
                    owner.id, "Memulihkan cadangan operasional", System.currentTimeMillis()))
            }
    }
}

