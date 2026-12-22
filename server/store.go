package main

import (
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	_ "modernc.org/sqlite"
)

// tableDef mendefinisikan tabel cermin dari database Room di HP.
// Hanya kolom di sini yang diterima dari HP; kolom lain (misalnya hash PIN petugas) dibuang.
type tableDef struct {
	name string
	pk   []string
	cols []string // termasuk kolom pk
	ints map[string]bool
}

func def(name string, pk []string, cols string, ints string) tableDef {
	d := tableDef{name: name, pk: pk, cols: strings.Fields(cols), ints: map[string]bool{}}
	for _, c := range strings.Fields(ints) {
		d.ints[c] = true
	}
	return d
}

// Sesuai skema Room versi 7 (app/schemas/.../7.json).
var tables = map[string]tableDef{
	"Operator":        def("Operator", []string{"id"}, "id name", ""),
	"Product":         def("Product", []string{"id"}, "id name category unit price averageCost minimum barcode purchaseUnit purchaseFactor", "price averageCost minimum purchaseFactor"),
	"StockMovement":   def("StockMovement", []string{"id"}, "id productId quantityDelta kind referenceId operatorId createdAt", "quantityDelta createdAt"),
	"StockReceipt":    def("StockReceipt", []string{"id"}, "id productId quantity amountPaid supplier operatorId createdAt priorCost reversalReason", "quantity amountPaid createdAt priorCost"),
	"Sale":            def("Sale", []string{"id"}, "id operatorId operatorName createdAt subtotal discount discountReason total cashReceived paymentMethod voidedAt voidReason voidedBy", "createdAt subtotal discount total cashReceived voidedAt"),
	"SaleLine":        def("SaleLine", []string{"id"}, "id saleId productId productName quantity unit price averageCost total", "quantity price averageCost total"),
	"AuditEvent":      def("AuditEvent", []string{"id"}, "id operatorId operatorName referenceId description createdAt", "createdAt"),
	"Ticket":          def("Ticket", []string{"id"}, "id customer phone address device complaint createdAt stage technician estimate approved price cancelled cash pickedAt revision paymentMethod stageChangedAt", "createdAt estimate approved price cancelled cash pickedAt revision stageChangedAt"),
	"RepairPart":      def("RepairPart", []string{"ticketId", "productId"}, "ticketId productId quantity consumed unitCost", "quantity consumed unitCost"),
	"Category":        def("Category", []string{"name"}, "name", ""),
	"UnitDef":         def("UnitDef", []string{"code"}, "code allowsDecimal", "allowsDecimal"),
	"ReceiptSettings": def("ReceiptSettings", []string{"id"}, "id printerName paperColumns autoPrint cutPaper storeName address phone footer", "id paperColumns autoPrint cutPaper"),
}

const appSchema = `
CREATE TABLE IF NOT EXISTS users (
  username TEXT PRIMARY KEY COLLATE NOCASE, salt BLOB NOT NULL, hash BLOB NOT NULL, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS sessions (
  token_hash TEXT PRIMARY KEY, username TEXT NOT NULL, expires_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS devices (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, token_hash TEXT UNIQUE, created_at INTEGER NOT NULL,
  last_sync_at INTEGER, last_seq INTEGER, revoked_at INTEGER);
CREATE TABLE IF NOT EXISTS pair_codes (
  code_hash TEXT PRIMARY KEY, created_by TEXT NOT NULL, expires_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS login_failures (
  key TEXT PRIMARY KEY, failures INTEGER NOT NULL, until INTEGER NOT NULL);
`

func mirrorSchema() string {
	var b strings.Builder
	for _, t := range tables {
		var cols []string
		for _, c := range t.cols {
			typ := "TEXT"
			if t.ints[c] {
				typ = "INTEGER"
			}
			cols = append(cols, fmt.Sprintf("%q %s", c, typ))
		}
		cols = append(cols, `"_device" TEXT`, `"_syncedAt" INTEGER`)
		fmt.Fprintf(&b, "CREATE TABLE IF NOT EXISTS %q (%s, PRIMARY KEY(%s));\n", t.name, strings.Join(cols, ", "), quoteList(t.pk))
	}
	b.WriteString(`
CREATE INDEX IF NOT EXISTS idx_sale_created ON Sale(createdAt);
CREATE INDEX IF NOT EXISTS idx_line_sale ON SaleLine(saleId);
CREATE INDEX IF NOT EXISTS idx_move_product ON StockMovement(productId, createdAt);
CREATE INDEX IF NOT EXISTS idx_receipt_product ON StockReceipt(productId, createdAt);
CREATE INDEX IF NOT EXISTS idx_audit_created ON AuditEvent(createdAt);
CREATE INDEX IF NOT EXISTS idx_ticket_created ON Ticket(createdAt);
`)
	return b.String()
}

func quoteList(cols []string) string {
	q := make([]string, len(cols))
	for i, c := range cols {
		q[i] = fmt.Sprintf("%q", c)
	}
	return strings.Join(q, ", ")
}

func openDB(path string) (*sql.DB, error) {
	db, err := sql.Open("sqlite", "file:"+path+"?_pragma=journal_mode(WAL)&_pragma=busy_timeout(5000)&_pragma=foreign_keys(OFF)&_pragma=synchronous(NORMAL)")
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1) // satu penulis; beban satu toko kecil
	if _, err := db.Exec(appSchema + mirrorSchema()); err != nil {
		db.Close()
		return nil, err
	}
	return db, nil
}

// change adalah satu perubahan dari antrean HP.
type change struct {
	Table string                     `json:"t"`
	Op    string                     `json:"op"` // "u" = simpan baris, "d" = hapus
	Key   []json.RawMessage          `json:"k"`
	Row   map[string]json.RawMessage `json:"r"`
}

type syncRequest struct {
	Seq     int64    `json:"seq"`
	Changes []change `json:"changes"`
}

var errBadChange = errors.New("perubahan tidak valid")

func decodeValue(raw json.RawMessage, integer bool) (any, error) {
	if raw == nil || string(raw) == "null" {
		return nil, nil
	}
	if integer {
		var n json.Number
		if err := json.Unmarshal(raw, &n); err != nil {
			// boolean dari HP dikirim sebagai angka, tapi terima juga true/false
			var b bool
			if json.Unmarshal(raw, &b) == nil {
				if b {
					return int64(1), nil
				}
				return int64(0), nil
			}
			return nil, err
		}
		return n.Int64()
	}
	var s string
	if err := json.Unmarshal(raw, &s); err != nil {
		var n json.Number
		if json.Unmarshal(raw, &n) == nil {
			return n.String(), nil
		}
		return nil, err
	}
	return s, nil
}

// applyChanges menyimpan satu batch dalam satu transaksi. Kirim ulang batch yang sama aman (idempoten).
func applyChanges(tx *sql.Tx, device string, now int64, changes []change) error {
	for i, c := range changes {
		t, ok := tables[c.Table]
		if !ok {
			continue // tabel yang tidak disinkron (misalnya PinAttempts) diabaikan
		}
		if len(c.Key) != len(t.pk) {
			return fmt.Errorf("%w: #%d kunci %s", errBadChange, i, c.Table)
		}
		key := make([]any, len(t.pk))
		for j, k := range c.Key {
			v, err := decodeValue(k, t.ints[t.pk[j]])
			if err != nil || v == nil {
				return fmt.Errorf("%w: #%d kunci %s", errBadChange, i, c.Table)
			}
			key[j] = v
		}
		where := make([]string, len(t.pk))
		for j, p := range t.pk {
			where[j] = fmt.Sprintf("%q = ?", p)
		}
		switch c.Op {
		case "d":
			if _, err := tx.Exec(fmt.Sprintf("DELETE FROM %q WHERE %s", t.name, strings.Join(where, " AND ")), key...); err != nil {
				return err
			}
		case "u":
			cols := []string{}
			vals := []any{}
			for _, col := range t.cols {
				raw, present := c.Row[col]
				if !present {
					continue
				}
				v, err := decodeValue(raw, t.ints[col])
				if err != nil {
					return fmt.Errorf("%w: #%d kolom %s.%s", errBadChange, i, c.Table, col)
				}
				cols = append(cols, col)
				vals = append(vals, v)
			}
			// Kunci di baris harus sama dengan kunci perubahan.
			for j, p := range t.pk {
				raw, present := c.Row[p]
				v, _ := decodeValue(raw, t.ints[p])
				if !present || fmt.Sprint(v) != fmt.Sprint(key[j]) {
					return fmt.Errorf("%w: #%d kunci baris %s", errBadChange, i, c.Table)
				}
			}
			cols = append(cols, "_device", "_syncedAt")
			vals = append(vals, device, now)
			set := []string{}
			for _, col := range cols {
				if !contains(t.pk, col) {
					set = append(set, fmt.Sprintf("%q = excluded.%q", col, col))
				}
			}
			ph := strings.TrimSuffix(strings.Repeat("?, ", len(cols)), ", ")
			q := fmt.Sprintf("INSERT INTO %q (%s) VALUES (%s) ON CONFLICT(%s) DO UPDATE SET %s",
				t.name, quoteList(cols), ph, quoteList(t.pk), strings.Join(set, ", "))
			if _, err := tx.Exec(q, vals...); err != nil {
				return err
			}
		default:
			return fmt.Errorf("%w: #%d op %q", errBadChange, i, c.Op)
		}
	}
	return nil
}

func contains(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}

type sqlDB = sql.DB

func nowMillis() int64 { return time.Now().UnixMilli() }
