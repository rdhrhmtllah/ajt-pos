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


def pack(name, vb, canvas, width, pad, ss=8):
    """Gambar logo 1-bit selebar [width] titik di tengah kanvas [canvas] titik, langsung di ukuran titik printer
    (diambil sampel 8x lalu dibulatkan), jadi tepinya tajam, bukan gambar besar yang diperkecil."""
    s = width / vb[0]
    h = round(vb[1] * s)
    height = pad + h + pad
    big = Image.new("1", (canvas * ss, height * ss), 0)
    for _fill, _eo, cmds in logo(name):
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
    return h, height, "\n".join(f'        "{data[i:i + 100]}" +' for i in range(0, len(data), 100)).rstrip(" +")


def receipt():
    """Logo lengkap AJT hitam (ajt-logo-hitam) 1-bit untuk kepala struk, printer thermal 203 dpi (8 titik/mm).

    Ukuran mengikuti mock struk v8: logo kira-kira 78% lebar area cetak. 58 mm (384 titik): 296 titik = 37 mm,
    di atas minimum brief logo lengkap 35 mm. 80 mm (576 titik): 448 titik = 56 mm. Ruang 4 titik atas dan bawah.
    """
    pad = 4
    h58, height58, data58 = pack("ajt-logo-hitam", LOGO_VB, 384, 296, pad)
    h80, height80, data80 = pack("ajt-logo-hitam", LOGO_VB, 576, 448, pad)
    # Struk ringkas (mock-struk-ringkas-final): logo 45% lebar kertas, 260 dari 576 titik; 58 mm sebanding 174 dari 384.
    hs58, heights58, datas58 = pack("ajt-logo-hitam", LOGO_VB, 384, 174, 0)
    hs80, heights80, datas80 = pack("ajt-logo-hitam", LOGO_VB, 576, 260, 0)
    write(KT / "ReceiptLogo.kt", f'''package id.ajtelektronik.pos

import java.util.Base64

/**
 * Logo lengkap AJT hitam (ajt-logo-hitam brand pack) sebagai gambar 1-bit untuk kepala struk, 203 dpi.
 * 58 mm: kanvas 384 titik, logo 296 x {h58} titik (37 x {h58 / 8:.1f} mm).
 * 80 mm: kanvas 576 titik, logo 448 x {h80} titik (56 x {h80 / 8:.1f} mm).
 * Ruang kosong {pad} titik atas dan bawah. Bit 1 = titik hitam, bit tertinggi = kiri.
 * Versi kecil untuk struk ringkas (45% lebar kertas, tanpa ruang kosong): 58 mm 174 x {hs58}, 80 mm 260 x {hs80} titik.
 * {GENERATED}
 */
internal object ReceiptLogo {{
    private val narrow: ByteArray by lazy {{ Base64.getDecoder().decode(DATA_58) }}
    private val wide: ByteArray by lazy {{ Base64.getDecoder().decode(DATA_80) }}
    private val narrowSmall: ByteArray by lazy {{ Base64.getDecoder().decode(DATA_58_SMALL) }}
    private val wideSmall: ByteArray by lazy {{ Base64.getDecoder().decode(DATA_80_SMALL) }}

    /** Tinggi gambar (titik) untuk printer selebar [dots] titik. */
    fun height(dots: Int, small: Boolean = false): Int =
        if (small) (if (dots >= 576) {heights80} else {heights58}) else if (dots >= 576) {height80} else {height58}

    /** Baris gambar selebar [dots] titik (384 atau 576), logo di tengah. */
    fun raster(dots: Int, small: Boolean = false): ByteArray {{
        require(dots == 384 || dots == 576) {{ "Lebar printer $dots titik" }}
        return (if (small) (if (dots == 576) wideSmall else narrowSmall) else if (dots == 576) wide else narrow).copyOf()
    }}

    private const val DATA_58 =
{data58}

    private const val DATA_80 =
{data80}

    private const val DATA_58_SMALL =
{datas58}

    private const val DATA_80_SMALL =
{datas80}
}}
''')


if __name__ == "__main__":
    android()
    web()
    receipt()
