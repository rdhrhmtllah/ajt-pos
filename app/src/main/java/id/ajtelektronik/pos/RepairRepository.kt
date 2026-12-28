package id.ajtelektronik.pos

import java.util.UUID

sealed interface RepairAction {
    data object Start : RepairAction
    data class Assign(val name: String) : RepairAction
    data class Reserve(val product: String, val count: String) : RepairAction
    data class Quote(val amount: String) : RepairAction
    data class Approve(val amount: String) : RepairAction
    data class Cancel(val consumed: Map<String, String>) : RepairAction
    data class Reprice(val amount: String, val reason: String = "") : RepairAction
    data class Ready(val amount: String, val reason: String = "") : RepairAction
    /** [cash] = uang tunai yang diterima untuk sisa setelah DP; diabaikan untuk QRIS dan transfer. */
    data class Collect(val cash: String, val method: String = CASH_METHOD) : RepairAction
    data class Abandon(val reason: String, val consumed: Map<String, String>) : RepairAction
}

class RepairRepository(private val db: StoreDatabase, private val store: StoreRepository) {
    private val dao = db.repairs()
    fun tickets(query: String, stage: Stage?, limit: Int) = dao.tickets(query.trim(), stage?.name.orEmpty(), limit)
    val stageCounts = dao.stageCounts()
    val ready = dao.ready()
    fun oldest(stage: Stage, limit: Int) = dao.oldest(stage.name, limit)
    fun observeTicket(id: String) = dao.observeTicket(id)
    fun parts(id: String) = dao.parts(id)
    suspend fun ticket(id: String) = dao.ticket(id)

    suspend fun create(id: String, name: String, phone: String, address: String, device: String,
                       complaint: String, operator: Staff, deposit: Long = 0, depositMethod: String = CASH_METHOD, warrantyOf: String? = null) {
        require(listOf(name, phone, address, device, complaint).all { it.isNotBlank() }) { "Lengkapi data pelanggan dan barang." }
        val approver = store.authority.authorize(Perm.SERVICE_IN, "")
        db.event("servis", operator.id, approver) {
            dao.ticket(id)?.let { existing ->
                require(listOf(existing.customer, existing.phone, existing.address, existing.device, existing.complaint) ==
                    listOf(name, phone, address, device, complaint).map(String::trim)) { "Nomor servis sudah digunakan." }
                return@event
            }
            val created = System.currentTimeMillis()
            val ticket = Ticket(id, name.trim(), phone.trim(), address.trim(), device.trim(), complaint.trim(), created, stageChangedAt = created,
                tempNumber = store.tempNumber(), warrantyOf = warrantyOf)
            dao.insert(ticket)
            log(operator, id, "Menerima ${ticket.device} dari ${ticket.customer}")
            if (warrantyOf != null) log(operator, id, "Klaim garansi dari servis ${dao.ticket(warrantyOf)?.displayNumber ?: warrantyOf}")
            if (deposit > 0) db.addCash(CashKind.DOWN_PAYMENT, deposit, depositMethod, id, "", UUID.randomUUID().toString(), operator)
        }
    }

    suspend fun apply(expected: Ticket, action: RepairAction, pin: String, operator: Staff) {
        val quotedPrice = when (action) {
            is RepairAction.Ready -> rupiah(action.amount)
            is RepairAction.Reprice -> rupiah(action.amount)
            else -> null
        }
        val observed = requireNotNull(dao.ticket(expected.id)) { "Tiket tidak ditemukan." }
        // Harga final pertama (belum ada nominal disetujui) tidak butuh PIN. PIN hanya bila menyimpang dari yang disetujui pelanggan.
        val needsApproval = action is RepairAction.Ready && observed.approved != null && quotedPrice != observed.approved
        if (action is RepairAction.Abandon) require(action.reason.isNotBlank()) { "Isi alasan penutupan tiket." }
        // Izin mengikuti peran akun (diatur di web admin); di luar izin perlu PIN atasan yang berizin.
        val approver = store.authority.authorize(if (action is RepairAction.Collect) Perm.SERVICE_OUT else Perm.SERVICE_WORK, pin)
        if (needsApproval || action is RepairAction.Reprice) {
            val reason = if (action is RepairAction.Ready) action.reason else (action as RepairAction.Reprice).reason
            require(reason.isNotBlank()) { "Isi alasan penetapan harga." }
        }
        db.event("servis", operator.id, approver) {
            val t = requireNotNull(dao.ticket(expected.id)) { "Tiket tidak ditemukan." }
            val stage = Stage.valueOf(t.stage)
            if (action is RepairAction.Collect && stage == Stage.COLLECTED) {
                require((t.paymentMethod ?: CASH_METHOD) == action.method && (action.method != CASH_METHOD || t.cash == rupiah(action.cash))) { "Pengambilan sudah tercatat dengan nominal tunai berbeda." }
                return@event
            }
            require(t.revision == expected.revision && t.revision == observed.revision) { "Tiket sudah berubah. Periksa ulang." }
            fun allow(vararg allowed: Stage) = require(stage in allowed) { "Tahap tiket tidak sesuai." }
            val next = when (action) {
                RepairAction.Start -> {
                    allow(Stage.RECEIVED)
                    t.copy(stage = Stage.WORKING.name)
                }
                is RepairAction.Assign -> {
                    allow(Stage.RECEIVED, Stage.WORKING, Stage.WAITING)
                    log(operator, t.id, "Penanggung jawab: ${action.name.trim().ifBlank { "belum ditentukan" }}")
                    t.copy(technician = action.name.trim())
                }
                is RepairAction.Reserve -> {
                    allow(Stage.WORKING, Stage.READY)
                    require(!t.cancelled) { "Disposisi pembatalan sudah disimpan." }
                    val item = requireNotNull(db.dao().item(action.product)) { "Barang tidak ditemukan." }
                    val qty = quantity(action.count, item.unitOfSale, allowZero = true)
                    val old = dao.partList(t.id).find { it.productId == item.id }?.quantity ?: 0L
                    require(qty - old <= item.available) { "Stok tersedia tidak cukup." }
                    if (qty == 0L) dao.remove(t.id, item.id) else dao.put(RepairPart(t.id, item.id, qty, null))
                    log(operator, t.id, "Reservasi ${item.name}: ${quantityLabel(old)} → ${quantityLabel(qty)} ${item.unitOfSale.label}")
                    t
                }
                is RepairAction.Quote -> {
                    allow(Stage.WORKING)
                    t.copy(stage = Stage.WAITING.name, estimate = rupiah(action.amount), approved = null)
                }
                is RepairAction.Approve -> {
                    allow(Stage.WAITING)
                    t.copy(stage = Stage.WORKING.name, approved = rupiah(action.amount))
                }
                is RepairAction.Ready -> {
                    allow(Stage.WORKING)
                    if (needsApproval) log(operator, t.id, "Otorisasi harga final · disetujui ${t.approved?.let(::moneyLabel) ?: "belum ada"} · ${action.reason}")
                    t.copy(stage = Stage.READY.name, price = quotedPrice)
                }
                is RepairAction.Reprice -> {
                    allow(Stage.READY)
                    require(!t.cancelled) { "Servis batal selalu gratis." }
                    val price = rupiah(action.amount)
                    log(operator, t.id, "Harga final diubah (${action.reason.trim()}): ${moneyLabel(requireNotNull(t.price))} → ${moneyLabel(price)}")
                    t.copy(price = price)
                }
                is RepairAction.Cancel -> {
                    allow(Stage.RECEIVED, Stage.WORKING, Stage.WAITING, Stage.READY)
                    require(!t.cancelled) { "Servis sudah dibatalkan." }
                    val parts = dao.partList(t.id)
                    require(parts.map { it.productId }.toSet() == action.consumed.keys) { "Tentukan pemakaian setiap suku cadang." }
                    for (part in parts) {
                        val item = requireNotNull(db.dao().item(part.productId))
                        val used = quantity(action.consumed.getValue(item.id), item.unitOfSale, allowZero = true)
                        require(used <= part.quantity) { "Jumlah terpakai melebihi reservasi." }
                        dao.put(part.copy(consumed = used))
                        log(operator, t.id, "${item.name}: terpakai ${quantityLabel(used)}, kembali layak jual ${quantityLabel(part.quantity - used)} ${item.unitOfSale.label}")
                    }
                    t.copy(stage = Stage.READY.name, price = 0, cancelled = true)
                }
                is RepairAction.Abandon -> {
                    allow(Stage.RECEIVED, Stage.WORKING, Stage.WAITING, Stage.READY)
                    val parts = dao.partList(t.id)
                    require(parts.map { it.productId }.toSet() == action.consumed.keys) { "Tentukan pemakaian setiap suku cadang." }
                    val time = System.currentTimeMillis()
                    for (part in parts) {
                        val item = requireNotNull(db.dao().item(part.productId))
                        val used = quantity(action.consumed.getValue(item.id), item.unitOfSale, allowZero = true)
                        require(used <= part.quantity && used <= item.stock) { "Jumlah terpakai melebihi reservasi atau stok." }
                        dao.put(part.copy(consumed = used, unitCost = item.averageCost))
                        if (used > 0) db.dao().insertMovement(StockMovement(UUID.randomUUID().toString(), item.id,
                            -used, "SERVIS", t.id, operator.id, time))
                        log(operator, t.id, "${item.name}: terpakai ${quantityLabel(used)}, kembali layak jual ${quantityLabel(part.quantity - used)} ${item.unitOfSale.label}")
                    }
                    t.copy(stage = Stage.COLLECTED.name, price = 0, cancelled = true, cash = 0, pickedAt = time)
                }
                is RepairAction.Collect -> {
                    allow(Stage.READY)
                    val price = requireNotNull(t.price)
                    val held = db.cash().heldNow(t.id)
                    val due = maxOf(price - held, 0)
                    requireMethod(action.method)
                    val cash = if (action.method == CASH_METHOD) rupiah(action.cash) else due
                    require(cash >= due && (!t.cancelled || cash == 0L)) { "Periksa pembayaran. Sisa yang harus dibayar ${moneyLabel(due)}." }
                    // DP melebihi harga (atau servis batal): kelebihannya dikembalikan saat barang diambil.
                    val time = System.currentTimeMillis()
                    if (held > price) db.addCash(CashKind.DOWN_PAYMENT_BACK, held - price, action.method, t.id, "", UUID.randomUUID().toString(), operator, time)
                    for (part in dao.partList(t.id)) {
                        val item = requireNotNull(db.dao().item(part.productId))
                        val used = part.consumed ?: part.quantity
                        require(item.available >= 0 && used <= item.stock) { "Stok suku cadang tidak cukup." }
                        dao.put(part.copy(unitCost = item.averageCost))
                        if (used > 0) db.dao().insertMovement(StockMovement(UUID.randomUUID().toString(), item.id,
                            -used, "SERVIS", t.id, operator.id, time))
                    }
                    t.copy(stage = Stage.COLLECTED.name, cash = cash, pickedAt = time, paymentMethod = action.method)
                }
            }
            dao.update(next.copy(revision = t.revision + 1,
                stageChangedAt = if (next.stage != t.stage) System.currentTimeMillis() else t.stageChangedAt ?: t.createdAt))
            if (next.stage != t.stage) {
                val detail = when (action) {
                    is RepairAction.Quote -> " · estimasi ${moneyLabel(next.estimate!!)}"
                    is RepairAction.Approve -> " · disetujui ${moneyLabel(next.approved!!)}"
                    is RepairAction.Cancel -> " · batal servis, gratis"
                    is RepairAction.Ready -> " · harga final ${moneyLabel(next.price!!)}"
                    is RepairAction.Abandon -> " · ditutup tanpa pengambilan: ${action.reason.trim()}"
                    is RepairAction.Collect -> " · ${action.method.lowercase()} ${moneyLabel(next.cash!!)}"
                    else -> ""
                }
                log(operator, t.id, Stage.valueOf(next.stage).label + detail)
            }
        }
    }

    /** Dicatat setelah petugas menyatakan pesannya terkirim; aplikasi tidak bisa mengetahuinya sendiri. */
    suspend fun newsSent(id: String, operator: Staff) = db.event("kabar", operator.id) {
        val t = requireNotNull(dao.ticket(id)) { "Tiket tidak ditemukan." }
        require(t.stage == Stage.READY.name) { "Servis ini tidak sedang menunggu diambil." }
        log(operator, id, "$NEWS_MARK: ${newsStep(t.readyAt, System.currentTimeMillis()).label}")
    }

    /** Nota dibuka di WhatsApp; terkirim atau tidaknya hanya terlihat di WhatsApp petugas. */
    suspend fun noteOpened(id: String, pickup: Boolean, operator: Staff) = db.event("nota-wa", operator.id) {
        log(operator, id, "Nota ${if (pickup) "pengambilan" else "penerimaan"} dibuka di WhatsApp")
    }

    private suspend fun log(operator: Staff, ticket: String, text: String) {
        db.dao().insertAudit(AuditEvent(UUID.randomUUID().toString(), operator.id, operator.name, ticket,
            "$ticket · $text", System.currentTimeMillis()))
    }
}

