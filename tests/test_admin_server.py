"""Uji server pusat AJT POS (Rust + Postgres) lewat HTTP sungguhan, memakai database uji terpisah `ajt_test`.

Mencakup: pairing, sinkron (idempoten, ubah, hapus, batch rusak ditolak utuh, kolom rahasia dibuang),
token dicabut, angka laporan, login + kunci, CSRF, semua API web admin, dan simulasi HP (skema Room v7 + trigger
yang sama dengan ServerSync.kt).

Pemakaian: python3 -I tests/test_admin_server.py PATH_BINARY
Butuh container ajt-pos-db dan ~/.config/ajt-pos-admin/db.env.
"""
import http.cookiejar, json, os, re, sqlite3, subprocess, sys, time, urllib.error, urllib.parse, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tests"))
import test_sync_e2e as hp  # trigger dan pembaca antrean yang sama dengan aplikasi

ENV = dict(l.split("=", 1) for l in Path.home().joinpath(".config/ajt-pos-admin/db.env").read_text().split() if "=" in l)
TEST_URL = ENV["DATABASE_URL"].rsplit("/", 1)[0] + "/ajt_test"
PORT = 18771
BASE = f"http://127.0.0.1:{PORT}"
WIB = 7 * 3600 * 1000
DAY = 86400 * 1000


def psql(sql):
    out = subprocess.run(["docker", "exec", "ajt-pos-db", "psql", "-U", "ajt", "-d", "ajt_test", "-tAc", sql],
                         capture_output=True, text=True, check=True).stdout
    return out.strip()


def reset_db():
    subprocess.run(["docker", "exec", "ajt-pos-db", "psql", "-U", "ajt", "-d", "ajt_pos", "-qc", "DROP DATABASE IF EXISTS ajt_test",
                    "-c", "CREATE DATABASE ajt_test"], check=True, capture_output=True)


def cli(binary, *args, stdin=b""):
    return subprocess.run([binary, *args], input=stdin, capture_output=True, env={**os.environ, "DATABASE_URL": TEST_URL}, check=True).stdout.decode().strip()


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


def call(method, path, body=None, token=None, opener=None, form=None, headers=None):
    h = dict(headers or {})
    data = None
    if body is not None:
        data = json.dumps(body).encode(); h["Content-Type"] = "application/json"
    if form is not None:
        data = urllib.parse.urlencode(form).encode(); h["Content-Type"] = "application/x-www-form-urlencoded"
    if token:
        h["Authorization"] = "Bearer " + token
    req = urllib.request.Request(BASE + path, data, h, method=method)
    try:
        r = (opener or urllib.request.build_opener(NoRedirect)).open(req, timeout=10)
        return r.status, r.read().decode(), r.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(), e.headers


def ms(day_offset, hour):
    today = (int(time.time() * 1000) + WIB) // DAY
    return (today + day_offset) * DAY - WIB + hour * 3600 * 1000


def u(t, r, *k):
    return {"t": t, "op": "u", "k": list(k), "r": r}


def sample():
    return [
        u("Operator", {"id": "o1", "name": "Rina", "pinSalt": "RAHASIA", "pinHash": "RAHASIA"}, "o1"),
        u("Product", {"id": "p1", "name": "Kabel NYM 2x1,5", "category": "Kabel", "unit": "METER", "price": 9500, "averageCost": 7000, "minimum": 1000,
                      "barcode": None, "purchaseUnit": None, "purchaseFactor": None}, "p1"),
        u("Product", {"id": "p2", "name": "Lampu LED 12W", "category": "Lampu", "unit": "PCS", "price": 38000, "averageCost": 30000, "minimum": 500,
                      "barcode": "899123", "purchaseUnit": None, "purchaseFactor": None}, "p2"),
        u("StockMovement", {"id": "m1", "productId": "p1", "quantityDelta": 18400, "kind": "MASUK", "referenceId": "r1", "operatorId": "o1", "createdAt": ms(0, 8)}, "m1"),
        u("StockMovement", {"id": "m2", "productId": "p2", "quantityDelta": 600, "kind": "MASUK", "referenceId": "r2", "operatorId": "o1", "createdAt": ms(0, 8)}, "m2"),
        u("Sale", {"id": "s1", "operatorId": "o1", "operatorName": "Rina", "createdAt": ms(0, 1), "subtotal": 66500, "discount": 500, "discountReason": "Pelanggan tetap",
                   "total": 66000, "cashReceived": 70000, "paymentMethod": "Tunai", "voidedAt": None, "voidReason": None, "voidedBy": None}, "s1"),
        u("SaleLine", {"id": "l1", "saleId": "s1", "productId": "p1", "productName": "Kabel NYM 2x1,5", "quantity": 300, "unit": "METER", "price": 9500, "averageCost": 7000, "total": 28500}, "l1"),
        u("SaleLine", {"id": "l2", "saleId": "s1", "productId": "p2", "productName": "Lampu LED 12W", "quantity": 100, "unit": "PCS", "price": 38000, "averageCost": 30000, "total": 38000}, "l2"),
        u("StockMovement", {"id": "m3", "productId": "p1", "quantityDelta": -300, "kind": "PENJUALAN", "referenceId": "s1", "operatorId": "o1", "createdAt": ms(0, 1)}, "m3"),
        u("StockMovement", {"id": "m4", "productId": "p2", "quantityDelta": -100, "kind": "PENJUALAN", "referenceId": "s1", "operatorId": "o1", "createdAt": ms(0, 1)}, "m4"),
        u("Sale", {"id": "s2", "operatorId": "o1", "operatorName": "Rina", "createdAt": ms(0, 2), "subtotal": 38000, "discount": 0, "discountReason": None, "total": 38000,
                   "cashReceived": 50000, "paymentMethod": "Tunai", "voidedAt": ms(0, 3), "voidReason": "Salah input", "voidedBy": "Rina"}, "s2"),
        u("Ticket", {"id": "t1", "customer": "Budi", "phone": "0812000", "address": "Jl. Uji 1", "device": "TV LED 32\"", "complaint": "Mati total <b>",
                     "createdAt": ms(0, 0), "stage": "COLLECTED", "technician": "Andi", "estimate": 150000, "approved": 150000, "price": 175000, "cancelled": False,
                     "cash": 200000, "pickedAt": ms(0, 4), "revision": 3, "paymentMethod": "Tunai", "stageChangedAt": ms(0, 4)}, "t1"),
        u("RepairPart", {"ticketId": "t1", "productId": "p2", "quantity": 100, "consumed": 100, "unitCost": 30000}, "t1", "p2"),
        u("AuditEvent", {"id": "a1", "operatorId": "o1", "operatorName": "Rina", "referenceId": "s2", "description": "Membatalkan penjualan", "createdAt": ms(0, 3)}, "a1"),
        u("PinAttempts", {"id": 1, "failures": 0, "retryAfter": 0}, 1),
        u("ReceiptSettings", {"id": 1, "printerAddress": "00:11:22", "storeName": "AJT Elektronik", "paperColumns": 32, "autoPrint": 0, "cutPaper": 0,
                              "address": "", "phone": "", "footer": ""}, 1),
    ]


def test_sync_and_pages(binary):
    code = cli(binary, "pair-code")
    st, body, _ = call("POST", "/api/v1/pair", {"code": code.lower(), "name": "Moto G45"})
    assert st == 200, (st, body)
    token = json.loads(body)["token"]
    assert call("POST", "/api/v1/pair", {"code": code})[0] == 403, "kode sekali pakai"

    for _ in range(2):  # idempoten
        st, body, _ = call("POST", "/api/v1/sync", {"seq": 42, "changes": sample()}, token)
        assert st == 200, (st, body)
    assert psql('SELECT COUNT(*) FROM "Sale"') == "2"
    cols = psql("SELECT string_agg(column_name, ',') FROM information_schema.columns WHERE table_name='Operator'")
    assert "pinHash" not in cols and "pinSalt" not in cols, cols
    assert psql("SELECT COUNT(*) FROM information_schema.tables WHERE table_name='PinAttempts'") == "0"
    assert "printerAddress" not in psql("SELECT string_agg(column_name, ',') FROM information_schema.columns WHERE table_name='ReceiptSettings'")
    assert psql('SELECT cancelled FROM "Ticket"') == "0", "boolean false → 0"

    # ubah + hapus
    st, _, _ = call("POST", "/api/v1/sync", {"seq": 43, "changes": [
        u("Ticket", {"id": "t1", "customer": "Budi Santoso", "phone": "0812000", "address": "Jl. Uji 1", "device": "TV LED 32\"", "complaint": "Mati total <b>",
                     "createdAt": ms(0, 0), "stage": "COLLECTED", "technician": "Andi", "estimate": 150000, "approved": 150000, "price": 175000,
                     "cancelled": 0, "cash": 200000, "pickedAt": ms(0, 4), "revision": 4, "paymentMethod": "Tunai", "stageChangedAt": ms(0, 4)}, "t1"),
        {"t": "RepairPart", "op": "d", "k": ["t1", "p2"]}]}, token)
    assert st == 200
    assert psql('SELECT customer FROM "Ticket"') == "Budi Santoso" and psql('SELECT COUNT(*) FROM "RepairPart"') == "0"
    assert psql("SELECT last_seq FROM devices") == "43"
    # batch rusak ditolak utuh
    st, _, _ = call("POST", "/api/v1/sync", {"seq": 44, "changes": [u("Category", {"name": "Baru"}, "Baru"), u("Product", {"id": "lain"}, "p1")]}, token)
    assert st == 400 and psql("""SELECT COUNT(*) FROM "Category" WHERE name='Baru'""") == "0", st
    assert call("POST", "/api/v1/sync", {}, "palsu")[0] == 401

    # login dan API admin
    assert subprocess.run([binary, "user", "add", "pemilik"], input=b"pendek\n", capture_output=True, env={**os.environ, "DATABASE_URL": TEST_URL}).returncode != 0
    cli(binary, "user", "add", "pemilik", stdin=b"sandi-uji-panjang\n")
    jar = http.cookiejar.CookieJar()
    op = urllib.request.build_opener(NoRedirect, urllib.request.HTTPCookieProcessor(jar))
    assert call("GET", "/api/admin/stok", opener=op)[0] == 401
    st, _, h = call("GET", "/stok", opener=op)
    assert st == 303 and h["Location"] == "/#stok", "alamat lama diarahkan ke aplikasi"
    assert call("POST", "/api/admin/masuk", {"nama": "pemilik", "sandi": "salah-sandinya"}, opener=op)[0] == 401
    assert call("POST", "/api/admin/masuk", form={"nama": "pemilik", "sandi": "sandi-uji-panjang"}, opener=op)[0] == 403, "hanya JSON"
    assert call("POST", "/api/admin/masuk", {"nama": "pemilik", "sandi": "sandi-uji-panjang"}, opener=op,
                headers={"Origin": "https://jahat.example"})[0] == 403, "origin lain"
    st, body, _ = call("POST", "/api/admin/masuk", {"nama": "Pemilik", "sandi": "sandi-uji-panjang"}, opener=op)
    assert st == 200, (st, body)

    def get(path):
        st, body, _ = call("GET", "/api/admin/" + path, opener=op)
        assert st == 200, (path, st, body[:300])
        return json.loads(body) if not path.endswith(".csv") else body

    sesi = get("sesi")
    assert sesi["user"] == "pemilik" and sesi["store"]["name"] == "AJT Elektronik" and sesi["active_devices"] == 1, sesi
    assert sesi["activity"]["who"] == "Rina", sesi["activity"]
    today = time.strftime("%Y-%m-%d", time.gmtime((time.time() * 1000 + WIB) / 1000))
    r = get("ringkasan?periode=hari")
    assert r["totals"]["sales"] == 66000 and r["totals"]["profit"] == 15000 and r["totals"]["service"] == 175000, r["totals"]
    assert sum(p["value"] for p in r["points"]) == 66000 and r["voided"][0]["id"] == "s2", r["voided"]
    assert {s["id"] for s in r["recent"]} == {"s1", "s2"} and len(next(s for s in r["recent"] if s["id"] == "s1")["lines"]) == 2
    assert get("ringkasan?periode=bulan")["totals"]["sales"] == 66000
    t = get(f"transaksi?dari={today}&sampai={today}")
    assert [s["id"] for s in t["sales"]] == ["s2", "s1"] and t["operators"] == ["Rina"], t
    assert get("transaksi/s1")["sale"]["discount_reason"] == "Pelanggan tetap"
    assert call("GET", "/api/admin/transaksi/tidak-ada", opener=op)[0] == 404
    stok = {i["id"]: i for i in get("stok")["items"]}
    assert stok["p1"]["stock"] == 18100 and stok["p1"]["available"] == 18100, stok["p1"]
    d = get("stok/p1")
    assert [m["balance"] for m in d["movements"]] == [18100, -300], d["movements"]  # terbaru dulu; di data uji penjualan lebih awal dari barang masuk
    assert get("servis")["tickets"] == [], "tiket t1 sudah diambil"
    assert get("servis/t1")["ticket"]["complaint"] == "Mati total <b>", "JSON apa adanya; Svelte meng-escape saat tampil"
    c = get("pelanggan")["customers"]
    assert c[0]["name"] == "Budi Santoso" and c[0]["spent"] == 175000, c
    lap = get("laporan")
    assert lap["sum"]["sales"] == 66000 and lap["collected"] == {"count": 1, "income": 175000} and lap["voided"]["count"] == 1, lap
    assert {x["name"] for x in lap["categories"]} == {"Kabel", "Lampu"}
    assert f"{today},1,66000,500,51000,15000,175000" in get("laporan.csv")
    assert get("log")["events"][0]["description"] == "Membatalkan penjualan"
    assert get("perangkat")["devices"][0]["name"] == "Moto G45"
    assert [u["name"] for u in get("pengguna")["users"]] == ["pemilik"]

    # CSRF
    assert call("POST", "/api/admin/perangkat/kode", {}, opener=op)[0] == 403
    csrf = {"x-csrf": sesi["csrf"]}
    st, body, _ = call("POST", "/api/admin/perangkat/kode", {}, opener=op, headers=csrf)
    assert st == 200 and len(json.loads(body)["code"]) >= 6, body
    assert call("POST", "/api/admin/perangkat/kode", {}, opener=op, headers={**csrf, "Origin": "https://jahat.example"})[0] == 403
    st, body, _ = call("POST", "/api/admin/pengguna", {"nama": "kasir2", "sandi": "sandi-kasir-dua", "ulang": "beda"}, opener=op, headers=csrf)
    assert st == 400, body
    assert call("POST", "/api/admin/pengguna", {"nama": "kasir2", "sandi": "sandi-kasir-dua", "ulang": "sandi-kasir-dua"}, opener=op, headers=csrf)[0] == 200

    # cabut token
    dev = psql("SELECT id FROM devices LIMIT 1")
    assert call("POST", f"/api/admin/perangkat/{dev}/cabut", {}, opener=op, headers=csrf)[0] == 200
    assert call("POST", "/api/v1/sync", {"seq": 1, "changes": []}, token)[0] == 401

    # keluar
    assert call("POST", "/api/admin/keluar", {}, opener=op, headers=csrf)[0] == 200
    assert call("GET", "/api/admin/sesi", opener=op)[0] == 401

    # kunci login setelah 5 gagal
    for _ in range(5):
        call("POST", "/api/admin/masuk", {"nama": "pemilik", "sandi": "salah"})
    assert call("POST", "/api/admin/masuk", {"nama": "pemilik", "sandi": "sandi-uji-panjang"})[0] == 401
    print("OK: sinkron, API admin, login, CSRF, cabut token, keluar, kunci login")


def test_phone_simulation(binary):
    """Skema Room v7 + trigger aplikasi → server Rust; isi HP dan server harus sama."""
    code = cli(binary, "pair-code")
    schema = json.loads((ROOT / "app/schemas/id.ajtelektronik.pos.StoreDatabase/7.json").read_text())["database"]
    db = sqlite3.connect(":memory:")
    for e in schema["entities"]:
        for q in [e["createSql"], *(i["createSql"] for i in e.get("indices", []))]:
            db.execute(q.replace("${TABLE_NAME}", e["tableName"]))
    now = int(time.time() * 1000)
    db.execute("INSERT INTO Operator VALUES('o','Rina','salt','HASH-RAHASIA',NULL,NULL)")
    db.execute("INSERT INTO Product VALUES('p','Kabel','Kabel','METER',9500,7000,1000,NULL,NULL,NULL)")
    db.execute("INSERT INTO StockMovement VALUES('m1','p',18400,'MASUK','r','o',?)", (now,))
    db.execute("INSERT INTO ReceiptSettings VALUES(1,'AA:BB','Printer',32,0,0,'AJT Elektronik','','','')")
    db.execute("INSERT INTO PinAttempts VALUES(1,0,0)")
    db.commit()
    token = json.loads(call("POST", "/api/v1/pair", {"code": code, "name": "Simulator"})[1])["token"]
    hp.install(db); hp.enqueue_all(db); db.commit()
    assert hp.send_all(db, BASE, token) == 4
    db.execute("INSERT INTO Sale VALUES('s','o','Rina',?,28500,0,NULL,28500,30000,'Tunai',NULL,NULL,NULL)", (now,))
    db.execute("INSERT INTO SaleLine VALUES('l','s','p','Kabel',300,'METER',9500,7000,28500)")
    db.execute("INSERT INTO StockMovement VALUES('m2','p',-300,'PENJUALAN','s','o',?)", (now,))
    db.execute("INSERT INTO Ticket(id,customer,phone,address,device,complaint,createdAt,stage,technician,cancelled,revision) VALUES('t','Budi','08','Jl','TV','Mati',?,'WORKING','',0,0)", (now,))
    db.execute("INSERT INTO RepairPart VALUES('t','p',200,NULL,NULL)")
    db.execute("UPDATE Ticket SET stage='READY', revision=1 WHERE id='t'")
    db.execute("UPDATE Sale SET voidedAt=?, voidReason='Salah input', voidedBy='Rina' WHERE id='s'", (now,))
    db.execute("DELETE FROM RepairPart WHERE ticketId='t' AND productId='p'")
    db.commit()
    assert db.execute("SELECT COUNT(*) FROM SyncOutbox").fetchone()[0] == 8
    assert hp.send_all(db, BASE, token) == 5
    assert psql("""SELECT stage FROM "Ticket" WHERE id='t'""") == "READY"
    assert psql("""SELECT "voidReason" FROM "Sale" WHERE id='s'""") == "Salah input"
    assert psql("""SELECT SUM("quantityDelta") FROM "StockMovement" WHERE "productId"='p'""") == "18100"
    for t, *_ in hp.TABLES:
        assert str(db.execute(f"SELECT COUNT(*) FROM `{t}`").fetchone()[0]) == psql(f'SELECT COUNT(*) FROM "{t}"'), t
    print("OK: simulasi HP (trigger + antrean) → server Rust, jumlah baris HP = server")


def main(binary):
    reset_db()
    proc = None
    def start():
        p = subprocess.Popen([binary, "serve", f"127.0.0.1:{PORT}"], env={**os.environ, "DATABASE_URL": TEST_URL}, stderr=subprocess.DEVNULL)
        for _ in range(50):
            try:
                urllib.request.urlopen(BASE + "/sehat", timeout=1); return p
            except Exception:
                time.sleep(0.1)
        raise SystemExit("server tidak menyala")
    try:
        cli(binary, "user", "list")  # buat skema
        proc = start()
        test_sync_and_pages(binary)
        proc.terminate(); proc.wait()
        reset_db(); cli(binary, "user", "list"); proc = start()
        test_phone_simulation(binary)
    finally:
        if proc:
            proc.terminate(); proc.wait()


if __name__ == "__main__":
    main(sys.argv[1])
