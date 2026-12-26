"""Buat aset logo AJT untuk aplikasi Android, web admin, dan struk dari SVG resmi brand pack.

Sumber: design/brand/*.svg (disalin apa adanya dari AJT-Brand-Pack, 01-logo dan 02-ikon-aplikasi).
Bentuk, warna, dan proporsi tidak diubah: transformasi miring (skewX) SVG asli dihitung ke koordinat,
karena VectorDrawable Android tidak mengenal skew. Hasilnya diperiksa sama piksel demi piksel dengan SVG asli.

Jalankan dari akar repo:  python3 tools/brand/gen_assets.py
"""
import base64
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw

sys.path.insert(0, str(Path(__file__).parent))
import brand_svg as bs  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "design/brand"
RES = ROOT / "app/src/main/res"
KT = ROOT / "app/src/main/java/id/ajtelektronik/pos"
WEB = ROOT / "design/admin-svelte/src/brand"

LOGO_VB = (682.7, 141)   # logo lengkap: AJT + "Servis Elektronik"
ICON_VB = (404.7, 140)   # huruf AJT saja
DEEP = "#07332F"
GENERATED = "Dibuat oleh tools/brand/gen_assets.py dari design/brand. Jangan diubah manual."


def logo(name):
    return bs.parse((SRC / f"{name}.svg").read_text())


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    print("tulis", path.relative_to(ROOT))


def android():
    letters = logo("ajt-ikon-gelap")  # huruf putih + J kuningan, untuk latar hijau tua

    # Ikon di dalam aplikasi = favicon.svg brand pack: kotak hijau tua sudut 10 + huruf AJT.
    s = min(57.6 / ICON_VB[0], 19.9 / ICON_VB[1])
    ox, oy = 3.2 + (57.6 - ICON_VB[0] * s) / 2, 22 + (19.9 - ICON_VB[1] * s) / 2
    tile = "M10,0H54A10,10 0,0 1,64,10V54A10,10 0,0 1,54,64H10A10,10 0,0 1,0,54V10A10,10 0,0 1,10,0Z"
    write(RES / "drawable/ic_ajt_pos.xml", bs.vector(letters, 64, 64, 48, 48, s, ox, oy, bg=(DEEP, tile),
                                                    comment="Ikon AJT (favicon brand pack). " + GENERATED))

    # Ikon peluncur adaptif: ukuran huruf sama dengan icon-maskable-512.png (lebar 57,8 %, di tengah).
    w = 108 * 296 / 512
    s = w / ICON_VB[0]
    ox, oy = (108 - w) / 2, (108 - ICON_VB[1] * s) / 2
    write(RES / "drawable/ic_launcher_foreground.xml",
          bs.vector(letters, 108, 108, 108, 108, s, ox, oy, comment="Huruf AJT ikon adaptif. " + GENERATED))
    mono = logo("ajt-ikon-gelap")
    write(RES / "drawable/ic_launcher_monochrome.xml",
          bs.vector(mono, 108, 108, 108, 108, s, ox, oy, colors={"#CFA35B": "#FFFFFF"},
                    comment="Ikon bertema Android 13+ (hanya bentuk yang dipakai sistem). " + GENERATED))

    # Logo lengkap untuk layar masuk: utama di latar terang, gelap di latar gelap.
    for name, out in (("ajt-logo-utama", "ajt_logo_utama"), ("ajt-logo-gelap", "ajt_logo_gelap")):
        write(RES / f"drawable/{out}.xml", bs.vector(logo(name), *LOGO_VB, 200, round(200 * LOGO_VB[1] / LOGO_VB[0], 1),
                                                    comment=f"{name}.svg. " + GENERATED, prec=1))  # 0,1 unit = 0,03 dp


def web():
    """Path logo untuk komponen Logo.svelte. Warna lewat token CSS (--logo-*), supaya ikut tema terang/gelap."""
    import json

    def paths(name, roles):
        return json.dumps([{"fill": roles[f.upper()], "evenodd": eo, "d": bs.fmt(c)} for f, eo, c in logo(name)],
                          ensure_ascii=False)
    full = paths("ajt-logo-utama", {"#067A6E": "--logo-at", "#CFA35B": "--logo-j", "#07332F": "--logo-text"})
    mark = paths("ajt-ikon-gelap", {"#FFFFFF": "--logo-mark-at", "#CFA35B": "--logo-j"})
    write(WEB / "logo-paths.js",
          f"// {GENERATED}\n"
          f"export const LOGO_VIEWBOX = '0 0 {LOGO_VB[0]} {LOGO_VB[1]}'\n"
          f"export const LOGO_PATHS = {full}\n"
          f"export const MARK_VIEWBOX = '0 0 {ICON_VB[0]} {ICON_VB[1]}'\n"
          f"export const MARK_PATHS = {mark}\n")


def polygons(cmds, s, ox, oy, steps=12):
    out, cur, last = [], [], None
    for c in cmds:
        if c[0] == "M":
            if cur:
                out.append(cur)
            cur, last = [c[1]], c[1]
        elif c[0] == "L":
            cur.append(c[1]); last = c[1]
        elif c[0] == "Q":
            (cx, cy), (x, y) = c[1], c[2]
            x0, y0 = last
            for i in range(1, steps + 1):
                t = i / steps
                cur.append(((1 - t) ** 2 * x0 + 2 * (1 - t) * t * cx + t * t * x, (1 - t) ** 2 * y0 + 2 * (1 - t) * t * cy + t * t * y))
            last = (x, y)
        elif c[0] == "Z" and cur:
            out.append(cur); cur = []
    if cur:
        out.append(cur)
    return [[(x * s + ox, y * s + oy) for x, y in p] for p in out]


def receipt():
    """Ikon AJT hitam 1-bit untuk kepala struk, printer thermal 203 dpi (8 titik/mm), kanvas 58 mm = 384 titik.

    Lebar ikon 144 titik = 18 mm (minimum brief untuk ikon cetak 12 mm), tinggi 50 titik = 6,2 mm. Ruang kosong
    atas dan bawah seperempat tinggi ikon (12 titik). Digambar langsung dari vektor di ukuran titik printer
    (diambil sampel 8x lalu dibulatkan), jadi tepinya tajam, bukan gambar besar yang diperkecil.
    """
    canvas, width, pad, ss = 384, 144, 12, 8
    s = width / ICON_VB[0]
    h = round(ICON_VB[1] * s)
    height = pad + h + pad
    big = Image.new("1", (canvas * ss, height * ss), 0)
    for _fill, _eo, cmds in logo("ajt-ikon-hitam"):
        layer = Image.new("1", big.size, 0)
        for p in polygons(cmds, s * ss, (canvas - width) / 2 * ss, pad * ss):
            m = Image.new("1", big.size, 0)
            ImageDraw.Draw(m).polygon(p, fill=1)
            layer = ImageChops.logical_xor(layer, m)  # aturan even-odd: lubang huruf A tetap kosong
        big = ImageChops.logical_or(big, layer)
    small = big.convert("L").resize((canvas, height), Image.BOX).point(lambda v: 255 if v >= 128 else 0)
    px = small.load()
    packed = bytearray()
    for y in range(height):
        for xb in range(canvas // 8):
            b = 0
            for bit in range(8):
                if px[xb * 8 + bit, y]:
                    b |= 0x80 >> bit
            packed.append(b)
    data = base64.b64encode(bytes(packed)).decode()
    chunks = "\n".join(f'        "{data[i:i + 100]}" +' for i in range(0, len(data), 100)).rstrip(" +")
    write(KT / "ReceiptLogo.kt", f'''package id.ajtelektronik.pos

import java.util.Base64

/**
 * Ikon AJT hitam (ajt-ikon-hitam brand pack) sebagai gambar 1-bit untuk kepala struk.
 * Lebar kanvas {canvas} titik (58 mm, 203 dpi), ikon {width} x {h} titik ({width / 8:.0f} x {h / 8:.1f} mm),
 * ruang kosong {pad} titik atas dan bawah. Bit 1 = titik hitam, bit tertinggi = kiri.
 * {GENERATED}
 */
internal object ReceiptLogo {{
    const val WIDTH = {canvas}
    const val HEIGHT = {height}
    private const val BYTES_PER_ROW = WIDTH / 8

    private val rows: ByteArray by lazy {{ Base64.getDecoder().decode(DATA) }}

    /** Baris gambar selebar [dots] titik, logo di tengah. */
    fun raster(dots: Int): ByteArray {{
        require(dots >= WIDTH && dots % 8 == 0) {{ "Lebar printer $dots titik" }}
        val rowBytes = dots / 8
        val left = (rowBytes - BYTES_PER_ROW) / 2
        val out = ByteArray(rowBytes * HEIGHT)
        for (y in 0 until HEIGHT) System.arraycopy(rows, y * BYTES_PER_ROW, out, y * rowBytes + left, BYTES_PER_ROW)
        return out
    }}

    private const val DATA =
{chunks}
}}
''')


if __name__ == "__main__":
    android()
    web()
    receipt()
