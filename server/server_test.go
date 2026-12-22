package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
	"time"
)

func newTestServer(t *testing.T) (*app, *httptest.Server) {
	t.Helper()
	db, err := openDB(filepath.Join(t.TempDir(), "uji.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	pages, err := loadPages()
	if err != nil {
		t.Fatal(err)
	}
	a := &app{db: db, pages: pages}
	srv := httptest.NewServer(a.routes())
	t.Cleanup(srv.Close)
	return a, srv
}

func postJSON(t *testing.T, url, token string, body any) (int, map[string]any) {
	t.Helper()
	b, _ := json.Marshal(body)
	req, _ := http.NewRequest("POST", url, bytes.NewReader(b))
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	var out map[string]any
	json.NewDecoder(res.Body).Decode(&out)
	return res.StatusCode, out
}

func pair(t *testing.T, a *app, srv *httptest.Server) string {
	t.Helper()
	code, _, err := createPairCode(a.db, "uji")
	if err != nil {
		t.Fatal(err)
	}
	status, out := postJSON(t, srv.URL+"/api/v1/pair", "", map[string]string{"code": strings.ToLower(code), "name": "Moto G45"})
	if status != 200 {
		t.Fatalf("pair %d %v", status, out)
	}
	// Kode hanya bisa dipakai sekali.
	if status, _ := postJSON(t, srv.URL+"/api/v1/pair", "", map[string]string{"code": code}); status != 403 {
		t.Fatalf("kode kedua kali seharusnya ditolak, dapat %d", status)
	}
	return out["token"].(string)
}

func ms(day string, hour int) int64 {
	t, _ := time.ParseInLocation("2006-01-02", day, wib)
	return t.Add(time.Duration(hour) * time.Hour).UnixMilli()
}

func u(table string, row map[string]any, key ...any) map[string]any {
	return map[string]any{"t": table, "op": "u", "k": key, "r": row}
}

// Data toko contoh: 1 petugas, 2 barang, 1 penjualan, 1 penjualan batal, 1 tiket servis diambil.
func sampleChanges(today string) []map[string]any {
	return []map[string]any{
		u("Operator", map[string]any{"id": "o1", "name": "Rina", "pinSalt": "RAHASIA", "pinHash": "RAHASIA"}, "o1"),
		u("Product", map[string]any{"id": "p1", "name": "Kabel NYM 2x1,5", "category": "Kabel", "unit": "METER", "price": 9500, "averageCost": 7000,
			"minimum": 1000, "barcode": nil, "purchaseUnit": nil, "purchaseFactor": nil}, "p1"),
		u("Product", map[string]any{"id": "p2", "name": "Lampu LED 12W", "category": "Lampu", "unit": "PCS", "price": 38000, "averageCost": 30000,
			"minimum": 500, "barcode": "899123", "purchaseUnit": nil, "purchaseFactor": nil}, "p2"),
		u("StockMovement", map[string]any{"id": "m1", "productId": "p1", "quantityDelta": 18400, "kind": "MASUK", "referenceId": "r1", "operatorId": "o1", "createdAt": ms(today, 8)}, "m1"),
		u("StockMovement", map[string]any{"id": "m2", "productId": "p2", "quantityDelta": 600, "kind": "MASUK", "referenceId": "r2", "operatorId": "o1", "createdAt": ms(today, 8)}, "m2"),
		u("Sale", map[string]any{"id": "s1", "operatorId": "o1", "operatorName": "Rina", "createdAt": ms(today, 10), "subtotal": 66500, "discount": 500,
			"discountReason": "Pelanggan tetap", "total": 66000, "cashReceived": 70000, "paymentMethod": "Tunai", "voidedAt": nil, "voidReason": nil, "voidedBy": nil}, "s1"),
		u("SaleLine", map[string]any{"id": "l1", "saleId": "s1", "productId": "p1", "productName": "Kabel NYM 2x1,5", "quantity": 300, "unit": "METER", "price": 9500, "averageCost": 7000, "total": 28500}, "l1"),
		u("SaleLine", map[string]any{"id": "l2", "saleId": "s1", "productId": "p2", "productName": "Lampu LED 12W", "quantity": 100, "unit": "PCS", "price": 38000, "averageCost": 30000, "total": 38000}, "l2"),
		u("StockMovement", map[string]any{"id": "m3", "productId": "p1", "quantityDelta": -300, "kind": "PENJUALAN", "referenceId": "s1", "operatorId": "o1", "createdAt": ms(today, 10)}, "m3"),
		u("StockMovement", map[string]any{"id": "m4", "productId": "p2", "quantityDelta": -100, "kind": "PENJUALAN", "referenceId": "s1", "operatorId": "o1", "createdAt": ms(today, 10)}, "m4"),
		u("Sale", map[string]any{"id": "s2", "operatorId": "o1", "operatorName": "Rina", "createdAt": ms(today, 11), "subtotal": 38000, "discount": 0,
			"discountReason": nil, "total": 38000, "cashReceived": 50000, "paymentMethod": "Tunai", "voidedAt": ms(today, 12), "voidReason": "Salah input", "voidedBy": "Rina"}, "s2"),
		u("Ticket", map[string]any{"id": "t1", "customer": "Budi", "phone": "0812000", "address": "Jl. Uji 1", "device": "TV LED 32\"", "complaint": "Mati total <b>",
			"createdAt": ms(today, 9), "stage": "COLLECTED", "technician": "Andi", "estimate": 150000, "approved": 150000, "price": 175000, "cancelled": 0,
			"cash": 200000, "pickedAt": ms(today, 15), "revision": 3, "paymentMethod": "Tunai", "stageChangedAt": ms(today, 15)}, "t1"),
		u("RepairPart", map[string]any{"ticketId": "t1", "productId": "p2", "quantity": 100, "consumed": 100, "unitCost": 30000}, "t1", "p2"),
		u("AuditEvent", map[string]any{"id": "a1", "operatorId": "o1", "operatorName": "Rina", "referenceId": "s2", "description": "Membatalkan penjualan", "createdAt": ms(today, 12)}, "a1"),
		u("PinAttempts", map[string]any{"id": 1, "failures": 0, "retryAfter": 0}, 1), // tidak disinkron, harus diabaikan
		u("ReceiptSettings", map[string]any{"id": 1, "printerAddress": "00:11:22", "storeName": "AJT Elektronik", "paperColumns": 32, "autoPrint": 0, "cutPaper": 0, "address": "", "phone": "", "footer": ""}, 1),
	}
}

func TestSyncAndReports(t *testing.T) {
	a, srv := newTestServer(t)
	token := pair(t, a, srv)
	today := dayStart(time.Now()).Format("2006-01-02")
	changes := sampleChanges(today)

	for i := 0; i < 2; i++ { // kirim dua kali: hasil harus sama (idempoten)
		status, out := postJSON(t, srv.URL+"/api/v1/sync", token, map[string]any{"seq": 42, "changes": changes})
		if status != 200 {
			t.Fatalf("sync %d %v", status, out)
		}
	}
	var n int
	a.db.QueryRow(`SELECT COUNT(*) FROM Sale`).Scan(&n)
	if n != 2 {
		t.Fatalf("Sale %d baris, seharusnya 2", n)
	}
	// Hash PIN tidak boleh ikut tersimpan; kolomnya bahkan tidak ada.
	if _, err := a.db.Exec(`SELECT pinHash FROM Operator`); err == nil {
		t.Fatal("kolom pinHash seharusnya tidak ada di server")
	}
	if _, err := a.db.Exec(`SELECT 1 FROM PinAttempts`); err == nil {
		t.Fatal("PinAttempts seharusnya tidak disinkron")
	}

	from := dayStart(time.Now())
	tot, err := totals(a.db, from, from.AddDate(0, 0, 1))
	if err != nil {
		t.Fatal(err)
	}
	// Penjualan batal tidak dihitung. Modal: 3 m × 7.000 + 1 pcs × 30.000 = 51.000. Laba 66.000 − 51.000 = 15.000.
	if tot.Sales != 66000 || tot.Count != 1 || tot.Cost != 51000 || tot.Profit() != 15000 || tot.Service != 175000 || tot.Discount != 500 {
		t.Fatalf("totals salah: %+v", tot)
	}
	p1, _ := product(a.db, "p1")
	if p1.Stock != 18100 || qty(p1.Available()) != "181" {
		t.Fatalf("stok p1 salah: %+v", p1)
	}
	p2, _ := product(a.db, "p2")
	if p2.Stock != 500 || p2.Reserved != 0 || !p2.Low() { // tiket sudah diambil → tidak menahan; 5 ≤ minimum 5 → menipis
		t.Fatalf("stok p2 salah: %+v low=%v", p2, p2.Low())
	}

	// Ubah baris (tiket) lalu hapus suku cadang.
	status, _ := postJSON(t, srv.URL+"/api/v1/sync", token, map[string]any{"seq": 43, "changes": []map[string]any{
		u("Ticket", map[string]any{"id": "t1", "customer": "Budi Santoso", "phone": "0812000", "address": "Jl. Uji 1", "device": "TV", "complaint": "x",
			"createdAt": ms(today, 9), "stage": "COLLECTED", "technician": "Andi", "cancelled": false, "revision": 4}, "t1"),
		{"t": "RepairPart", "op": "d", "k": []any{"t1", "p2"}},
	}})
	if status != 200 {
		t.Fatalf("sync kedua %d", status)
	}
	var name string
	a.db.QueryRow(`SELECT customer FROM Ticket WHERE id='t1'`).Scan(&name)
	a.db.QueryRow(`SELECT COUNT(*) FROM RepairPart`).Scan(&n)
	if name != "Budi Santoso" || n != 0 {
		t.Fatalf("update/hapus gagal: %q %d", name, n)
	}
	var seq int64
	a.db.QueryRow(`SELECT last_seq FROM devices`).Scan(&seq)
	if seq != 43 {
		t.Fatalf("last_seq %d", seq)
	}

	// Kunci baris tidak sama dengan kunci perubahan → ditolak, dan tidak ada yang tersimpan sebagian.
	status, _ = postJSON(t, srv.URL+"/api/v1/sync", token, map[string]any{"seq": 44, "changes": []map[string]any{
		u("Category", map[string]any{"name": "Baru"}, "Baru"),
		u("Product", map[string]any{"id": "lain"}, "p1"),
	}})
	a.db.QueryRow(`SELECT COUNT(*) FROM Category WHERE name='Baru'`).Scan(&n)
	if status != 400 || n != 0 {
		t.Fatalf("batch rusak seharusnya ditolak utuh: %d %d", status, n)
	}

	// Token salah / dicabut.
	if status, _ := postJSON(t, srv.URL+"/api/v1/sync", "palsu", map[string]any{}); status != 401 {
		t.Fatalf("token palsu %d", status)
	}
	a.db.Exec(`UPDATE devices SET revoked_at=1, token_hash=NULL`)
	if status, _ := postJSON(t, srv.URL+"/api/v1/sync", token, map[string]any{}); status != 401 {
		t.Fatalf("token dicabut %d", status)
	}
}

func TestPagesNeedLoginAndRender(t *testing.T) {
	a, srv := newTestServer(t)
	token := pair(t, a, srv)
	today := dayStart(time.Now()).Format("2006-01-02")
	if status, out := postJSON(t, srv.URL+"/api/v1/sync", token, map[string]any{"seq": 1, "changes": sampleChanges(today)}); status != 200 {
		t.Fatalf("sync %d %v", status, out)
	}
	if err := setPassword(a.db, "pemilik", "pendek"); err == nil {
		t.Fatal("sandi pendek seharusnya ditolak")
	}
	if err := setPassword(a.db, "pemilik", "sandi-uji-panjang"); err != nil {
		t.Fatal(err)
	}

	jar, _ := cookiejar.New(nil)
	c := &http.Client{Jar: jar, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	res, _ := c.Get(srv.URL + "/stok")
	if res.StatusCode != 303 || !strings.HasPrefix(res.Header.Get("Location"), "/masuk") {
		t.Fatalf("tanpa login seharusnya dialihkan, dapat %d", res.StatusCode)
	}
	res, _ = c.PostForm(srv.URL+"/masuk", url.Values{"nama": {"pemilik"}, "sandi": {"salah-sandinya"}})
	if res.StatusCode != 401 {
		t.Fatalf("sandi salah %d", res.StatusCode)
	}
	res, _ = c.PostForm(srv.URL+"/masuk", url.Values{"nama": {"Pemilik"}, "sandi": {"sandi-uji-panjang"}, "ke": {"//jahat.example"}})
	if res.StatusCode != 303 || res.Header.Get("Location") != "/" {
		t.Fatalf("login %d ke %q", res.StatusCode, res.Header.Get("Location"))
	}

	get := func(path string) string {
		res, err := c.Get(srv.URL + path)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		b, _ := io.ReadAll(res.Body)
		if res.StatusCode != 200 {
			t.Fatalf("%s: %d %s", path, res.StatusCode, b)
		}
		return string(b)
	}
	for path, want := range map[string]string{
		"/":                 "Rp66.000",
		"/transaksi":        "Rp15.000",
		"/transaksi/s1":     "Pelanggan tetap",
		"/stok":             "Kabel NYM 2x1,5",
		"/stok/p1":          "181 METER",
		"/servis":           "Budi",
		"/servis/t1":        "Mati total &lt;b&gt;",
		"/laporan":          "Rp175.000",
		"/log":              "Membatalkan penjualan",
		"/perangkat":        "Moto G45",
		"/pengguna":         "pemilik",
		"/laporan.csv":      fmt.Sprintf("%s,1,66000,500,51000,15000,175000", today),
	} {
		if body := get(path); !strings.Contains(body, want) {
			t.Errorf("%s tidak memuat %q", path, want)
		}
	}
	if body := get("/servis/t1"); strings.Contains(body, "<b>") && !strings.Contains(body, "&lt;b&gt;") {
		t.Error("isi dari HP tidak di-escape")
	}

	// POST tanpa token CSRF ditolak.
	res, _ = c.PostForm(srv.URL+"/perangkat/kode", url.Values{})
	if res.StatusCode != 403 {
		t.Fatalf("CSRF %d", res.StatusCode)
	}
	page := get("/perangkat")
	csrf := regexp.MustCompile(`name="csrf" value="([^"]+)"`).FindStringSubmatch(page)[1]
	res, _ = c.PostForm(srv.URL+"/perangkat/kode", url.Values{"csrf": {csrf}})
	if res.StatusCode != 303 || !strings.Contains(res.Header.Get("Location"), "kode=") {
		t.Fatalf("buat kode %d", res.StatusCode)
	}
}

func TestLoginLockout(t *testing.T) {
	a, _ := newTestServer(t)
	setPassword(a.db, "pemilik", "sandi-uji-panjang")
	for i := 0; i < maxLoginFailure; i++ {
		checkLogin(a.db, "pemilik", "salah")
	}
	if _, err := checkLogin(a.db, "pemilik", "sandi-uji-panjang"); err == nil {
		t.Fatal("seharusnya terkunci sementara setelah 5 gagal")
	}
}

func TestFormat(t *testing.T) {
	cases := map[int64]string{0: "0", 150: "1,5", 18100: "181", 123456789: "1.234.567,89", -250: "-2,5", -50: "-0,5"}
	for in, want := range cases {
		if got := qty(in); got != want {
			t.Errorf("qty(%d)=%q, ingin %q", in, got, want)
		}
	}
	if rp(1234567) != "Rp1.234.567" || rp(-500) != "Rp-500" {
		t.Errorf("rp salah: %s %s", rp(1234567), rp(-500))
	}
}
