#!/usr/bin/env python3
"""Uji data terpusat AJT POS dengan dua klien (HP A dan HP B) terhadap server uji.

Membuktikan: nomor nota/servis dari server tanpa kembar saat dipakai bersamaan, dua klien melihat data yang sama,
tabrakan tidak saling menimpa diam-diam, stok tidak bisa terjual dua kali saat online, izin peran ditegakkan,
kirim ulang aman, dan jalur aplikasi lama (sinkron v1) serta pindah data tidak bisa dipakai melewati izin.
"""
import json, subprocess, sys, threading, time, uuid, urllib.request, urllib.error, collections

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:18798"
KEY = open(sys.argv[2]).read().strip() if len(sys.argv) > 2 else ""
DB = sys.argv[3] if len(sys.argv) > 3 else "ajt_pos_uji"
ok_count = 0
fail = []


def call(method, path, body=None, token=None, sesi=None):
    req = urllib.request.Request(BASE + path, method=method, data=None if body is None else json.dumps(body).encode())
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if sesi:
        req.add_header("X-Sesi", sesi)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def check(name, cond, detail=""):
    global ok_count
    if cond:
        ok_count += 1
        print("  ok   " + name)
    else:
        fail.append(name)
        print("  GAGAL " + name + (" :: " + str(detail) if detail else ""))


def now():
    return int(time.time() * 1000)


class Hp:
    """Klien seperti HP: salinan lokal (state) + bayangan rev resmi, menarik perubahan sejak `since`."""

    def __init__(self, name):
        st, r = call("POST", "/api/v1/daftar", {"key": KEY, "name": name})
        assert st == 200, r
        self.token = r["token"]
        self.id = r["deviceId"]
        self.name = name
        self.since = 0
        self.state = collections.defaultdict(dict)  # tabel -> kunci -> baris
        self.rev = {}
        self.sesi = {}

    def login(self, user, pw):
        st, r = call("POST", "/api/v2/masuk", {"nama": user, "sandi": pw}, self.token)
        if st == 200:
            self.sesi[user] = r["sesi"]
            self.code = r["perangkat"]["kode"]
        return st, r

    def pull(self):
        while True:
            st, r = call("GET", f"/api/v2/tarik?sejak={self.since}&batas=300", token=self.token)
            assert st == 200, r
            for c in r["perubahan"]:
                if "hapus" in c:
                    self.state[c["t"]].pop(tuple(c["hapus"]), None)
                else:
                    row = c["r"]
                    k = key_of(c["t"], row)
                    self.state[c["t"]][k] = row
                    self.rev[(c["t"], k)] = c["rev"]
            self.since = r["sampai"]
            if not r["lagi"]:
                return

    def send(self, events):
        st, r = call("POST", "/api/v2/kirim", {"peristiwa": events}, self.token)
        assert st == 200, (st, r)
        return r["hasil"]


PK = {"RepairPart": ("ticketId", "productId"), "Category": ("name",), "UnitDef": ("code",)}


def key_of(t, row):
    return tuple(str(row[k]) for k in PK.get(t, ("id",)))


def ev(user, changes, offline=False, kind="", approver=""):
    return {"id": str(uuid.uuid4()), "user": user, "createdAt": now(), "offline": offline, "kind": kind, "changes": changes, "approver": approver}


def ins(t, row):
    k = [row[c] for c in PK.get(t, ("id",))]
    return {"t": t, "op": "i", "k": k, "base": 0, "set": row}


def sale_changes(user, product, qty=100, price=1000, discount=0, temp=None):
    sid = str(uuid.uuid4())
    total = price * qty // 100
    sale = {"id": sid, "operatorId": user, "operatorName": user, "createdAt": now(), "subtotal": total, "discount": discount,
            "discountReason": "uji" if discount else None, "total": total - discount, "cashReceived": total - discount,
            "paymentMethod": "TUNAI", "tempNumber": temp}
    line = {"id": str(uuid.uuid4()), "saleId": sid, "productId": product, "productName": "Barang uji", "quantity": qty, "unit": "PCS",
            "price": price, "averageCost": 500, "total": total}
    move = {"id": str(uuid.uuid4()), "productId": product, "quantityDelta": -qty, "kind": "JUAL", "referenceId": sid,
            "operatorId": user, "createdAt": now()}
    return sid, [ins("Sale", sale), ins("SaleLine", line), ins("StockMovement", move)]


def jadikan_hp_lama(hp):
    """HP terdaftar sebelum data terpusat dipasang (hanya di database uji: argumen ke-3, nama harus berakhiran _uji)."""
    assert DB.endswith("_uji"), "hanya untuk database uji"
    subprocess.run(["docker", "exec", "ajt-pos-db", "psql", "-U", "ajt", "-d", DB, "-qc",
                    f"UPDATE devices SET created_at = 0 WHERE id = '{hp.id}'"], check=True)


class Admin:
    """Sesi web admin (cookie)."""

    def __init__(self, user, pw):
        req = urllib.request.Request(BASE + "/api/admin/masuk", data=json.dumps({"nama": user, "sandi": pw}).encode(), method="POST",
                                     headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=60) as r:
            self.cookie = r.headers["Set-Cookie"].split(";")[0]

    def get(self, path):
        req = urllib.request.Request(BASE + path, headers={"Cookie": self.cookie})
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.status, json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            return e.code, {"error": e.read().decode(errors="replace")[:200]}

    def post(self, path, body):
        csrf = self.get("/api/admin/sesi")[1]["csrf"]
        req = urllib.request.Request(BASE + path, data=json.dumps(body).encode(), method="POST",
                                     headers={"Content-Type": "application/json", "Cookie": self.cookie, "x-csrf": csrf})
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.status, json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            return e.code, {"error": e.read().decode(errors="replace")[:200]}


def main():
    print("Server:", BASE)
    a, b = Hp("Klien uji A"), Hp("Klien uji B")
    check("login pemilik-uji di A", a.login("pemilik-uji", "sandi-uji-pemilik")[0] == 200)
    st, r = a.login("kasir1", "sandi-uji-kasir-1")
    check("login kasir1 di A, izin dari server", st == 200 and "jual" in r["akun"]["izin"] and "admin_kelola" not in r["akun"]["izin"], r)
    check("login kasir1 di B", b.login("kasir1", "sandi-uji-kasir-1")[0] == 200)
    check("login teknisi1 di B", b.login("teknisi1", "sandi-uji-teknisi")[0] == 200)
    check("sandi salah ditolak", a.login("kasir1", "salah-sandi-xx")[0] == 401)
    check("kode HP berbeda", a.code != b.code, (a.code, b.code))

    # Barang uji oleh pemilik: stok banyak untuk uji nomor, stok 1 untuk uji rebutan.
    big, one = str(uuid.uuid4()), str(uuid.uuid4())
    prods = []
    for pid, name, stock in [(big, "Uji Kabel Banyak", 100000000), (one, "Uji Baterai Satu", 100)]:
        prods.append(ev("pemilik-uji", [
            ins("Product", {"id": pid, "name": name, "category": "Uji", "unit": "PCS", "price": 1000, "averageCost": 500, "minimum": 0,
                            "barcode": None, "purchaseUnit": None, "purchaseFactor": None}),
            ins("StockMovement", {"id": str(uuid.uuid4()), "productId": pid, "quantityDelta": stock, "kind": "STOK AWAL",
                                  "referenceId": pid, "operatorId": "pemilik-uji", "createdAt": now()})]))
    res = a.send(prods)
    check("pemilik membuat barang", all(x["status"] == "diterima" for x in res), res)

    # 1) Nomor bersamaan: A dan B masing-masing 150 nota sekaligus, dikirim paralel (6 utas).
    print("Nomor nota bersamaan (300 nota, 6 utas, 2 HP)")
    numbers, lock = [], threading.Lock()

    def burst(hp, n):
        for _ in range(n // 10):
            evs = [ev("kasir1", sale_changes("kasir1", big)[1], kind="jual") for _ in range(10)]
            for x in hp.send(evs):
                with lock:
                    numbers.append((x["status"], [y["number"] for y in x.get("nomor", [])]))

    threads = [threading.Thread(target=burst, args=(hp, 50)) for hp in (a, b, a, b, a, b)]
    t0 = time.time()
    [t.start() for t in threads]
    [t.join() for t in threads]
    nums = [n for s, ns in numbers for n in ns]
    check("300 nota diterima", sum(1 for s, _ in numbers if s == "diterima") == 300, collections.Counter(s for s, _ in numbers))
    check("tidak ada nomor kembar", len(nums) == len(set(nums)) == 300, len(set(nums)))
    seq = sorted(int(n.split("-")[2]) for n in nums)
    check("nomor berurutan tanpa lompat (PJ-YYMM-0001..0300)", seq == list(range(seq[0], seq[0] + 300)) and all(n.startswith("PJ-") for n in nums), seq[:3])
    print(f"    ({time.time() - t0:.1f} detik)")

    # 2) Rebutan stok terakhir saat online: A dan B menjual barang stok 1 bersamaan.
    print("Rebutan stok terakhir (online)")
    out = {}

    def sell(hp, tag):
        out[tag] = hp.send([ev("kasir1", sale_changes("kasir1", one)[1], kind="jual")])[0]

    ts = [threading.Thread(target=sell, args=(a, "A")), threading.Thread(target=sell, args=(b, "B"))]
    [t.start() for t in ts]
    [t.join() for t in ts]
    st = sorted(x["status"] for x in out.values())
    check("satu diterima, satu ditolak", st == ["diterima", "ditolak"], out)
    rej = [x for x in out.values() if x["status"] == "ditolak"]
    check("alasan stok jelas", rej and "Stok" in rej[0]["alasan"], rej)
    check("yang ditolak dikembalikan (baris Sale kosong)", rej and any(r["t"] == "Sale" and r["r"] is None for r in rej[0]["baris"]), rej)
    # Offline: diterima dan ditandai stok minus.
    x = b.send([ev("kasir1", sale_changes("kasir1", one, temp=f"S-{b.code}-0001")[1], offline=True, kind="jual")])[0]
    check("jual offline saat stok habis diterima + ditandai minus", x["status"] == "diterima" and x["stokMinus"], x)
    check("nota offline: nomor sementara tersimpan, nomor final PJ", x["nomor"][0]["tempNumber"] == f"S-{b.code}-0001" and x["nomor"][0]["number"].startswith("PJ-"), x)

    # 3) Tabrakan: A dan B sama-sama melihat barang, lalu mengubah harga dari nilai lama yang sama.
    print("Tabrakan dua HP mengubah barang yang sama")
    a.pull(); b.pull()
    k = (big,)
    base_a, base_b = a.rev[("Product", k)], b.rev[("Product", k)]
    up = lambda base, s, w: {"t": "Product", "op": "u", "k": [big], "base": base, "set": s, "was": w}
    r1 = a.send([ev("pemilik-uji", [up(base_a, {"price": 1200}, {"price": 1000})])])[0]
    b.login("pemilik-uji", "sandi-uji-pemilik")
    r2 = b.send([ev("pemilik-uji", [up(base_b, {"price": 1500}, {"price": 1000})])])[0]
    check("A ubah harga diterima", r1["status"] == "diterima", r1)
    check("B ubah harga dari nilai lama ditolak (tidak menimpa diam-diam)", r2["status"] == "ditolak" and "HP lain" in r2["alasan"], r2)
    check("B menerima harga resmi 1200", r2["baris"][0]["r"]["price"] == 1200, r2)
    r3 = b.send([ev("pemilik-uji", [up(base_b, {"name": "Uji Kabel Banyak 2m"}, {"name": "Uji Kabel Banyak"})])])[0]
    check("B ubah kolom lain (nama) digabung", r3["status"] == "diterima" and r3["baris"][0]["r"]["price"] == 1200 and r3["baris"][0]["r"]["name"].endswith("2m"), r3)

    # 4) Izin peran dan kebijakan.
    print("Izin peran (RBAC) dan kebijakan (ABAC)")
    x = b.send([ev("teknisi1", sale_changes("teknisi1", big)[1])])[0]
    check("teknisi tidak boleh jualan", x["status"] == "ditolak" and "izin" in x["alasan"], x)
    x = a.send([ev("kasir1", sale_changes("kasir1", big, price=10000, discount=2000)[1])])[0]
    check("kasir diskon 20% ditolak (batas 10%)", x["status"] == "ditolak" and "10%" in x["alasan"], x)
    x = a.send([ev("kasir1", sale_changes("kasir1", big, price=10000, discount=500)[1])])[0]
    check("kasir diskon 5% diterima", x["status"] == "diterima", x)
    x = a.send([ev("kasir1", sale_changes("kasir1", big, price=10000, discount=2000)[1], approver="pemilik-uji")])[0]
    check("kasir diskon 20% disetujui pemilik (PIN atasan) diterima", x["status"] == "diterima", x)
    x = b.send([ev("teknisi1", sale_changes("teknisi1", big)[1], approver="kasir1")])[0]
    check("teknisi jualan disetujui kasir diterima", x["status"] == "diterima", x)
    x = b.send([ev("kasir1", sale_changes("kasir1", big)[1], approver="orang-asing")])[0]
    check("penyetuju yang tidak dikenal HP ditolak", x["status"] == "ditolak", x)
    x = a.send([ev("orang-asing", sale_changes("orang-asing", big)[1])])[0]
    check("akun yang belum login di HP ini ditolak", x["status"] == "ditolak", x)
    x = a.send([ev("kasir1", [{"t": "StoreProfile", "op": "u", "k": [1], "base": 0, "set": {"storeName": "X"}, "was": {}}])])[0]
    check("setelan toko tidak bisa diubah dari HP", x["status"] == "ditolak" and "web admin" in x["alasan"], x)

    # 4b) Satu akun merangkap teknisi dan kasir lewat peran bawaan.
    admin = Admin("pemilik-uji", "sandi-uji-pemilik")
    st, r = admin.post("/api/admin/pengguna", {"nama": "rangkap-uji", "tampil": "Rangkap Uji", "peran": "teknisi_kasir", "sandi": "sandi-uji-rangkap", "ulang": "sandi-uji-rangkap"})
    check("peran Teknisi + Kasir bisa diberikan ke satu akun", st == 200, (st, r))
    st, r = b.login("rangkap-uji", "sandi-uji-rangkap")
    x = b.send([ev("rangkap-uji", sale_changes("rangkap-uji", big)[1], kind="jual")])[0] if st == 200 else r
    check("akun rangkap boleh jualan", x.get("status") == "diterima", x)
    rt = {"id": str(uuid.uuid4()), "customer": "Pelanggan Uji", "phone": "0800", "address": "", "device": "HP Uji", "complaint": "mati",
          "createdAt": now(), "stage": "RECEIVED", "technician": "", "cancelled": 0, "revision": 0}
    if st == 200:
        b.send([ev("rangkap-uji", [ins("Ticket", rt)])])
        b.pull()
        x = b.send([ev("rangkap-uji", [{"t": "Ticket", "op": "u", "k": [rt["id"]], "base": b.rev[("Ticket", (rt["id"],))],
                                        "set": {"stage": "WORKING", "technician": "Rangkap Uji"}, "was": {"stage": "RECEIVED", "technician": ""}}])])[0]
    check("akun rangkap boleh mengerjakan servis", x.get("status") == "diterima", x)

    # 5) Batal nota ganda: A membatalkan, B membatalkan nota yang sama.
    print("Batal nota dari dua HP")
    sid, ch = sale_changes("kasir1", big)
    a.send([ev("kasir1", ch)])
    a.pull(); b.pull()
    void = lambda hp: {"t": "Sale", "op": "u", "k": [sid], "base": hp.rev[("Sale", (sid,))],
                       "set": {"voidedAt": now(), "voidReason": "salah input", "voidedBy": "kasir1"}, "was": {"voidedAt": None}}
    v1 = a.send([ev("kasir1", [void(a)])])[0]
    v2 = b.send([ev("kasir1", [void(b)])])[0]
    check("batal pertama diterima", v1["status"] == "diterima", v1)
    check("batal kedua ditolak", v2["status"] == "ditolak", v2)

    # 6) Kirim ulang peristiwa yang sama: hasil sama, tidak dobel.
    e = ev("kasir1", sale_changes("kasir1", big)[1])
    x1, x2 = a.send([e])[0], a.send([e])[0]
    check("kirim ulang: nomor sama, tidak dobel", x1["nomor"][0]["number"] == x2["nomor"][0]["number"] and x2["status"] == "diterima", (x1, x2))

    # 7) Tiket servis: nomor SV dari server, tiket lama AJT- tetap.
    t1 = {"id": str(uuid.uuid4()), "customer": "Pelanggan Uji", "phone": "0800", "address": "", "device": "HP Uji", "complaint": "mati",
          "createdAt": now(), "stage": "RECEIVED", "technician": "", "cancelled": 0, "revision": 0, "tempNumber": f"S-{b.code}-0002"}
    x = b.send([ev("teknisi1", [ins("Ticket", t1)])])[0]
    check("tiket baru dapat nomor SV-", x["status"] == "diterima" and x["nomor"][0]["number"].startswith("SV-"), x)

    # 7b) Nomor di struk sementara tetap bisa dilacak setelah nomor resmi terbit.
    print("Pelacakan nomor sementara")
    tag = uuid.uuid4().hex[:6].upper()
    printed, online, late = f"S-{b.code}-{tag}1", f"S-{b.code}-{tag}2", f"S-{b.code}-{tag}3"
    sid, ch = sale_changes("kasir1", big, temp=printed)
    ch[0]["set"]["tempPrinted"] = 1
    x = b.send([ev("kasir1", ch, offline=True, kind="jual")])[0]
    number = x["nomor"][0]["number"]
    st, r = admin.get("/api/admin/cari-nomor?q=" + printed.lower())
    hit = r.get("sales", [])
    check("web: nota ditemukan dari nomor sementara", st == 200 and [s["id"] for s in hit] == [sid] and hit[0]["number"] == number and hit[0]["temp_number"] == printed and len(hit[0]["lines"]) == 1, (st, r))
    st, r = admin.get("/api/admin/cari-nomor?q=" + number)
    check("web: nota ditemukan dari nomor resmi", st == 200 and r["sales"][0]["id"] == sid, (st, r))
    a.pull()
    check("HP lain menerima nomor sementara dan penanda struk tercetak", a.state["Sale"][(sid,)].get("tempPrinted") == 1 and a.state["Sale"][(sid,)]["tempNumber"] == printed)
    sid2, ch = sale_changes("kasir1", big, temp=online)
    b.send([ev("kasir1", ch, kind="jual")])
    st, r = admin.get(f"/api/admin/transaksi/{sid2}")
    check("web: nota online tidak disebut nota sementara", st == 200 and r["sale"]["temp_number"] == "", (st, r))
    # Struk sementara tercetak saat kiriman sedang berjalan: penanda menyusul, juga untuk tiket dari akun tanpa izin kelola.
    sid3, ch = sale_changes("kasir1", big, temp=late)
    b.send([ev("kasir1", ch, kind="jual")])
    tid = str(uuid.uuid4())
    b.send([ev("kasir1", [ins("Ticket", {"id": tid, "customer": "Pelanggan Uji", "phone": "0800", "address": "", "device": "HP Uji", "complaint": "mati",
        "createdAt": now(), "stage": "RECEIVED", "technician": "", "cancelled": 0, "revision": 0, "tempNumber": late + "T"})])])
    b.pull()
    mark = lambda t, k: ev("kasir1", [{"t": t, "op": "u", "k": [k], "base": b.rev[(t, (k,))], "set": {"tempPrinted": 1}, "was": {"tempPrinted": None}}], offline=True, kind="struk")
    xs = b.send([mark("Sale", sid3), mark("Ticket", tid)])
    st, r = admin.get("/api/admin/cari-nomor?q=" + late)
    check("penanda struk menyusul diterima", all(x["status"] == "diterima" for x in xs) and [s["temp_number"] for s in r.get("sales", [])] == [late], (xs, r))
    check("web: tiket servis ditemukan dari nomor sementara", [t["id"] for t in r.get("tickets", [])] == [tid] and r["tickets"][0]["temp_number"] == late + "T", r)
    st, r = admin.get("/api/admin/cari-nomor?q=%25%25%25")
    check("web: tanda % bukan pencocok semua", st == 200 and r["sales"] == [] and r["tickets"] == [], (st, r))
    st, _ = call("GET", "/api/admin/cari-nomor?q=" + printed)
    check("web: pencarian butuh login", st == 401, st)

    # 8) Jalur sinkron lama (v1): hanya HP lama yang belum pindah. Tidak bisa dipakai melewati login dan izin.
    print("Jalur sinkron lama")
    old = str(uuid.uuid4())
    v1sale = lambda i: {"seq": 1, "changes": [{"t": "Sale", "op": "u", "k": [i], "r": {
        "id": i, "operatorId": "x", "operatorName": "HP lama", "createdAt": now(), "subtotal": 1, "discount": 0, "total": 1,
        "cashReceived": 1, "paymentMethod": "TUNAI"}}]}
    baru, lama = Hp("Klien uji HP baru"), Hp("Klien uji HP lama")
    jadikan_hp_lama(lama)
    st, r = call("POST", "/api/v1/sync", v1sale(str(uuid.uuid4())), baru.token)
    check("HP baru tanpa login ditolak di jalur lama", st == 403 and "Perbarui" in r.get("error", ""), (st, r))
    st, r = call("POST", "/api/v1/sync", v1sale(old), lama.token)
    check("HP lama (aplikasi 0.8.x) tetap bisa mengirim", st == 200, (st, r))
    lama.login("kasir1", "sandi-uji-kasir-1")
    st, r = call("POST", "/api/v1/sync", v1sale(old), lama.token)
    check("antrean lama masih diterima sesaat setelah login", st == 200, (st, r))

    # 9) Pindah data lama HP: hanya menambah data dari sebelum pindah, tidak menimpa, tidak bisa untuk data baru.
    print("Pindah data lama")
    a.pull()
    LAMA = 1700000000000
    def barang(name):
        i = str(uuid.uuid4())
        return i, ins("Product", {"id": i, "name": name + " " + i[:6], "category": "Uji", "unit": "PCS", "price": 5, "averageCost": 1, "minimum": 0,
                                  "barcode": None, "purchaseUnit": None, "purchaseFactor": None})
    def nota(at):
        i, ch = sale_changes("kasir1", big)
        ch = ch[:2]
        ch[0]["set"]["createdAt"] = at
        return i, ch
    stale = dict(a.state["Product"][(big,)]); stale["price"] = 1
    newp, cp = barang("Barang lama HP")
    s_old, ch_old = nota(LAMA)
    s_new, ch_new = nota(now() + 3600_000)
    # HP memindahkan nota lama beserta barisnya, dan satu nota bertanggal setelah pindah.
    x = lama.send([ev("kasir1", [ins("Product", stale), cp, ch_old[0], ch_new[0], ch_old[1], ch_new[1]], kind="migrasi")])[0]
    a.pull()
    lines = {r["saleId"] for r in a.state["SaleLine"].values()}
    check("data lama HP lama ditambahkan", x["status"] == "diterima" and (newp,) in a.state["Product"] and (s_old,) in a.state["Sale"] and s_old in lines, x)
    check("tidak menimpa data server", a.state["Product"][(big,)]["price"] == 1200, a.state["Product"][(big,)])
    check("nota baru tidak bisa masuk lewat jalur pindah data", (s_new,) not in a.state["Sale"] and s_new not in lines)
    check("yang dilewati tercatat di log pemilik", any("data lama" in r["description"] and r["_"] for r in
          [dict(v, _=v["referenceId"] == x["id"]) for v in a.state["AuditEvent"].values()]))
    extra = dict(ch_old[1]["set"], id=str(uuid.uuid4()), saleId=sid)
    lama.send([ev("kasir1", [ins("SaleLine", extra)], kind="migrasi")])
    a.pull()
    check("tidak bisa menambah baris ke nota HP lain", (extra["id"],) not in a.state["SaleLine"])
    st, r = call("POST", "/api/v1/sync", v1sale(old), lama.token)
    check("jalur lama tertutup setelah HP pindah", st == 403, (st, r))
    p1, c1 = barang("Selundupan")
    s1, n1 = nota(LAMA)
    b.send([ev("teknisi1", [c1, *n1], kind="migrasi")])
    a.pull()
    check("HP baru dengan akun biasa tidak bisa memakai jalur pindah data", (p1,) not in a.state["Product"] and (s1,) not in a.state["Sale"])
    p2, c2 = barang("Barang HP baru pemilik")
    b.send([ev("pemilik-uji", [c2], kind="migrasi")])
    a.pull()
    check("HP baru dengan akun pemilik boleh memindahkan data lama", (p2,) in a.state["Product"])

    # 9b) Kas toko: cara bayar, DP, uang keluar, retur, dan hitungan laci. Semua angka dibandingkan dengan saldo sistem di web.
    print("Kas, DP, dan retur")
    saldo = lambda: admin.get("/api/admin/kas")[1]["expected"]
    def kas(user, kind, amount, ref=None, note=None, method="Tunai"):
        return ins("CashEntry", {"id": str(uuid.uuid4()), "kind": kind, "amount": amount, "method": method, "referenceId": ref, "note": note,
                                 "operatorId": user, "operatorName": user, "createdAt": now()})
    ok1 = lambda hp, user, ch, **kw: hp.send([ev(user, ch, **kw)])[0]
    x = ok1(a, "kasir1", [ins("CashCount", {"id": str(uuid.uuid4()), "counted": 100000, "expected": 0, "note": None, "operatorId": "kasir1", "operatorName": "kasir1", "createdAt": now()})])
    check("hitungan laci menjadi saldo awal", x["status"] == "diterima" and saldo() == 100000, (x, saldo()))
    time.sleep(0.01)
    s_tunai, ch = sale_changes("kasir1", big, qty=300, price=1000)
    ch[0]["set"].update({"discount": 300, "discountReason": "uji", "total": 2700, "cashReceived": 2700})
    line = ch[1]["set"]["id"]
    ok1(a, "kasir1", ch)
    s_qris, cq = sale_changes("kasir1", big, qty=500, price=1000)
    cq[0]["set"]["paymentMethod"] = "QRIS"
    x = ok1(b, "kasir1", cq)
    check("tunai masuk laci, QRIS tidak", x["status"] == "diterima" and saldo() == 102700, saldo())
    x = ok1(a, "kasir1", [kas("kasir1", "KELUAR", -5000)])
    check("uang keluar tanpa keterangan ditolak", x["status"] == "ditolak" and "keterangan" in x["alasan"], x)
    x = ok1(a, "kasir1", [kas("kasir1", "KELUAR", -5000, note="beli galon")])
    check("uang keluar tercatat", x["status"] == "diterima" and saldo() == 97700, (x, saldo()))
    check("arah uang yang salah ditolak", ok1(a, "kasir1", [kas("kasir1", "KELUAR", 5000, note="x")])["status"] == "ditolak")
    check("teknisi tidak boleh mencatat kas", ok1(b, "teknisi1", [kas("teknisi1", "KELUAR", -1, note="x")])["status"] == "ditolak")

    def retur(sale, line, qty, amount, good=True, reason="Tidak cocok", refund=None, stock=None):
        out = [ins("SaleReturn", {"id": str(uuid.uuid4()), "groupId": str(uuid.uuid4()), "saleId": sale, "saleLineId": line, "productId": big, "productName": "Barang uji",
                                  "quantity": qty, "amount": amount, "resellable": 1 if good else 0, "reason": reason, "operatorId": "kasir1", "operatorName": "kasir1", "createdAt": now()}),
               kas("kasir1", "RETUR", -(amount if refund is None else refund), sale)]
        if stock if stock is not None else good:
            out.append(ins("StockMovement", {"id": str(uuid.uuid4()), "productId": big, "quantityDelta": qty, "kind": "RETUR", "referenceId": sale, "operatorId": "kasir1", "createdAt": now()}))
        return out
    def stok():
        a.pull()
        return sum(m["quantityDelta"] for m in a.state["StockMovement"].values() if m["productId"] == big)
    s0 = stok()
    check("retur tanpa alasan ditolak", ok1(a, "kasir1", retur(s_tunai, line, 100, 900, reason=" "))["status"] == "ditolak")
    check("uang retur melebihi yang dibayar (diskon) ditolak", ok1(a, "kasir1", retur(s_tunai, line, 100, 1000))["status"] == "ditolak")
    check("uang keluar tidak sama dengan nilai retur ditolak", ok1(a, "kasir1", retur(s_tunai, line, 100, 900, refund=2000))["status"] == "ditolak")
    check("barang rusak tidak boleh menambah stok", ok1(a, "kasir1", retur(s_tunai, line, 100, 900, good=False, stock=True))["status"] == "ditolak")
    x = ok1(a, "kasir1", retur(s_tunai, line, 100, 900))
    check("retur sebagian diterima tanpa PIN, stok kembali", x["status"] == "diterima" and stok() == s0 + 100 and saldo() == 96800, (x, saldo()))
    x = ok1(b, "kasir1", retur(s_tunai, line, 100, 900, good=False))
    check("retur barang rusak dari HP lain: uang kembali, stok tetap", x["status"] == "diterima" and stok() == s0 + 100 and saldo() == 95900, (x, saldo()))
    x = ok1(b, "kasir1", retur(s_tunai, line, 200, 1800))
    check("retur melebihi yang dibeli ditolak", x["status"] == "ditolak" and "melebihi" in x["alasan"], x)
    a.pull()
    x = ok1(a, "kasir1", [{"t": "Sale", "op": "u", "k": [s_tunai], "base": a.rev[("Sale", (s_tunai,))], "set": {"voidedAt": now(), "voidReason": "x", "voidedBy": "kasir1"}, "was": {"voidedAt": None}}])
    check("nota yang sudah diretur tidak bisa dibatalkan", x["status"] == "ditolak" and "retur" in x["alasan"], x)
    s_lama, cl = sale_changes("kasir1", big, qty=100, price=1000)
    cl[0]["set"].update({"createdAt": now() - 8 * 86400000, "paymentMethod": "QRIS"})
    ok1(a, "kasir1", cl)
    x = ok1(a, "kasir1", retur(s_lama, cl[1]["set"]["id"], 100, 1000))
    check("retur lewat 7 hari ditolak", x["status"] == "ditolak" and "Batas retur 7 hari" in x["alasan"], x)
    st, r = admin.get(f"/api/admin/transaksi/{s_tunai}")
    check("web: rincian nota memuat retur dan alasannya", len(r["sale"]["returns"]) == 2 and r["sale"]["returns"][0]["reason"] == "Tidak cocok", r)

    tk = str(uuid.uuid4())
    base = saldo()
    x = ok1(a, "kasir1", [ins("Ticket", {"id": tk, "customer": "Pelanggan DP", "phone": "0800", "address": "", "device": "Radio", "complaint": "mati", "createdAt": now(),
        "stage": "READY", "price": 150000, "technician": "", "cancelled": 0, "revision": 0}), kas("kasir1", "DP", 50000, tk)])
    check("DP diterima bersama servis, masuk laci hari itu", x["status"] == "diterima" and saldo() == base + 50000, (x, saldo()))
    st, r = admin.get(f"/api/admin/servis/{tk}")
    check("web: servis menampilkan DP", r["ticket"]["dp"] == 50000, r)
    check("DP kembali melebihi yang diterima ditolak", ok1(a, "kasir1", [kas("kasir1", "DP_KEMBALI", -60000, tk)])["status"] == "ditolak")
    check("uang servis tidak bisa dikembalikan sebelum diambil", ok1(a, "kasir1", [kas("kasir1", "RETUR_SERVIS", -1000, tk, "x")])["status"] == "ditolak")
    a.pull()
    x = ok1(a, "kasir1", [{"t": "Ticket", "op": "u", "k": [tk], "base": a.rev[("Ticket", (tk,))], "set": {"stage": "COLLECTED", "cash": 100000, "pickedAt": now(), "paymentMethod": "Tunai"},
                           "was": {"stage": "READY", "cash": None, "pickedAt": None, "paymentMethod": None}}])
    check("saat diambil hanya sisa bayar yang masuk laci", x["status"] == "diterima" and saldo() == base + 150000, (x, saldo()))
    x = ok1(a, "kasir1", [kas("kasir1", "DP_KEMBALI", -50000, tk)])
    check("DP yang sudah dipakai membayar tidak bisa dikembalikan", x["status"] == "ditolak" and "sudah dipakai" in x["alasan"], x)
    check("cara bayar tak dikenal ditolak", ok1(a, "kasir1", [kas("kasir1", "KELUAR", -1, note="x", method="Utang")])["status"] == "ditolak")
    x = ok1(a, "kasir1", [kas("kasir1", "RETUR_SERVIS", -20000, tk, "masih bunyi")])
    check("pengembalian uang servis", x["status"] == "diterima" and saldo() == base + 130000, (x, saldo()))
    check("pengembalian servis melebihi harga ditolak", ok1(a, "kasir1", [kas("kasir1", "RETUR_SERVIS", -140000, tk, "x")])["status"] == "ditolak")
    tb = str(uuid.uuid4())
    ok1(a, "kasir1", [ins("Ticket", {"id": tb, "customer": "Pelanggan batal", "phone": "0800", "address": "", "device": "TV", "complaint": "mati", "createdAt": now(), "stage": "READY",
        "price": 0, "technician": "", "cancelled": 0, "revision": 0, "warrantyOf": tk}), kas("kasir1", "DP", 30000, tb)])
    x = ok1(a, "kasir1", [kas("kasir1", "DP_KEMBALI", -30000, tb)])
    st, r = admin.get(f"/api/admin/servis/{tb}")
    check("DP dikembalikan penuh dan klaim garansi menunjuk servis asal", x["status"] == "diterima" and r["ticket"]["dp"] == 0 and r["ticket"]["warranty_of"].startswith("SV-") and saldo() == base + 130000, (x, r["ticket"]))
    akhir = saldo()
    x = ok1(b, "kasir1", [ins("CashCount", {"id": str(uuid.uuid4()), "counted": akhir - 2000, "expected": akhir, "note": "kurang", "operatorId": "kasir1", "operatorName": "kasir1", "createdAt": now()})])
    st, r = admin.get("/api/admin/kas")
    check("selisih laci tercatat atas nama petugas", r["days"][0]["counts"][-1]["difference"] == -2000 and r["days"][0]["counts"][-1]["operator"] == "kasir1" and r["days"][0]["status"] == "dihitung" and r["expected"] == akhir - 2000, r["days"][0])
    check("web: uang di luar penjualan tercatat berurutan", {"KELUAR", "DP", "DP_KEMBALI", "RETUR", "RETUR_SERVIS"} <= {e["kind"] for e in r["entries"]}, [e["kind"] for e in r["entries"]][:9])
    a.pull()
    any_entry = next(iter(a.state["CashEntry"]))
    check("catatan kas tidak bisa dihapus", ok1(a, "pemilik-uji", [{"t": "CashEntry", "op": "d", "k": [any_entry[0]], "base": a.rev[("CashEntry", any_entry)]}])["status"] == "ditolak")

    # 9c) Kabar pelanggan: kapan harus dikabari, isi pesan WhatsApp, dan catatan "sudah dikirim" dari web maupun HP.
    print("Kabar pelanggan dan servis lama belum diambil")
    HARI = 86400000
    def siap(phone, hari, price=150000, cancelled=0):
        i = str(uuid.uuid4())
        x = ok1(a, "kasir1", [ins("Ticket", {"id": i, "customer": "Dewi", "phone": phone, "address": "", "device": "Radio", "complaint": "mati", "createdAt": now() - (hari + 1) * HARI,
            "stage": "READY", "stageChangedAt": now() - hari * HARI, "price": price, "technician": "", "cancelled": cancelled, "revision": 0})])
        assert x["status"] == "diterima", x
        return i
    kabar = lambda i: next((x for x in admin.get("/api/admin/kabar")[1].get("items", []) if x["ticket"]["id"] == i), {})
    k_baru, k_lama, k_tua, k_batal = siap("0812-3456-7890", 0), siap("+62 812 3456 7891", 8), siap("0800", 31), siap("081234567892", 1, 0, 1)
    ok1(a, "kasir1", [kas("kasir1", "DP", 50000, k_baru)])
    x = kabar(k_baru)
    check("servis siap langsung perlu dikabari", x.get("jenis") == "siap" and x["wa"] == "6281234567890", x)
    check("isi pesan memuat nomor servis, biaya, DP, dan sisa", x and all(p in x["teks"] for p in ["Dewi", "Radio", x["ticket"]["number"], "Rp150.000", "Rp50.000", "Sisa bayar: Rp100.000"]), x)
    x = kabar(k_lama)
    check("lewat 7 hari menjadi pengingat", x.get("jenis") == "ingat7" and x["hari"] == 8 and x["wa"] == "6281234567891" and "8 hari" in x["teks"], x)
    x = kabar(k_tua)
    check("lewat 30 hari, nomor tidak lengkap tidak diberi tautan", x.get("jenis") == "ingat30" and x["wa"] is None, x)
    x = kabar(k_batal)
    check("servis batal: pesan tanpa biaya", x.get("jenis") == "siap" and "Biaya" not in x["teks"] and "tidak jadi" in x["teks"], x)
    st, r = admin.post(f"/api/admin/servis/{k_baru}/kabar", {})
    x = kabar(k_baru)
    check("ditandai terkirim dari web: tidak ditagih lagi", st == 200 and x["jenis"] is None and x["terakhir"], (st, r, x))
    ok1(b, "kasir1", [ins("AuditEvent", {"id": str(uuid.uuid4()), "operatorId": "kasir1", "operatorName": "kasir1", "referenceId": k_lama,
        "description": f"{k_lama} · Pelanggan dikabari: pengingat 7 hari", "createdAt": now()})])
    check("ditandai terkirim dari HP: tidak ditagih lagi", kabar(k_lama).get("jenis", "x") is None, kabar(k_lama))
    a.pull()
    check("HP menerima catatan kabar dari web", any(v["referenceId"] == k_baru and "Pelanggan dikabari" in v["description"] for v in a.state["AuditEvent"].values()))
    check("kabar untuk servis yang belum siap ditolak", admin.post(f"/api/admin/servis/{tk}/kabar", {})[0] == 400)
    check("daftar kabar butuh login", call("GET", "/api/admin/kabar")[0] == 401)

    # 9d) Saran belanja dari kecepatan jual, dengan pemasok terakhir.
    print("Saran belanja")
    laku = str(uuid.uuid4())
    mv = lambda q, kind, ref: ins("StockMovement", {"id": str(uuid.uuid4()), "productId": laku, "quantityDelta": q, "kind": kind, "referenceId": ref, "operatorId": "pemilik-uji", "createdAt": now()})
    rc = str(uuid.uuid4())
    x = ok1(a, "pemilik-uji", [ins("Product", {"id": laku, "name": "Uji Laku " + laku[:6], "category": "Uji", "unit": "PCS", "price": 1000, "averageCost": 500, "minimum": 0, "barcode": None, "purchaseUnit": None, "purchaseFactor": None}),
        ins("StockReceipt", {"id": rc, "productId": laku, "quantity": 10000, "amountPaid": 50000, "supplier": "Toko Sumber", "operatorId": "pemilik-uji", "createdAt": now(), "priorCost": 0, "reversalReason": None}), mv(10000, "BARANG MASUK", rc)])
    assert x["status"] == "diterima", x
    barang_laku = lambda: next(i for i in admin.get("/api/admin/stok")[1]["items"] if i["id"] == laku)
    check("belum laku: tidak disarankan beli", barang_laku().get("buy") == 0, barang_laku())
    ok1(a, "kasir1", sale_changes("kasir1", laku, qty=7000)[1])
    x = barang_laku()
    check("laku 70 dalam 7 hari, sisa 30: beli 110 dari pemasok terakhir", x.get("sold30") == 7000 and x["buy"] == 11000 and x["supplier"] == "Toko Sumber", x)

    # 10) Dua klien melihat data yang sama.
    a.pull(); b.pull()
    same = all(a.state[t] == b.state[t] for t in set(a.state) | set(b.state))
    check("A dan B melihat data yang sama persis", same)
    check("nota v1 ikut bernomor PJ di salinan B", b.state["Sale"][(old,)]["number"].startswith("PJ-"), b.state["Sale"].get((old,)))
    sales = b.state["Sale"].values()
    allnums = [s["number"] for s in sales]
    check("seluruh nomor nota di server unik", len(allnums) == len(set(allnums)), len(allnums))

    print(f"\n{ok_count} ok, {len(fail)} gagal")
    sys.exit(1 if fail else 0)


if __name__ == "__main__":
    main()
