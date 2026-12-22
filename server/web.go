package main

import (
	"crypto/subtle"
	"database/sql"
	"embed"
	"encoding/csv"
	"encoding/json"
	"errors"
	"fmt"
	"html/template"
	"io/fs"
	"log"
	"math/big"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

//go:embed templates/*.html static/*
var assets embed.FS

type app struct {
	db    *sql.DB
	pages map[string]*template.Template
}

const sessionCookie = "ajt_sesi"

var bulan = []string{"Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des"}
var bulanPanjang = []string{"Januari", "Februari", "Maret", "April", "Mei", "Juni", "Juli", "Agustus", "September", "Oktober", "November", "Desember"}

func thousands(n int64) string {
	neg := n < 0
	if neg {
		n = -n
	}
	s := strconv.FormatInt(n, 10)
	var b strings.Builder
	for i, c := range s {
		if i > 0 && (len(s)-i)%3 == 0 {
			b.WriteByte('.')
		}
		b.WriteRune(c)
	}
	if neg {
		return "-" + b.String()
	}
	return b.String()
}

// Format sama dengan aplikasi: Rp12.500 dan jumlah 1,5 (jumlah disimpan ×100).
func rp(n int64) string { return "Rp" + thousands(n) }

func qty(units int64) string {
	r := new(big.Rat).SetFrac64(units, 100)
	s := r.FloatString(2)
	s = strings.TrimRight(strings.TrimRight(s, "0"), ".")
	if s == "-0" {
		s = "0"
	}
	whole, frac, _ := strings.Cut(s, ".")
	n, _ := strconv.ParseInt(whole, 10, 64)
	out := thousands(n)
	if whole == "-0" {
		out = "-0"
	}
	if frac != "" {
		out += "," + frac
	}
	return out
}

// Sama dengan UnitOfSale di aplikasi: PCS → pcs, METER → m, satuan lain apa adanya.
func unitLabel(code string) string {
	switch code {
	case "PCS":
		return "pcs"
	case "METER":
		return "m"
	}
	return code
}

func dt(ms int64) string {
	t := time.UnixMilli(ms).In(wib)
	return fmt.Sprintf("%d %s %d %02d.%02d", t.Day(), bulan[t.Month()-1], t.Year(), t.Hour(), t.Minute())
}

func dateLabel(day string) string {
	t, err := time.ParseInLocation("2006-01-02", day, wib)
	if err != nil {
		return day
	}
	return fmt.Sprintf("%s, %d %s", []string{"Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab"}[t.Weekday()], t.Day(), bulan[t.Month()-1])
}

func ago(ms int64) string {
	d := time.Since(time.UnixMilli(ms))
	switch {
	case d < time.Minute:
		return "baru saja"
	case d < time.Hour:
		return fmt.Sprintf("%d menit lalu", int(d.Minutes()))
	case d < 24*time.Hour:
		return fmt.Sprintf("%d jam lalu", int(d.Hours()))
	default:
		return fmt.Sprintf("%d hari lalu", int(d.Hours()/24))
	}
}

var funcs = template.FuncMap{
	"rp": rp, "qty": qty, "unit": unitLabel, "dt": dt, "ago": ago, "dateLabel": dateLabel, "stageLabel": stageLabel,
	"kindLabel": func(k string) string {
		switch k {
		case "MASUK":
			return "Barang masuk"
		case "PENJUALAN":
			return "Penjualan"
		case "SERVIS":
			return "Servis"
		case "KOREKSI":
			return "Koreksi"
		case "OPNAME":
			return "Opname"
		}
		return k
	},
	"stale": func(ms int64) bool { return time.Since(time.UnixMilli(ms)) > 30*time.Minute },
	"add":   func(a, b int) int { return a + b },
}

func loadPages() (map[string]*template.Template, error) {
	pages := map[string]*template.Template{}
	names, err := fs.Glob(assets, "templates/*.html")
	if err != nil {
		return nil, err
	}
	for _, n := range names {
		base := strings.TrimSuffix(strings.TrimPrefix(n, "templates/"), ".html")
		if base == "layout" {
			continue
		}
		t, err := template.New("layout.html").Funcs(funcs).ParseFS(assets, "templates/layout.html", n)
		if err != nil {
			return nil, err
		}
		pages[base] = t
	}
	return pages, nil
}

type view struct {
	Title, Nav, User, CSRF, Store, Flash, Error string
	LastSync                                    sql.NullInt64
	Data                                        any
}

func (a *app) render(w http.ResponseWriter, r *http.Request, page, nav, title string, data any) {
	v := view{Title: title, Nav: nav, Data: data, Store: storeName(a.db), LastSync: lastSync(a.db)}
	if c, err := r.Cookie(sessionCookie); err == nil {
		v.User = sessionUser(a.db, c.Value)
		v.CSRF = csrfFor(c.Value)
	}
	v.Flash = r.URL.Query().Get("ok")
	v.Error = r.URL.Query().Get("galat")
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	if err := a.pages[page].Execute(w, v); err != nil {
		log.Printf("render %s: %v", page, err)
	}
}

func csrfFor(session string) string { return hashToken("csrf:" + session)[:32] }

func securityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("Content-Security-Policy", "default-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'")
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("Referrer-Policy", "no-referrer")
		if !strings.HasPrefix(r.URL.Path, "/static/") {
			h.Set("Cache-Control", "no-store")
		}
		next.ServeHTTP(w, r)
	})
}

// requireUser melindungi halaman admin. POST wajib membawa token CSRF dan berasal dari situs yang sama.
func (a *app) requireUser(next func(http.ResponseWriter, *http.Request, string)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		c, err := r.Cookie(sessionCookie)
		user := ""
		if err == nil {
			user = sessionUser(a.db, c.Value)
		}
		if user == "" {
			http.Redirect(w, r, "/masuk?ke="+url.QueryEscape(r.URL.RequestURI()), http.StatusSeeOther)
			return
		}
		if r.Method == http.MethodPost {
			if !sameOrigin(r) || subtle.ConstantTimeCompare([]byte(r.PostFormValue("csrf")), []byte(csrfFor(c.Value))) != 1 {
				http.Error(w, "Permintaan ditolak (CSRF).", http.StatusForbidden)
				return
			}
		}
		next(w, r, user)
	}
}

func sameOrigin(r *http.Request) bool {
	o := r.Header.Get("Origin")
	if o == "" {
		return true // peramban lama; token CSRF tetap diperiksa
	}
	u, err := url.Parse(o)
	return err == nil && u.Host == r.Host
}

func back(w http.ResponseWriter, r *http.Request, path, key, msg string) {
	http.Redirect(w, r, path+"?"+key+"="+url.QueryEscape(msg), http.StatusSeeOther)
}

func (a *app) fail(w http.ResponseWriter, err error) {
	log.Printf("galat: %v", err)
	http.Error(w, "Terjadi kesalahan di server.", http.StatusInternalServerError)
}

func (a *app) routes() http.Handler {
	mux := http.NewServeMux()
	static, _ := fs.Sub(assets, "static")
	mux.Handle("GET /static/", http.StripPrefix("/static/", http.FileServerFS(static)))

	mux.HandleFunc("GET /masuk", a.loginPage)
	mux.HandleFunc("POST /masuk", a.login)
	mux.HandleFunc("POST /keluar", a.requireUser(a.logout))

	mux.HandleFunc("GET /{$}", a.requireUser(a.dashboard))
	mux.HandleFunc("GET /transaksi", a.requireUser(a.salesPage))
	mux.HandleFunc("GET /transaksi/{id}", a.requireUser(a.saleDetail))
	mux.HandleFunc("GET /stok", a.requireUser(a.stockPage))
	mux.HandleFunc("GET /stok/{id}", a.requireUser(a.productDetail))
	mux.HandleFunc("GET /servis", a.requireUser(a.ticketsPage))
	mux.HandleFunc("GET /servis/{id}", a.requireUser(a.ticketDetail))
	mux.HandleFunc("GET /laporan", a.requireUser(a.reportPage))
	mux.HandleFunc("GET /laporan.csv", a.requireUser(a.reportCSV))
	mux.HandleFunc("GET /log", a.requireUser(a.auditPage))
	mux.HandleFunc("GET /perangkat", a.requireUser(a.devicesPage))
	mux.HandleFunc("POST /perangkat/kode", a.requireUser(a.newPairCode))
	mux.HandleFunc("POST /perangkat/{id}/cabut", a.requireUser(a.revokeDevice))
	mux.HandleFunc("GET /pengguna", a.requireUser(a.usersPage))
	mux.HandleFunc("POST /pengguna", a.requireUser(a.saveUser))

	mux.HandleFunc("POST /api/v1/pair", a.apiPair)
	mux.HandleFunc("POST /api/v1/sync", a.apiSync)
	mux.HandleFunc("GET /api/v1/status", a.apiStatus)
	mux.HandleFunc("GET /sehat", func(w http.ResponseWriter, r *http.Request) { fmt.Fprintln(w, "ok") })
	return securityHeaders(mux)
}

// ---- Masuk / keluar ----

func (a *app) loginPage(w http.ResponseWriter, r *http.Request) {
	a.render(w, r, "login", "", "Masuk", map[string]string{"Next": r.URL.Query().Get("ke")})
}

func safeNext(next string) string {
	if !strings.HasPrefix(next, "/") || strings.HasPrefix(next, "//") || strings.HasPrefix(next, "/\\") {
		return "/"
	}
	return next
}

func (a *app) login(w http.ResponseWriter, r *http.Request) {
	if !sameOrigin(r) {
		http.Error(w, "Permintaan ditolak.", http.StatusForbidden)
		return
	}
	next := safeNext(r.PostFormValue("ke"))
	user, err := checkLogin(a.db, r.PostFormValue("nama"), r.PostFormValue("sandi"))
	if err != nil {
		w.WriteHeader(http.StatusUnauthorized)
		a.render(w, r, "login", "", "Masuk", map[string]string{"Next": next, "Error": err.Error(), "Name": r.PostFormValue("nama")})
		return
	}
	token, err := createSession(a.db, user)
	if err != nil {
		a.fail(w, err)
		return
	}
	http.SetCookie(w, &http.Cookie{Name: sessionCookie, Value: token, Path: "/", HttpOnly: true, Secure: r.TLS != nil || r.Header.Get("X-Forwarded-Proto") == "https",
		SameSite: http.SameSiteStrictMode, MaxAge: int(sessionLifetime.Seconds())})
	http.Redirect(w, r, next, http.StatusSeeOther)
}

func (a *app) logout(w http.ResponseWriter, r *http.Request, _ string) {
	if c, err := r.Cookie(sessionCookie); err == nil {
		a.db.Exec(`DELETE FROM sessions WHERE token_hash=?`, hashToken(c.Value))
	}
	http.SetCookie(w, &http.Cookie{Name: sessionCookie, Value: "", Path: "/", MaxAge: -1, HttpOnly: true, SameSite: http.SameSiteStrictMode})
	http.Redirect(w, r, "/masuk", http.StatusSeeOther)
}

// ---- Halaman data ----

func (a *app) dashboard(w http.ResponseWriter, r *http.Request, _ string) {
	today := dayStart(time.Now())
	monday := today.AddDate(0, 0, -((int(today.Weekday())+6)%7))
	month := time.Date(today.Year(), today.Month(), 1, 0, 0, 0, 0, wib)
	type card struct {
		Label string
		T     Totals
	}
	var cards []card
	for _, p := range []struct {
		l    string
		f, t time.Time
	}{{"hari ini", today, today.AddDate(0, 0, 1)}, {"minggu ini", monday, today.AddDate(0, 0, 1)}, {"bulan ini", month, today.AddDate(0, 0, 1)}} {
		t, err := totals(a.db, p.f, p.t)
		if err != nil {
			a.fail(w, err)
			return
		}
		cards = append(cards, card{p.l, t})
	}
	week, err := daily(a.db, today.AddDate(0, 0, -6), today.AddDate(0, 0, 1))
	if err != nil {
		a.fail(w, err)
		return
	}
	var max int64 = 1
	for _, d := range week {
		if d.Sales > max {
			max = d.Sales
		}
	}
	type bar struct {
		Day   string
		Sales int64
		Pct   int64
	}
	var bars []bar
	for _, d := range week {
		bars = append(bars, bar{d.Day, d.Sales, d.Sales * 100 / max})
	}
	stagesNow, err := stageCounts(a.db)
	if err != nil {
		a.fail(w, err)
		return
	}
	low, err := inventory(a.db, "", "", true)
	if err != nil {
		a.fail(w, err)
		return
	}
	recent, err := sales(a.db, today.AddDate(0, 0, -30), today.AddDate(0, 0, 1), "", 8)
	if err != nil {
		a.fail(w, err)
		return
	}
	devs, _ := devices(a.db)
	a.render(w, r, "dashboard", "ringkasan", "Ringkasan", map[string]any{
		"Cards": cards, "Bars": bars, "Stages": stagesNow, "Low": low, "Recent": recent, "Devices": devs,
		"Today": fmt.Sprintf("%d %s %d", today.Day(), bulanPanjang[today.Month()-1], today.Year()),
	})
}

func parseDay(s string, fallback time.Time) time.Time {
	t, err := time.ParseInLocation("2006-01-02", s, wib)
	if err != nil {
		return fallback
	}
	return t
}

func (a *app) salesPage(w http.ResponseWriter, r *http.Request, _ string) {
	today := dayStart(time.Now())
	from := parseDay(r.URL.Query().Get("dari"), today.AddDate(0, 0, -6))
	to := parseDay(r.URL.Query().Get("sampai"), today)
	if to.Before(from) {
		from, to = to, from
	}
	op := r.URL.Query().Get("petugas")
	list, err := sales(a.db, from, to.AddDate(0, 0, 1), op, 500)
	if err != nil {
		a.fail(w, err)
		return
	}
	t, err := totals(a.db, from, to.AddDate(0, 0, 1))
	if err != nil {
		a.fail(w, err)
		return
	}
	ops, _ := operators(a.db)
	var voided int
	for _, s := range list {
		if s.VoidedAt.Valid {
			voided++
		}
	}
	a.render(w, r, "sales", "transaksi", "Transaksi", map[string]any{
		"Sales": list, "Totals": t, "From": from.Format("2006-01-02"), "To": to.Format("2006-01-02"),
		"Operator": op, "Operators": ops, "Voided": voided, "Capped": len(list) == 500,
	})
}

func (a *app) saleDetail(w http.ResponseWriter, r *http.Request, _ string) {
	s, err := sale(a.db, r.PathValue("id"))
	if err != nil {
		a.fail(w, err)
		return
	}
	if s == nil {
		http.NotFound(w, r)
		return
	}
	lines, err := saleLines(a.db, s.ID)
	if err != nil {
		a.fail(w, err)
		return
	}
	a.render(w, r, "sale", "transaksi", "Detail transaksi", map[string]any{"Sale": s, "Lines": lines})
}

func (a *app) stockPage(w http.ResponseWriter, r *http.Request, _ string) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	cat := r.URL.Query().Get("kategori")
	low := r.URL.Query().Get("menipis") == "1"
	list, err := inventory(a.db, q, cat, low)
	if err != nil {
		a.fail(w, err)
		return
	}
	var cats []string
	rs, err := a.db.Query(`SELECT name FROM Category ORDER BY name COLLATE NOCASE`)
	if err == nil {
		for rs.Next() {
			var c string
			rs.Scan(&c)
			cats = append(cats, c)
		}
		rs.Close()
	}
	var value, lowCount int64
	for _, s := range list {
		if s.Available() > 0 {
			value += (s.Available()*s.AverageCost + 50) / 100
		}
		if s.Low() {
			lowCount++
		}
	}
	a.render(w, r, "stock", "stok", "Stok", map[string]any{
		"Items": list, "Q": q, "Category": cat, "Categories": cats, "LowOnly": low, "Value": value, "LowCount": lowCount,
	})
}

func (a *app) productDetail(w http.ResponseWriter, r *http.Request, _ string) {
	p, err := product(a.db, r.PathValue("id"))
	if err != nil {
		a.fail(w, err)
		return
	}
	if p == nil {
		http.NotFound(w, r)
		return
	}
	moves, err := movements(a.db, p.ID, 100)
	if err != nil {
		a.fail(w, err)
		return
	}
	recs, err := receipts(a.db, p.ID, 50)
	if err != nil {
		a.fail(w, err)
		return
	}
	a.render(w, r, "product", "stok", p.Name, map[string]any{"P": p, "Moves": moves, "Receipts": recs})
}

func (a *app) ticketsPage(w http.ResponseWriter, r *http.Request, _ string) {
	stage := r.URL.Query().Get("tahap")
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	list, err := tickets(a.db, stage, q, 300)
	if err != nil {
		a.fail(w, err)
		return
	}
	counts, err := stageCounts(a.db)
	if err != nil {
		a.fail(w, err)
		return
	}
	a.render(w, r, "tickets", "servis", "Servis", map[string]any{"Tickets": list, "Stage": stage, "Q": q, "Stages": counts})
}

func (a *app) ticketDetail(w http.ResponseWriter, r *http.Request, _ string) {
	t, err := ticket(a.db, r.PathValue("id"))
	if err != nil {
		a.fail(w, err)
		return
	}
	if t == nil {
		http.NotFound(w, r)
		return
	}
	parts, err := ticketParts(a.db, t.ID)
	if err != nil {
		a.fail(w, err)
		return
	}
	a.render(w, r, "ticket", "servis", "Tiket servis", map[string]any{"T": t, "Parts": parts})
}

func monthRange(s string) (time.Time, time.Time) {
	now := time.Now().In(wib)
	m := time.Date(now.Year(), now.Month(), 1, 0, 0, 0, 0, wib)
	if t, err := time.ParseInLocation("2006-01", s, wib); err == nil {
		m = t
	}
	end := m.AddDate(0, 1, 0)
	if tomorrow := dayStart(now).AddDate(0, 0, 1); end.After(tomorrow) && m.Before(tomorrow) {
		end = tomorrow
	}
	return m, end
}

func (a *app) reportPage(w http.ResponseWriter, r *http.Request, _ string) {
	from, to := monthRange(r.URL.Query().Get("bulan"))
	days, err := daily(a.db, from, to)
	if err != nil {
		a.fail(w, err)
		return
	}
	sum, err := totals(a.db, from, from.AddDate(0, 1, 0))
	if err != nil {
		a.fail(w, err)
		return
	}
	a.render(w, r, "report", "laporan", "Laporan", map[string]any{
		"Days": days, "Sum": sum, "Month": from.Format("2006-01"),
		"MonthLabel": fmt.Sprintf("%s %d", bulanPanjang[from.Month()-1], from.Year()),
		"Prev": from.AddDate(0, -1, 0).Format("2006-01"), "Next": from.AddDate(0, 1, 0).Format("2006-01"),
	})
}

func (a *app) reportCSV(w http.ResponseWriter, r *http.Request, _ string) {
	from, to := monthRange(r.URL.Query().Get("bulan"))
	days, err := daily(a.db, from, to)
	if err != nil {
		a.fail(w, err)
		return
	}
	w.Header().Set("Content-Type", "text/csv; charset=utf-8")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="laporan-ajt-%s.csv"`, from.Format("2006-01")))
	cw := csv.NewWriter(w)
	cw.Write([]string{"tanggal", "transaksi", "penjualan", "diskon", "modal", "laba_kotor", "pendapatan_servis"})
	for _, d := range days {
		cw.Write([]string{d.Day, strconv.FormatInt(d.Count, 10), strconv.FormatInt(d.Sales, 10), strconv.FormatInt(d.Discount, 10),
			strconv.FormatInt(d.Cost, 10), strconv.FormatInt(d.Profit(), 10), strconv.FormatInt(d.Service, 10)})
	}
	cw.Flush()
}

func (a *app) auditPage(w http.ResponseWriter, r *http.Request, _ string) {
	page, _ := strconv.Atoi(r.URL.Query().Get("hal"))
	if page < 1 {
		page = 1
	}
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	const per = 100
	list, err := audits(a.db, q, (page-1)*per, per+1)
	if err != nil {
		a.fail(w, err)
		return
	}
	more := len(list) > per
	if more {
		list = list[:per]
	}
	a.render(w, r, "audit", "log", "Log aktivitas", map[string]any{"Events": list, "Page": page, "More": more, "Q": q})
}

func (a *app) devicesPage(w http.ResponseWriter, r *http.Request, _ string) {
	devs, err := devices(a.db)
	if err != nil {
		a.fail(w, err)
		return
	}
	a.render(w, r, "devices", "perangkat", "Perangkat", map[string]any{"Devices": devs,
		"Code": r.URL.Query().Get("kode"), "Expires": r.URL.Query().Get("sampai"), "Server": "https://" + r.Host})
}

func (a *app) newPairCode(w http.ResponseWriter, r *http.Request, user string) {
	code, exp, err := createPairCode(a.db, user)
	if err != nil {
		a.fail(w, err)
		return
	}
	// Kode sekali pakai dan berlaku 10 menit, jadi aman ditampilkan lewat URL redirect.
	http.Redirect(w, r, "/perangkat?kode="+url.QueryEscape(code)+"&sampai="+url.QueryEscape(exp.In(wib).Format("15.04")), http.StatusSeeOther)
}

func (a *app) revokeDevice(w http.ResponseWriter, r *http.Request, _ string) {
	res, err := a.db.Exec(`UPDATE devices SET revoked_at=?, token_hash=NULL WHERE id=? AND revoked_at IS NULL`, nowMillis(), r.PathValue("id"))
	if err != nil {
		a.fail(w, err)
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		back(w, r, "/perangkat", "galat", "Perangkat tidak ditemukan atau sudah dicabut.")
		return
	}
	back(w, r, "/perangkat", "ok", "Akses perangkat dicabut. Data yang sudah terkirim tetap tersimpan.")
}

func (a *app) usersPage(w http.ResponseWriter, r *http.Request, user string) {
	list, err := users(a.db)
	if err != nil {
		a.fail(w, err)
		return
	}
	a.render(w, r, "users", "pengguna", "Pengguna", map[string]any{"Users": list, "Me": user})
}

func (a *app) saveUser(w http.ResponseWriter, r *http.Request, user string) {
	name := strings.TrimSpace(r.PostFormValue("nama"))
	pass := r.PostFormValue("sandi")
	if pass != r.PostFormValue("ulang") {
		back(w, r, "/pengguna", "galat", "Ulangi sandi tidak sama.")
		return
	}
	if err := setPassword(a.db, name, pass); err != nil {
		back(w, r, "/pengguna", "galat", err.Error())
		return
	}
	msg := "Pengguna " + name + " disimpan."
	if strings.EqualFold(name, user) {
		msg = "Sandi Anda diganti."
	}
	back(w, r, "/pengguna", "ok", msg)
}

// ---- API untuk HP ----

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(v)
}

func bearer(r *http.Request) string {
	h := r.Header.Get("Authorization")
	if t, ok := strings.CutPrefix(h, "Bearer "); ok {
		return strings.TrimSpace(t)
	}
	return ""
}

func (a *app) apiPair(w http.ResponseWriter, r *http.Request) {
	var body struct{ Code, Name string }
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, 400, map[string]string{"error": "Permintaan tidak valid."})
		return
	}
	// Batasi tebakan kode: maksimal 10 gagal, lalu kunci 5 menit.
	var failures int
	var until int64
	a.db.QueryRow(`SELECT failures, until FROM login_failures WHERE key='pair'`).Scan(&failures, &until)
	if until > nowMillis() {
		writeJSON(w, 429, map[string]string{"error": "Terlalu banyak percobaan. Tunggu beberapa menit."})
		return
	}
	id, token, err := pairDevice(a.db, body.Code, body.Name)
	if errors.Is(err, errPairCode) {
		failures++
		lock := int64(0)
		if failures >= 10 {
			lock, failures = time.Now().Add(5*time.Minute).UnixMilli(), 0
		}
		a.db.Exec(`INSERT INTO login_failures(key, failures, until) VALUES('pair',?,?)
			ON CONFLICT(key) DO UPDATE SET failures=excluded.failures, until=excluded.until`, failures, lock)
		writeJSON(w, 403, map[string]string{"error": err.Error()})
		return
	}
	if err != nil {
		log.Printf("pair: %v", err)
		writeJSON(w, 500, map[string]string{"error": "Server gagal mendaftarkan perangkat."})
		return
	}
	log.Printf("perangkat baru %s (%q)", id, body.Name)
	writeJSON(w, 200, map[string]string{"deviceId": id, "token": token})
}

func (a *app) apiStatus(w http.ResponseWriter, r *http.Request) {
	id, ok := deviceForToken(a.db, bearer(r))
	if !ok {
		writeJSON(w, 401, map[string]string{"error": "Perangkat belum terdaftar atau aksesnya dicabut."})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "deviceId": id, "serverTime": nowMillis()})
}

func (a *app) apiSync(w http.ResponseWriter, r *http.Request) {
	device, ok := deviceForToken(a.db, bearer(r))
	if !ok {
		writeJSON(w, 401, map[string]string{"error": "Perangkat belum terdaftar atau aksesnya dicabut."})
		return
	}
	var req syncRequest
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 8<<20))
	if err := dec.Decode(&req); err != nil {
		writeJSON(w, 400, map[string]string{"error": "Isi kiriman tidak valid."})
		return
	}
	tx, err := a.db.Begin()
	if err != nil {
		a.fail(w, err)
		return
	}
	defer tx.Rollback()
	now := nowMillis()
	if err := applyChanges(tx, device, now, req.Changes); err != nil {
		status := 500
		if errors.Is(err, errBadChange) {
			status = 400
		}
		log.Printf("sync %s: %v", device, err)
		writeJSON(w, status, map[string]string{"error": err.Error()})
		return
	}
	if _, err := tx.Exec(`UPDATE devices SET last_sync_at=?, last_seq=MAX(COALESCE(last_seq,0), ?) WHERE id=?`, now, req.Seq, device); err != nil {
		a.fail(w, err)
		return
	}
	if err := tx.Commit(); err != nil {
		a.fail(w, err)
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "acked": req.Seq, "applied": len(req.Changes), "serverTime": now})
}
