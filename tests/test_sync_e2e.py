"""Uji ujung ke ujung sinkron: skema Room v7 + trigger antrean (sama dengan ServerSync.kt) → server Go sungguhan.

Pemakaian: python3 -I tests/test_sync_e2e.py PATH_AJT_ADMIN
"""
import json, os, re, sqlite3, subprocess, sys, tempfile, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = (ROOT / "app/src/main/java/id/ajtelektronik/pos/ServerSync.kt").read_text()
TABLES = []
for m in re.finditer(r'Table\("(\w+)", listOf\(([^)]*)\)(, intKey = true)?(?:, skip = setOf\(([^)]*)\))?\)', SRC):
    TABLES.append((m[1], re.findall(r'"(\w+)"', m[2]), bool(m[3]), set(re.findall(r'"(\w+)"', m[4] or ""))))
assert len(TABLES) == 12, TABLES

def kv(prefix, keys, name):
    return f"'{name}', {prefix}.`{keys[0]}`, " + (f"{prefix}.`{keys[1]}`" if len(keys) > 1 else "NULL")

def install(db):
    db.execute("CREATE TABLE IF NOT EXISTS SyncOutbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, tbl TEXT NOT NULL, k1 TEXT NOT NULL, k2 TEXT)")
    for n, keys, _, _ in TABLES:
        db.execute(f"CREATE TRIGGER IF NOT EXISTS ajt_sync_{n}_ins AFTER INSERT ON `{n}` BEGIN INSERT INTO SyncOutbox(tbl, k1, k2) VALUES ({kv('NEW', keys, n)}); END")
        cond = " OR ".join(f"OLD.`{k}` IS NOT NEW.`{k}`" for k in keys)
        db.execute(f"CREATE TRIGGER IF NOT EXISTS ajt_sync_{n}_upd AFTER UPDATE ON `{n}` BEGIN "
                   f"INSERT INTO SyncOutbox(tbl, k1, k2) SELECT {kv('OLD', keys, n)} WHERE {cond}; "
                   f"INSERT INTO SyncOutbox(tbl, k1, k2) VALUES ({kv('NEW', keys, n)}); END")
        db.execute(f"CREATE TRIGGER IF NOT EXISTS ajt_sync_{n}_del AFTER DELETE ON `{n}` BEGIN INSERT INTO SyncOutbox(tbl, k1, k2) VALUES ({kv('OLD', keys, n)}); END")

def enqueue_all(db):
    for n, keys, _, _ in TABLES:
        db.execute(f"INSERT INTO SyncOutbox(tbl, k1, k2) SELECT {kv('x', keys, n)} FROM `{n}` x")

def read_batch(db):
    rows = db.execute("SELECT seq, tbl, k1, k2 FROM SyncOutbox ORDER BY seq LIMIT 300").fetchall()
    if not rows: return None
    seen = dict.fromkeys((r[1], r[2], r[3]) for r in rows)
    changes = []
    for tbl, k1, k2 in seen:
        _, keys, intkey, skip = next(t for t in TABLES if t[0] == tbl)
        key = [int(k1) if intkey else k1] + ([k2] if k2 is not None else [])
        where = " AND ".join(f"`{k}` = ?" for k in keys)
        cur = db.execute(f"SELECT * FROM `{tbl}` WHERE {where}", [k1] + ([k2] if k2 is not None else []))
        row = cur.fetchone()
        if row is None:
            changes.append({"t": tbl, "op": "d", "k": key})
        else:
            cols = [d[0] for d in cur.description]
            changes.append({"t": tbl, "op": "u", "k": key, "r": {c: v for c, v in zip(cols, row) if c not in skip}})
    return rows[-1][0], changes

def post(url, body, token=None):
    req = urllib.request.Request(url, json.dumps(body).encode(), {"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})})
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.load(r)

def send_all(db, base, token):
    sent = 0
    while (b := read_batch(db)):
        seq, changes = b
        post(base + "/api/v1/sync", {"seq": seq, "changes": changes}, token)
        db.execute("DELETE FROM SyncOutbox WHERE seq <= ?", (seq,)); db.commit()
        sent += len(changes)
    return sent

def main(binary):
    tmp = tempfile.mkdtemp()
    port = 18798
    proc = subprocess.Popen([binary, "serve", "-addr", f"127.0.0.1:{port}", "-data", tmp], stderr=subprocess.DEVNULL)
    base = f"http://127.0.0.1:{port}"
    try:
        for _ in range(50):
            try: urllib.request.urlopen(base + "/sehat", timeout=1); break
            except Exception: time.sleep(0.1)
        # Kode pairing dibuat langsung di database server (setara tombol di web admin).
        code = "ABCD-EFGH"
        import hashlib
        s = sqlite3.connect(os.path.join(tmp, "ajt-pos.db"))
        s.execute("INSERT INTO pair_codes VALUES (?, 'uji', ?)", (hashlib.sha256(b"ABCDEFGH").hexdigest(), int(time.time()*1000) + 600000)); s.commit()

        # HP: database Room v7 dengan data yang sudah ada sebelum dihubungkan.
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
        assert db.execute("SELECT name FROM sqlite_master WHERE name='SyncOutbox'").fetchone() is None

        token = post(base + "/api/v1/pair", {"code": "abcd-efgh", "name": "Simulator"})["token"]
        install(db); enqueue_all(db); db.commit()
        n = send_all(db, base, token)
        assert n == 4, n  # Operator, Product, StockMovement, ReceiptSettings; PinAttempts tidak

        # Transaksi baru: langsung tercatat di antrean dalam transaksi yang sama.
        db.execute("INSERT INTO Sale VALUES('s','o','Rina',?,28500,0,NULL,28500,30000,'Tunai',NULL,NULL,NULL)", (now,))
        db.execute("INSERT INTO SaleLine VALUES('l','s','p','Kabel',300,'METER',9500,7000,28500)")
        db.execute("INSERT INTO StockMovement VALUES('m2','p',-300,'PENJUALAN','s','o',?)", (now,))
        db.execute("INSERT INTO Ticket(id,customer,phone,address,device,complaint,createdAt,stage,technician,cancelled,revision) VALUES('t','Budi','08','Jl','TV','Mati',?,'WORKING','',0,0)", (now,))
        db.execute("INSERT INTO RepairPart VALUES('t','p',200,NULL,NULL)")
        db.commit()
        # "Offline": belum terkirim, lalu ada perubahan lagi pada baris yang sama → digabung, isi terbaru yang dikirim.
        db.execute("UPDATE Ticket SET stage='READY', revision=1 WHERE id='t'")
        db.execute("UPDATE Sale SET voidedAt=?, voidReason='Salah input', voidedBy='Rina' WHERE id='s'", (now,))
        db.execute("DELETE FROM RepairPart WHERE ticketId='t' AND productId='p'")
        db.execute("UPDATE Category SET name=name")  # tanpa baris: tidak apa-apa
        db.commit()
        pending = db.execute("SELECT COUNT(*) FROM SyncOutbox").fetchone()[0]
        assert pending == 8, pending
        n = send_all(db, base, token)
        assert n == 5, n  # Sale, SaleLine, StockMovement, Ticket, RepairPart (dihapus)
        assert db.execute("SELECT COUNT(*) FROM SyncOutbox").fetchone()[0] == 0

        s = sqlite3.connect(os.path.join(tmp, "ajt-pos.db"))
        assert s.execute("SELECT stage FROM Ticket WHERE id='t'").fetchone()[0] == "READY"
        assert s.execute("SELECT voidReason FROM Sale WHERE id='s'").fetchone()[0] == "Salah input"
        assert s.execute("SELECT COUNT(*) FROM RepairPart").fetchone()[0] == 0
        assert s.execute("SELECT SUM(quantityDelta) FROM StockMovement WHERE productId='p'").fetchone()[0] == 18100
        cols = [r[1] for r in s.execute("PRAGMA table_info(Operator)")]
        assert "pinHash" not in cols and cols[:2] == ["id", "name"], cols
        assert "printerAddress" not in [r[1] for r in s.execute("PRAGMA table_info(ReceiptSettings)")]
        assert s.execute("SELECT storeName FROM ReceiptSettings").fetchone()[0] == "AJT Elektronik"
        for t, *_ in TABLES:
            hp = db.execute(f"SELECT COUNT(*) FROM `{t}`").fetchone()[0]
            sv = s.execute(f"SELECT COUNT(*) FROM `{t}`").fetchone()[0]
            assert hp == sv, (t, hp, sv)

        # Kirim ulang batch lama (misal jawaban server hilang di jalan) aman.
        db.execute("INSERT INTO SyncOutbox(tbl,k1,k2) VALUES('Sale','s',NULL)"); db.commit()
        send_all(db, base, token)
        assert s.execute("SELECT COUNT(*) FROM Sale").fetchone()[0] == 1
        print("OK: trigger, antrean, gabung perubahan, hapus, kolom rahasia tidak terkirim, jumlah baris HP = server")
    finally:
        proc.terminate(); proc.wait()

if __name__ == "__main__":
    main(sys.argv[1])
