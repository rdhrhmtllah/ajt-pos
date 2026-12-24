"""Isi server AJT POS dengan data contoh lewat API sinkron yang sama dengan HP (pair + /api/v1/sync).

Hanya untuk database uji/demo, JANGAN ke server toko. Pemakaian:
  python3 tests/seed_demo.py http://127.0.0.1:18772 KODE_PAIRING
Data rekaan: nama, nomor HP, dan angka bukan data toko.
"""
import json, random, sys, time, urllib.request, uuid

WIB = 7 * 3600 * 1000
DAY = 86_400_000
rnd = random.Random(20261223)
now = int(time.time() * 1000)
today = (now + WIB) // DAY


def at(day_offset, minute):
    # tidak pernah di masa depan: data contoh berhenti 5 menit sebelum sekarang
    return min((today + day_offset) * DAY - WIB + minute * 60_000, now - 5 * 60_000)


def nid():
    return str(uuid.UUID(int=rnd.getrandbits(128)))


changes = []


def put(t, r, *k):
    changes.append({"t": t, "op": "u", "k": list(k) or [r["id"]], "r": r})


OPS = [("o-rina", "Rina"), ("o-dedi", "Dedi")]
for oid, name in OPS:
    put("Operator", {"id": oid, "name": name})
put("ReceiptSettings", {"id": 1, "printerName": None, "paperColumns": 32, "autoPrint": 0, "cutPaper": 0, "storeName": "AJT Elektronik",
                        "address": "Lubuklinggau", "phone": "", "footer": "Barang yang sudah dibeli tidak dapat ditukar kecuali rusak dari pabrik."}, 1)

# nama, kategori, unit, harga, modal, stok awal, minimum, jumlah per beli, laku per hari (rata-rata)
CATALOG = [
    ("Kabel NYM 2x1,5", "Kabel", "METER", 9500, 7000, 300, 100, [5, 10, 15, 25, 50], 3.0),
    ("Kabel NYM 2x2,5", "Kabel", "METER", 14500, 11200, 250, 100, [5, 10, 20], 1.2),
    ("Kabel NYA 1,5", "Kabel", "METER", 4500, 3300, 500, 200, [10, 20, 30], 1.5),
    ("Kabel coaxial RG6", "Kabel", "METER", 6000, 4100, 120, 50, [5, 10, 15], 0.6),
    ("Lampu LED 12W", "Lampu", "PCS", 38000, 30000, 70, 24, [1, 2, 4], 2.4),
    ("Lampu LED 18W", "Lampu", "PCS", 52000, 41000, 45, 12, [1, 2], 0.9),
    ("Lampu TL 18W", "Lampu", "PCS", 27000, 19500, 20, 10, [1, 2], 0.3),
    ("Fitting lampu E27", "Lampu", "PCS", 8000, 5000, 60, 20, [2, 4, 6], 1.8),
    ("Stop kontak 4 lubang", "Saklar & stop kontak", "PCS", 45000, 33000, 25, 6, [1, 2], 0.5),
    ("Saklar tunggal", "Saklar & stop kontak", "PCS", 15000, 9800, 50, 12, [1, 2, 3], 0.6),
    ("Steker arde", "Saklar & stop kontak", "PCS", 12000, 7500, 30, 10, [1, 2], 0.4),
    ("MCB 6A", "Panel listrik", "PCS", 52000, 41000, 14, 10, [1, 2], 0.6),
    ("MCB 10A", "Panel listrik", "PCS", 54000, 42500, 18, 6, [1], 0.3),
    ("Remote TV universal", "Aksesoris", "PCS", 35000, 21000, 15, 5, [1], 0.3),
    ("Isolasi listrik", "Aksesoris", "PCS", 6000, 3500, 80, 20, [1, 2, 3], 1.0),
    ("Baterai AA (4)", "Aksesoris", "PCS", 22000, 16000, 35, 12, [1, 2], 0.6),
    ("Kipas angin dinding 16\"", "Elektronik rumah", "PCS", 285000, 230000, 8, 2, [1], 0.2),
    ("Rice cooker 1,8 L", "Elektronik rumah", "PCS", 325000, 262000, 6, 2, [1], 0.15),
    ("Setrika listrik", "Elektronik rumah", "PCS", 145000, 112000, 7, 2, [1], 0.1),
    ("Kapasitor kipas 1,5 µF", "Suku cadang servis", "PCS", 12000, 6500, 12, 10, [1], 0.1),
    ("Thermostat rice cooker", "Suku cadang servis", "PCS", 25000, 14000, 6, 4, [1], 0.05),
    ("Flyback TV", "Suku cadang servis", "PCS", 95000, 68000, 4, 2, [1], 0.02),
]
for c in sorted({c[1] for c in CATALOG}):
    put("Category", {"name": c}, c)
for u, dec in (("PCS", 0), ("METER", 1)):
    put("UnitDef", {"code": u, "allowsDecimal": dec}, u)

products = []
for name, cat, unit, price, cost, start, minimum, qtys, rate in CATALOG:
    pid = nid()
    products.append({"id": pid, "name": name, "unit": unit, "price": price, "cost": cost, "stock": start * 100, "qtys": qtys, "rate": rate, "min": minimum})
    put("Product", {"id": pid, "name": name, "category": cat, "unit": unit, "price": price, "averageCost": cost, "minimum": minimum * 100,
                    "barcode": None, "purchaseUnit": None, "purchaseFactor": None})
    rid = nid()
    t = at(-35, 9 * 60)
    put("StockReceipt", {"id": rid, "productId": pid, "quantity": start * 100, "amountPaid": start * cost, "supplier": "CV Sinar Terang",
                         "operatorId": "o-rina", "createdAt": t, "priorCost": cost, "reversalReason": None})
    put("StockMovement", {"id": nid(), "productId": pid, "quantityDelta": start * 100, "kind": "MASUK", "referenceId": rid, "operatorId": "o-rina", "createdAt": t})

audit = lambda op, ref, text, t: put("AuditEvent", {"id": nid(), "operatorId": op[0], "operatorName": op[1], "referenceId": ref, "description": text, "createdAt": t})

PAY = ["Tunai"]  # aplikasi kasir hanya mencatat pembayaran tunai
now_min = ((now + WIB) % DAY) // 60_000
weights = [p["rate"] for p in products]
for d in range(-34, 1):
    wd = (today + d + 4) % 7
    n = {0: 14, 6: 38}.get(wd, 28) + rnd.randint(-6, 6)
    minutes = sorted(rnd.randint(8 * 60, 20 * 60 + 50) for _ in range(n))
    if d == 0:
        minutes = [m for m in minutes if m <= now_min - 2]
    for m in minutes:
        op = rnd.choice(OPS)
        picks = {}
        for _ in range(1 if rnd.random() < 0.55 else rnd.choice([2, 2, 3])):
            p = rnd.choices(products, weights)[0]
            q = rnd.choice(p["qtys"]) * 100
            if p["stock"] - q >= 0 and p["id"] not in picks:
                picks[p["id"]] = (p, q)
        if not picks:
            continue
        sid, t = nid(), at(d, m)
        sub = sum(p["price"] * q // 100 for p, q in picks.values())
        disc = (sub * 2 // 100) // 1000 * 1000 if sub > 200000 and rnd.random() < 0.3 else 0
        total = sub - disc
        pay = rnd.choice(PAY)
        void = rnd.random() < 0.012
        put("Sale", {"id": sid, "operatorId": op[0], "operatorName": op[1], "createdAt": t, "subtotal": sub, "discount": disc,
                     "discountReason": "Pelanggan tetap" if disc else None, "total": total,
                     "cashReceived": (total + 9999) // 10000 * 10000 if pay == "Tunai" else total, "paymentMethod": pay,
                     "voidedAt": t + 600_000 if void else None, "voidReason": "Salah input jumlah" if void else None, "voidedBy": op[1] if void else None})
        for p, q in picks.values():
            put("SaleLine", {"id": nid(), "saleId": sid, "productId": p["id"], "productName": p["name"], "quantity": q, "unit": p["unit"],
                             "price": p["price"], "averageCost": p["cost"], "total": p["price"] * q // 100})
            if not void:
                p["stock"] -= q
                put("StockMovement", {"id": nid(), "productId": p["id"], "quantityDelta": -q, "kind": "PENJUALAN", "referenceId": sid, "operatorId": op[0], "createdAt": t})
        if void:
            audit(op, sid, f"Membatalkan penjualan Rp{total:,}".replace(",", ".") + ": salah input jumlah", t + 600_000)
        elif disc:
            audit(op, sid, f"Memberi diskon Rp{disc:,}".replace(",", ".") + " (pelanggan tetap)", t)
    if d in (-21, -14, -6, -2):  # barang masuk berkala untuk barang laku
        for p in products:
            if p["stock"] < p["min"] * 100 * 1.3 and rnd.random() < 0.6 and p["name"] != "Fitting lampu E27":
                q = p["min"] * 2 * 100
                rid, t = nid(), at(d, 10 * 60 + rnd.randint(0, 120))
                p["stock"] += q
                put("StockReceipt", {"id": rid, "productId": p["id"], "quantity": q, "amountPaid": q * p["cost"] // 100, "supplier": "CV Sinar Terang",
                                     "operatorId": "o-rina", "createdAt": t, "priorCost": p["cost"], "reversalReason": None})
                put("StockMovement", {"id": nid(), "productId": p["id"], "quantityDelta": q, "kind": "MASUK", "referenceId": rid, "operatorId": "o-rina", "createdAt": t})
                audit(OPS[0], p["id"], f"Mencatat barang masuk: {p['name']} {q // 100} {'m' if p['unit'] == 'METER' else 'pcs'}", t)

# Servis
CUST = [("Pak Hendra", "0812-7201-1001", "Jl. Yos Sudarso 41"), ("Bu Sari", "0813-6020-1002", "Kel. Pasar Satelit"), ("Andi", "0821-7398-1003", "Perumnas Taba"),
        ("Bu Lina", "0812-7311-1004", "Jl. Garuda 8"), ("Toni", "0812-7590-1005", "Kel. Air Kuti"), ("Bu Eka", "0852-6733-1006", "Jl. Kenanga 12"),
        ("Pak Rudi", "0813-6650-1007", "Simpang Periuk"), ("Rahma", "0821-7366-1008", "Kel. Majapahit"), ("Pak Joni", "0812-7155-1009", "Jl. Bukit Sulap"),
        ("Deni", "0812-7840-1010", "Perum Citra"), ("Bu Wati", "0852-6801-1011", "Jl. Pelita 3"), ("Pak Darmawan", "0813-6711-1012", "Kel. Tanjung Indah"),
        ("Fajar", "0822-8112-1013", "Jl. Sudirman 102"), ("Arif", "0812-7004-1014", "Kel. Ulak Lebar"), ("Yogi", "0821-7720-1015", "Kel. Pelita Jaya"),
        ("Bu Nur", "0813-7799-1016", "Jl. Merdeka 27")]
DEV = [("Kipas angin berdiri", "Tidak berputar, bau hangus"), ("Setrika listrik", "Tidak panas"), ("Amplifier mobil", "Dengung keras, suara hilang"),
       ("Blender 2 tabung", "Pisau macet"), ("Rice cooker 1,8 L", "Nasi tidak matang"), ("Dispenser air", "Air tidak keluar panas"),
       ("Speaker bluetooth", "Bluetooth putus-putus"), ("TV tabung 21\"", "Gambar hilang, suara ada"), ("Kulkas 1 pintu", "Tidak dingin"),
       ("Mesin cuci 2 tabung", "Pengering tidak berputar"), ("Pompa air 125 W", "Pompa tidak menyedot"), ("Speaker aktif 12\"", "Suara pecah di volume tinggi"),
       ("Magic com", "Tidak menghangatkan"), ("Radio tape", "Kaset tidak berputar"), ("TV LED 32\"", "Mati total, lampu siaga berkedip")]
TECH = ["Bayu", "Hasan"]
part = {p["name"]: p for p in products}
# (pelanggan, perangkat, tahap, hari sejak masuk, hari di tahap, harga, suku cadang)
OPEN = [(3, 0, "RECEIVED", 0, 0, None, None), (14, 1, "RECEIVED", 1, 1, None, None), (6, 2, "RECEIVED", 1, 1, None, None), (10, 3, "RECEIVED", 2, 2, None, None),
        (13, 4, "WORKING", 3, 1, None, "Thermostat rice cooker"), (15, 5, "WORKING", 4, 2, None, None), (12, 6, "WORKING", 3, 2, None, None),
        (8, 7, "WORKING", 6, 3, None, "Flyback TV"), (7, 8, "WORKING", 7, 4, None, None), (1, 9, "WORKING", 8, 5, None, "Kapasitor kipas 1,5 µF"),
        (9, 10, "WAITING", 3, 1, 185000, None), (2, 11, "WAITING", 6, 3, 220000, None), (5, 12, "READY", 3, 1, 95000, None),
        (4, 13, "READY", 7, 4, 120000, None), (0, 14, "READY", 15, 9, 175000, "Flyback TV")]
for ci, di, stage, since, inst, price, pname in OPEN:
    tid, (cust, phone, addr), (dev, comp) = nid(), CUST[ci], DEV[di]
    created = at(-since, 9 * 60 + rnd.randint(0, 600))
    changed = at(-inst, 9 * 60 + rnd.randint(0, 500)) if inst else created
    changed = max(changed, created)
    est = price or (None if stage == "RECEIVED" else 50000 + rnd.randint(0, 4) * 25000)
    put("Ticket", {"id": tid, "customer": cust, "phone": phone, "address": addr, "device": dev, "complaint": comp, "createdAt": created, "stage": stage,
                   "technician": "" if stage == "RECEIVED" else TECH[ci % 2], "estimate": est, "approved": price if stage == "READY" else None,
                   "price": price, "cancelled": 0, "cash": None, "pickedAt": None, "revision": 2, "paymentMethod": None, "stageChangedAt": changed})
    op = OPS[1]
    audit(op, tid, f"Menerima servis: {dev} dari {cust}", created)
    if stage != "RECEIVED":
        audit(op, tid, f"Mengubah tahap {dev} menjadi {dict(WORKING='Dikerjakan', WAITING='Menunggu persetujuan', READY='Siap diambil')[stage]}", changed)
    if pname:
        p = part[pname]
        put("RepairPart", {"ticketId": tid, "productId": p["id"], "quantity": 100, "consumed": None, "unitCost": p["cost"]}, tid, p["id"])
# Servis yang sudah diambil (bulan ini dan sebelumnya)
for i in range(26):
    ci, di = rnd.randrange(len(CUST)), rnd.randrange(len(DEV))
    tid, (cust, phone, addr), (dev, comp) = nid(), CUST[ci], DEV[di]
    since = rnd.randint(4, 120)
    created = at(-since, 9 * 60 + rnd.randint(0, 500))
    picked = at(-since + rnd.randint(2, min(since, 6)), 15 * 60 + rnd.randint(0, 300))
    price = rnd.choice([35000, 45000, 60000, 75000, 95000, 120000, 150000, 175000])
    put("Ticket", {"id": tid, "customer": cust, "phone": phone, "address": addr, "device": dev, "complaint": comp, "createdAt": created, "stage": "COLLECTED",
                   "technician": TECH[i % 2], "estimate": price, "approved": price, "price": price, "cancelled": 0, "cash": price, "pickedAt": picked,
                   "revision": 4, "paymentMethod": "Tunai", "stageChangedAt": picked})
    audit(OPS[1], tid, f"Menyerahkan {dev} ke {cust}: Rp{price:,}".replace(",", "."), picked)
for op in OPS:
    audit(op, op[0], "Masuk sebagai petugas", at(0, 7 * 60 + 55 + OPS.index(op) * 7))


def call(url, body, token=None):
    h = {"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})}
    with urllib.request.urlopen(urllib.request.Request(url, json.dumps(body).encode(), h), timeout=30) as r:
        return json.load(r)


def main(base, code):
    token = call(base + "/api/v1/pair", {"code": code, "name": "HP demo"})["token"]
    for i in range(0, len(changes), 500):
        call(base + "/api/v1/sync", {"seq": i // 500 + 1, "changes": changes[i:i + 500]}, token)
    print(f"{len(changes)} perubahan terkirim")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
