package main

import (
	"database/sql"
	"time"
)

// Zona toko (Lubuklinggau) = WIB. Pakai zona tetap agar tidak bergantung pada tzdata server.
var wib = time.FixedZone("WIB", 7*3600)

func dayStart(t time.Time) time.Time {
	t = t.In(wib)
	return time.Date(t.Year(), t.Month(), t.Day(), 0, 0, 0, 0, wib)
}

// Biaya modal per baris = jumlah/100 × modal rata-rata, dibulatkan HALF_UP (sama dengan lineTotal di aplikasi).
const lineCostSQL = `((l.quantity * l.averageCost + 50) / 100)`

type Totals struct {
	Sales, Count, Discount, Cost, Service int64
}

func (t Totals) Profit() int64 { return t.Sales - t.Cost }

func totals(db *sql.DB, from, to time.Time) (Totals, error) {
	var t Totals
	f, e := from.UnixMilli(), to.UnixMilli()
	err := db.QueryRow(`SELECT COALESCE(SUM(total),0), COUNT(*), COALESCE(SUM(discount),0) FROM Sale
		WHERE voidedAt IS NULL AND createdAt >= ? AND createdAt < ?`, f, e).Scan(&t.Sales, &t.Count, &t.Discount)
	if err != nil {
		return t, err
	}
	if err = db.QueryRow(`SELECT COALESCE(SUM(`+lineCostSQL+`),0) FROM SaleLine l JOIN Sale s ON s.id = l.saleId
		WHERE s.voidedAt IS NULL AND s.createdAt >= ? AND s.createdAt < ?`, f, e).Scan(&t.Cost); err != nil {
		return t, err
	}
	err = db.QueryRow(`SELECT COALESCE(SUM(price),0) FROM Ticket WHERE stage='COLLECTED' AND cancelled=0
		AND pickedAt >= ? AND pickedAt < ?`, f, e).Scan(&t.Service)
	return t, err
}

type DayRow struct {
	Day string
	Totals
}

// daily mengembalikan ringkasan per hari (WIB) dalam rentang, hari tanpa transaksi tetap muncul.
func daily(db *sql.DB, from, to time.Time) ([]DayRow, error) {
	var rows []DayRow
	for d := from; d.Before(to); d = d.AddDate(0, 0, 1) {
		t, err := totals(db, d, d.AddDate(0, 0, 1))
		if err != nil {
			return nil, err
		}
		rows = append(rows, DayRow{Day: d.Format("2006-01-02"), Totals: t})
	}
	return rows, nil
}

type StockRow struct {
	ID, Name, Category, Unit, Barcode   string
	Price, AverageCost, Minimum         int64
	Stock, Reserved                     int64
	Decimal                             bool
}

func (s StockRow) Available() int64 { return s.Stock - s.Reserved }
func (s StockRow) Low() bool {
	a := s.Available()
	return a <= 0 || (s.Minimum > 0 && a <= s.Minimum)
}

// Sama dengan StoreDao.inventory() di aplikasi.
const inventorySQL = `SELECT p.id, p.name, p.category, p.unit, COALESCE(p.barcode,''), p.price, p.averageCost, p.minimum,
	COALESCE((SELECT SUM(m.quantityDelta) FROM StockMovement m WHERE m.productId = p.id), 0),
	COALESCE((SELECT SUM(COALESCE(r.consumed, r.quantity)) FROM RepairPart r JOIN Ticket t ON t.id = r.ticketId
		WHERE r.productId = p.id AND t.stage != 'COLLECTED'), 0),
	CASE p.unit WHEN 'PCS' THEN 0 WHEN 'METER' THEN 1
		ELSE COALESCE((SELECT u.allowsDecimal FROM UnitDef u WHERE u.code = p.unit), 0) END
	FROM Product p`

func scanStock(rs *sql.Rows) (StockRow, error) {
	var s StockRow
	err := rs.Scan(&s.ID, &s.Name, &s.Category, &s.Unit, &s.Barcode, &s.Price, &s.AverageCost, &s.Minimum, &s.Stock, &s.Reserved, &s.Decimal)
	return s, err
}

func inventory(db *sql.DB, q, category string, lowOnly bool) ([]StockRow, error) {
	rs, err := db.Query(inventorySQL+` WHERE (? = '' OR p.name LIKE '%' || ? || '%' OR p.barcode = ?)
		AND (? = '' OR p.category = ?) ORDER BY p.name COLLATE NOCASE, p.id`, q, q, q, category, category)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []StockRow
	for rs.Next() {
		s, err := scanStock(rs)
		if err != nil {
			return nil, err
		}
		if !lowOnly || s.Low() {
			out = append(out, s)
		}
	}
	return out, rs.Err()
}

func product(db *sql.DB, id string) (*StockRow, error) {
	rs, err := db.Query(inventorySQL+` WHERE p.id = ?`, id)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	if !rs.Next() {
		return nil, rs.Err()
	}
	s, err := scanStock(rs)
	return &s, err
}

type Movement struct {
	CreatedAt int64
	Delta     int64
	Kind, Reference, Operator string
}

func movements(db *sql.DB, productID string, limit int) ([]Movement, error) {
	rs, err := db.Query(`SELECT m.createdAt, m.quantityDelta, m.kind, m.referenceId, COALESCE(o.name, m.operatorId)
		FROM StockMovement m LEFT JOIN Operator o ON o.id = m.operatorId
		WHERE m.productId = ? ORDER BY m.createdAt DESC, m.id DESC LIMIT ?`, productID, limit)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []Movement
	for rs.Next() {
		var m Movement
		if err := rs.Scan(&m.CreatedAt, &m.Delta, &m.Kind, &m.Reference, &m.Operator); err != nil {
			return nil, err
		}
		out = append(out, m)
	}
	return out, rs.Err()
}

type Receipt struct {
	CreatedAt, Quantity, AmountPaid int64
	Supplier, Operator, Reversal    string
}

func receipts(db *sql.DB, productID string, limit int) ([]Receipt, error) {
	rs, err := db.Query(`SELECT r.createdAt, r.quantity, r.amountPaid, COALESCE(r.supplier,''), COALESCE(o.name, r.operatorId),
		COALESCE(r.reversalReason,'') FROM StockReceipt r LEFT JOIN Operator o ON o.id = r.operatorId
		WHERE r.productId = ? ORDER BY r.createdAt DESC LIMIT ?`, productID, limit)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []Receipt
	for rs.Next() {
		var r Receipt
		if err := rs.Scan(&r.CreatedAt, &r.Quantity, &r.AmountPaid, &r.Supplier, &r.Operator, &r.Reversal); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rs.Err()
}

type SaleRow struct {
	ID, Operator, PaymentMethod, DiscountReason, VoidReason, VoidedBy string
	CreatedAt, Subtotal, Discount, Total, Cash, Cost                  int64
	VoidedAt                                                          sql.NullInt64
	Items                                                             int64
}

func (s SaleRow) Profit() int64 { return s.Total - s.Cost }
func (s SaleRow) Change() int64 { return s.Cash - s.Total }

const saleSQL = `SELECT s.id, s.operatorName, s.paymentMethod, COALESCE(s.discountReason,''), COALESCE(s.voidReason,''),
	COALESCE(s.voidedBy,''), s.createdAt, s.subtotal, s.discount, s.total, s.cashReceived,
	COALESCE((SELECT SUM(` + lineCostSQL + `) FROM SaleLine l WHERE l.saleId = s.id), 0), s.voidedAt,
	(SELECT COUNT(*) FROM SaleLine l WHERE l.saleId = s.id) FROM Sale s`

func scanSale(rs interface{ Scan(...any) error }) (SaleRow, error) {
	var s SaleRow
	err := rs.Scan(&s.ID, &s.Operator, &s.PaymentMethod, &s.DiscountReason, &s.VoidReason, &s.VoidedBy,
		&s.CreatedAt, &s.Subtotal, &s.Discount, &s.Total, &s.Cash, &s.Cost, &s.VoidedAt, &s.Items)
	return s, err
}

func sales(db *sql.DB, from, to time.Time, operator string, limit int) ([]SaleRow, error) {
	rs, err := db.Query(saleSQL+` WHERE s.createdAt >= ? AND s.createdAt < ? AND (? = '' OR s.operatorName = ?)
		ORDER BY s.createdAt DESC, s.id DESC LIMIT ?`, from.UnixMilli(), to.UnixMilli(), operator, operator, limit)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []SaleRow
	for rs.Next() {
		s, err := scanSale(rs)
		if err != nil {
			return nil, err
		}
		out = append(out, s)
	}
	return out, rs.Err()
}

func sale(db *sql.DB, id string) (*SaleRow, error) {
	s, err := scanSale(db.QueryRow(saleSQL+` WHERE s.id = ?`, id))
	if err == sql.ErrNoRows {
		return nil, nil
	}
	return &s, err
}

type LineRow struct {
	ProductID, Name, Unit             string
	Quantity, Price, AverageCost, Total, Cost int64
}

func saleLines(db *sql.DB, saleID string) ([]LineRow, error) {
	rs, err := db.Query(`SELECT l.productId, l.productName, l.unit, l.quantity, l.price, l.averageCost, l.total, `+lineCostSQL+`
		FROM SaleLine l WHERE l.saleId = ? ORDER BY l.productName COLLATE NOCASE`, saleID)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []LineRow
	for rs.Next() {
		var l LineRow
		if err := rs.Scan(&l.ProductID, &l.Name, &l.Unit, &l.Quantity, &l.Price, &l.AverageCost, &l.Total, &l.Cost); err != nil {
			return nil, err
		}
		out = append(out, l)
	}
	return out, rs.Err()
}

func operators(db *sql.DB) ([]string, error) {
	rs, err := db.Query(`SELECT DISTINCT operatorName FROM Sale ORDER BY operatorName COLLATE NOCASE`)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []string
	for rs.Next() {
		var s string
		rs.Scan(&s)
		out = append(out, s)
	}
	return out, rs.Err()
}

var stages = []struct{ Key, Label string }{
	{"RECEIVED", "Diterima"}, {"WORKING", "Dikerjakan"}, {"WAITING", "Menunggu persetujuan"},
	{"READY", "Siap diambil"}, {"COLLECTED", "Sudah diambil"},
}

func stageLabel(key string) string {
	for _, s := range stages {
		if s.Key == key {
			return s.Label
		}
	}
	return key
}

type TicketRow struct {
	ID, Customer, Phone, Address, Device, Complaint, Stage, Technician, PaymentMethod string
	CreatedAt                                                                         int64
	Estimate, Approved, Price, Cash, PickedAt, StageChangedAt                         sql.NullInt64
	Cancelled                                                                         bool
}

const ticketSQL = `SELECT id, customer, phone, address, device, complaint, stage, technician, COALESCE(paymentMethod,''),
	createdAt, estimate, approved, price, cash, pickedAt, stageChangedAt, cancelled FROM Ticket`

func scanTicket(rs interface{ Scan(...any) error }) (TicketRow, error) {
	var t TicketRow
	err := rs.Scan(&t.ID, &t.Customer, &t.Phone, &t.Address, &t.Device, &t.Complaint, &t.Stage, &t.Technician, &t.PaymentMethod,
		&t.CreatedAt, &t.Estimate, &t.Approved, &t.Price, &t.Cash, &t.PickedAt, &t.StageChangedAt, &t.Cancelled)
	return t, err
}

func tickets(db *sql.DB, stage, q string, limit int) ([]TicketRow, error) {
	rs, err := db.Query(ticketSQL+` WHERE (? = '' OR stage = ?) AND (? = '' OR customer LIKE '%' || ? || '%'
		OR phone LIKE '%' || ? || '%' OR device LIKE '%' || ? || '%') ORDER BY createdAt DESC LIMIT ?`,
		stage, stage, q, q, q, q, limit)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []TicketRow
	for rs.Next() {
		t, err := scanTicket(rs)
		if err != nil {
			return nil, err
		}
		out = append(out, t)
	}
	return out, rs.Err()
}

func ticket(db *sql.DB, id string) (*TicketRow, error) {
	t, err := scanTicket(db.QueryRow(ticketSQL+` WHERE id = ?`, id))
	if err == sql.ErrNoRows {
		return nil, nil
	}
	return &t, err
}

type PartRow struct {
	ProductID, Name, Unit string
	Quantity              int64
	Consumed, UnitCost    sql.NullInt64
}

func ticketParts(db *sql.DB, ticketID string) ([]PartRow, error) {
	rs, err := db.Query(`SELECT r.productId, COALESCE(p.name, r.productId), COALESCE(p.unit,''), r.quantity, r.consumed, r.unitCost
		FROM RepairPart r LEFT JOIN Product p ON p.id = r.productId WHERE r.ticketId = ? ORDER BY 2`, ticketID)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []PartRow
	for rs.Next() {
		var p PartRow
		if err := rs.Scan(&p.ProductID, &p.Name, &p.Unit, &p.Quantity, &p.Consumed, &p.UnitCost); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rs.Err()
}

type StageCount struct {
	Key, Label string
	N          int64
}

func stageCounts(db *sql.DB) ([]StageCount, error) {
	out := []StageCount{}
	for _, s := range stages {
		var n int64
		if err := db.QueryRow(`SELECT COUNT(*) FROM Ticket WHERE stage = ? AND cancelled = 0`, s.Key).Scan(&n); err != nil {
			return nil, err
		}
		out = append(out, StageCount{s.Key, s.Label, n})
	}
	return out, nil
}

type AuditRow struct {
	CreatedAt               int64
	Operator, Description, Reference string
}

func audits(db *sql.DB, q string, offset, limit int) ([]AuditRow, error) {
	rs, err := db.Query(`SELECT createdAt, operatorName, description, referenceId FROM AuditEvent
		WHERE (? = '' OR description LIKE '%' || ? || '%' OR operatorName LIKE '%' || ? || '%')
		ORDER BY createdAt DESC, id DESC LIMIT ? OFFSET ?`, q, q, q, limit, offset)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []AuditRow
	for rs.Next() {
		var a AuditRow
		if err := rs.Scan(&a.CreatedAt, &a.Operator, &a.Description, &a.Reference); err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rs.Err()
}

type DeviceRow struct {
	ID, Name                      string
	CreatedAt                     int64
	LastSyncAt, LastSeq, RevokedAt sql.NullInt64
}

func devices(db *sql.DB) ([]DeviceRow, error) {
	rs, err := db.Query(`SELECT id, name, created_at, last_sync_at, last_seq, revoked_at FROM devices ORDER BY revoked_at IS NOT NULL, created_at DESC`)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []DeviceRow
	for rs.Next() {
		var d DeviceRow
		if err := rs.Scan(&d.ID, &d.Name, &d.CreatedAt, &d.LastSyncAt, &d.LastSeq, &d.RevokedAt); err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, rs.Err()
}

func lastSync(db *sql.DB) sql.NullInt64 {
	var t sql.NullInt64
	db.QueryRow(`SELECT MAX(last_sync_at) FROM devices WHERE revoked_at IS NULL`).Scan(&t)
	return t
}

func storeName(db *sql.DB) string {
	var s string
	if db.QueryRow(`SELECT storeName FROM ReceiptSettings WHERE id = 1`).Scan(&s) != nil || s == "" {
		return "AJT POS"
	}
	return s
}

func users(db *sql.DB) ([]string, error) {
	rs, err := db.Query(`SELECT username FROM users ORDER BY username COLLATE NOCASE`)
	if err != nil {
		return nil, err
	}
	defer rs.Close()
	var out []string
	for rs.Next() {
		var s string
		rs.Scan(&s)
		out = append(out, s)
	}
	return out, rs.Err()
}
