#!/usr/bin/env python3
"""Uji login web admin dari alamat publik (lewat Cloudflare) dan verifikasi dua langkah. Hanya untuk server uji.

    python3 tools/uji_login_publik.py http://127.0.0.1:18798
"""
import base64, hashlib, hmac, json, random, struct, sys, time, urllib.error, urllib.request

BASE = sys.argv[1].rstrip("/")
PUBLIK = "pos.ajt.my.id"
hasil = [0, 0]


def check(name, ok, info=""):
    hasil[0 if ok else 1] += 1
    print(("  ok     " if ok else "  GAGAL  ") + name + ("" if ok else f"  {str(info)[:300]}"))


def totp(secret, step=0):
    key = base64.b32decode(secret)
    d = hmac.new(key, struct.pack(">Q", int(time.time()) // 30 + step), hashlib.sha1).digest()
    o = d[-1] & 15
    return f"{(struct.unpack('>I', d[o:o + 4])[0] & 0x7FFFFFFF) % 1000000:06d}"


class Browser:
    def __init__(self, ip=None):
        self.ip, self.cookie, self.head = ip, "", {}

    def call(self, method, path, body=None):
        h = {"Cookie": self.cookie, "Content-Type": "application/json"}
        if self.ip:
            h |= {"Host": PUBLIK, "Cf-Connecting-Ip": self.ip, "X-Forwarded-Proto": "https", "Origin": f"https://{PUBLIK}"}
        if method == "POST" and path != "masuk":
            h["x-csrf"] = self.call("GET", "sesi")[1].get("csrf", "")
        req = urllib.request.Request(f"{BASE}/api/admin/{path}", method=method, headers=h, data=None if body is None else json.dumps(body).encode())
        try:
            r = urllib.request.urlopen(req, timeout=30)
        except urllib.error.HTTPError as e:
            r = e
        self.head = r.headers
        return r.status, json.loads(r.read() or b"{}")

    def masuk(self, nama, sandi, kode=None):
        r = self.call("POST", "masuk", {"nama": nama, "sandi": sandi} | ({"kode": kode} if kode else {}))
        if r[0] == 200:
            self.cookie = self.head["Set-Cookie"].split(";")[0]
        return r


ip = lambda: f"203.0.{random.randrange(256)}.{random.randrange(1, 255)}"
SANDI = "sandi-uji-web-kuat"
nama = f"web-uji-{int(time.time())}"

admin = Browser()
assert admin.masuk("pemilik-uji", "sandi-uji-pemilik")[0] == 200
admin.call("POST", "pengguna", {"nama": nama, "tampil": "Uji web", "peran": "pemilik", "sandi": SANDI, "ulang": SANDI})
lokal, luar = Browser(), Browser(ip())

import http.client
from urllib.parse import urlsplit


def polos(method, path, skema):
    c = http.client.HTTPConnection(urlsplit(BASE).netloc, timeout=10)
    c.request(method, path, headers={"Host": PUBLIK, "Cf-Connecting-Ip": ip(), "Cf-Visitor": json.dumps({"scheme": skema})})
    r = c.getresponse()
    return r.status, r.headers.get("Location")


check("http tanpa enkripsi dialihkan ke https", polos("GET", "/?a=1", "http") == (308, f"https://{PUBLIK}/?a=1"), polos("GET", "/?a=1", "http"))
check("login lewat http tidak diproses", polos("POST", "/api/admin/masuk", "http")[0] == 308)
check("https tidak dialihkan", polos("GET", "/", "https")[0] == 200)
s, r = luar.masuk(nama, SANDI)
check("publik: sandi saja ditolak sebelum dua langkah aktif", s == 403 and "dua langkah" in r["error"], r)
check("tailscale: masih bisa masuk dengan sandi", lokal.masuk(nama, SANDI)[0] == 200)
luar.cookie = lokal.cookie
check("sesi tanpa dua langkah tidak berlaku di publik", luar.call("GET", "sesi")[0] == 401)

s, r = lokal.call("POST", "dua-langkah/mulai", {})
rahasia = r.get("rahasia", "")
check("mulai: rahasia dan kode QR", s == 200 and len(rahasia) == 32 and r["qr"].startswith("data:image/svg+xml"), r)
check("kode salah tidak mengaktifkan", lokal.call("POST", "dua-langkah/aktifkan", {"kode": "000000"})[0] == 400)
kode = totp(rahasia, -1)
s, r = lokal.call("POST", "dua-langkah/aktifkan", {"kode": kode})
cadangan = r.get("cadangan", [])
check("aktif, dapat 8 kode cadangan", s == 200 and len(set(cadangan)) == 8, r)
check("kode yang sudah dipakai ditolak", luar.masuk(nama, SANDI, kode)[0] == 401)

s, r = luar.masuk(nama, SANDI)
check("publik: sandi benar lalu diminta kode", s == 401 and r.get("perlu_kode") is True and not luar.head.get("Set-Cookie"), r)
s, r = luar.masuk(nama, SANDI, totp(rahasia))
c = luar.head.get("Set-Cookie") or ""
check("publik: sandi + kode berhasil", s == 200, r)
check("cookie publik aman dan berlaku 12 jam", all(x in c for x in ("Secure", "HttpOnly", "SameSite=Strict", "Max-Age=43200")), c)
check("publik: HSTS terpasang", "max-age" in (luar.head.get("Strict-Transport-Security") or ""))
check("publik: panel terbuka", luar.call("GET", "ringkasan")[0] == 200)
check("tailscale juga minta kode setelah aktif", Browser().masuk(nama, SANDI)[1].get("perlu_kode") is True)
for p, b in (("mulai", {}), ("matikan", {"kode": totp(rahasia, 1)}), ("reset", {"nama": "pemilik-uji"})):
    s, r = luar.call("POST", "dua-langkah/" + p, b)
    check(f"publik: {p} dua langkah ditolak", s == 403 and "Tailscale" in r["error"], r)

pakai = Browser(ip())
check("kode cadangan bisa dipakai", pakai.masuk(nama, SANDI, cadangan[0].lower())[0] == 200)
check("kode cadangan hanya sekali", Browser(ip()).masuk(nama, SANDI, cadangan[0])[0] == 401)
s, r = luar.call("GET", "dua-langkah")
check("sisa kode cadangan dan riwayat masuk", r["aktif"] and r["sisa_cadangan"] == 7 and any(x["ip"] == luar.ip for x in r["riwayat"]), r)

s, r = luar.call("POST", "pengguna", {"nama": nama, "sandi": SANDI + "2", "ulang": SANDI + "2"})
check("ganti sandi mengeluarkan perangkat lain, bukan yang dipakai", s == 200 and luar.call("GET", "sesi")[0] == 200 and pakai.call("GET", "sesi")[0] == 401, r)
SANDI += "2"

# Menebak kode dengan sandi yang benar dari banyak alamat IP: akun dikunci di publik.
for _ in range(5):
    Browser(ip()).masuk(nama, SANDI, "000000")
s, r = Browser(ip()).masuk(nama, SANDI, cadangan[1])
check("tebakan kode dikunci walau IP berganti", s == 401 and "Terlalu banyak" in r["error"], r)

korban = nama + "-b"
admin.call("POST", "pengguna", {"nama": korban, "tampil": "Uji", "peran": "pemilik", "sandi": SANDI, "ulang": SANDI})
for _ in range(6):
    s, r = Browser(ip()).masuk(korban, "salah-salah-salah")
check("tebakan sandi dari publik dikunci", "Terlalu banyak" in r["error"], r)
check("kunci publik tidak mengunci tailscale dan HP", Browser().masuk(korban, SANDI)[0] == 200)
nakal = Browser(ip())
for i in range(11):
    s, r = nakal.masuk(f"acak-{nama}-{i}", "salah-salah-salah")
check("satu IP menebak banyak akun dikunci", "Terlalu banyak" in r["error"], r)

s, r = admin.call("POST", "dua-langkah/reset", {"nama": nama})
check("pemilik bisa mereset dua langkah akun lain lewat tailscale", s == 200 and luar.call("GET", "sesi")[0] == 401, r)
for n in (nama, korban):
    admin.call("POST", "pengguna", {"nama": n, "aktif": False})
print(f"\n{hasil[0]} ok, {hasil[1]} gagal")
sys.exit(1 if hasil[1] else 0)
