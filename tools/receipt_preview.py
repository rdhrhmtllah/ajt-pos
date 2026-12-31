"""Gambar pratinjau struk dari byte ESC/POS yang dikirim aplikasi (receipts.json dari ReceiptPreviewExport).

Yang ditafsirkan sama dengan perintah yang dipakai EscPos.kt: ESC @, ESC t, ESC a (rata), ESC E (tebal),
GS ! (tinggi/lebar ganda), GS B (putih di atas hitam), ESC 3 / ESC 2 (jarak baris), GS v 0 (gambar raster: logo), LF, ESC J (umpan n titik), ESC d (umpan kertas), GS V (potong).
Gambar keluaran selebar kertas sungguhan: area cetak (58 mm: 48 mm, 80 mm: 72 mm) di tengah, sisanya tepi kertas
yang memang tidak tercetak printer.
Huruf: Font A printer thermal, sel 12x24 titik, jarak baris 30 titik. 58 mm = 384 titik, 80 mm = 576 titik.
Bentuk huruf printer sungguhan bisa sedikit berbeda; posisi, lebar kolom, dan logo sama dengan data yang dikirim.

Pakai:  python3 tools/receipt_preview.py app/build/receipt-preview/receipts.json FOLDER_KELUARAN
"""
import base64
import json
import sys
from pathlib import Path

from PIL import ImageChops, Image, ImageDraw, ImageFont

FONT = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf", 20)
CW, CH, LS = 12, 24, 30
SCW, SCH = 9, 17  # Font B (ESC M 1)


def cell(ch, bold):
    im = Image.new("L", (CW + 2, CH), 255)
    d = ImageDraw.Draw(im)
    for dx in ((0, 1) if bold else (0,)):
        d.text((dx, 1), ch, font=FONT, fill=0)
    return im.crop((0, 0, CW, CH))


def emulate(data: bytes, dots: int):
    """Hasil: (gambar, teks polos). Perintah yang tidak dikenal menghentikan proses (supaya tidak diam-diam salah)."""
    img = Image.new("L", (dots, 8000), 255)
    y, i = 6, 0
    align = bold = tall = wide = reverse = small = 0
    spacing = None  # None = jarak baris bawaan (30 titik); angka = ESC 3 n
    line, text_lines, cut = [], [], False  # line: daftar (huruf, tebal, tinggi, lebar, terbalik)

    def flush():
        nonlocal y, line
        any_tall = any(t for _, _, t, _, _, _ in line)
        h = CH * 2 if any_tall else CH
        if line and all(sm for *_, sm in line if _[0] != " ") and any(sm for *_, sm in line):
            h = SCH
        cwid = lambda w, sm: SCW if sm else CW * (2 if w else 1)
        width = sum(cwid(w, sm) for _, _, _, w, _, sm in line)
        x = {0: 0, 1: (dots - width) // 2, 2: dots - width}[align]
        shown = ""
        for ch, b, t, w, r, sm in line:
            cw = cwid(w, sm)
            ch_h = SCH if sm else (CH * 2 if t else CH)
            c = cell(ch, b) if ch != " " else Image.new("L", (CW, CH), 255)
            if t or w or sm:
                c = c.resize((cw, ch_h), Image.LANCZOS if sm else Image.NEAREST)
            if r:
                c = c.point(lambda v: 255 - v)
            # Printer termal hanya menambah titik hitam, tidak pernah menghapus: gabung dengan "lebih gelap".
            box = (x, y + h - ch_h, x + c.width, y + h - ch_h + c.height)
            img.paste(ImageChops.darker(img.crop(box), c), box[:2])
            x += cw
            shown += ch + (" " if w else "")
        lead = {0: 0, 1: (dots - width) // 2, 2: dots - width}[align] // CW
        text_lines.append(" " * lead + shown)
        # Seperti printer: dengan ESC 3 n, umpan baris tepat n titik walau huruf lebih tinggi (bisa menimpa).
        y += spacing if spacing is not None else LS + (CH if any_tall else 0)
        line = []

    while i < len(data):
        b = data[i]
        if b == 0x1B:
            op = data[i + 1]
            if op == 0x40: align = bold = tall = wide = reverse = small = 0; spacing = None; i += 2
            elif op == 0x74: i += 3
            elif op == 0x61: align = data[i + 2]; i += 3
            elif op == 0x45: bold = data[i + 2]; i += 3
            elif op == 0x64: y += LS * data[i + 2]; i += 3
            elif op == 0x4A: y += data[i + 2]; i += 3
            elif op == 0x33: spacing = data[i + 2]; i += 3
            elif op == 0x32: spacing = None; i += 2
            elif op == 0x4D: small = data[i + 2] & 1; i += 3
            else: raise ValueError(f"ESC {op:#x} di byte {i}")
        elif b == 0x1D:
            op = data[i + 1]
            if op == 0x21: tall = data[i + 2] & 0x0F; wide = data[i + 2] >> 4; i += 3
            elif op == 0x42: reverse = data[i + 2] & 1; i += 3
            elif op == 0x56: cut = True; i += 3
            elif op == 0x76 and data[i + 2] == 0x30:
                xb = data[i + 4] | data[i + 5] << 8
                rows = data[i + 6] | data[i + 7] << 8
                raster = data[i + 8:i + 8 + xb * rows]
                if xb * 8 > dots:
                    raise ValueError(f"gambar {xb * 8} titik lebih lebar dari kertas {dots}")
                x0 = {0: 0, 1: (dots - xb * 8) // 2, 2: dots - xb * 8}[align]
                px = img.load()
                for r in range(rows):
                    for c in range(xb * 8):
                        if raster[r * xb + c // 8] & (0x80 >> (c % 8)):
                            px[x0 + c, y + r] = 0
                y += rows
                label = "[LOGO AJT]" if rows > 16 else ("=" * (dots // CW) if rows == 7 else ("-" * (dots // CW) if rows == 2 else None))
                if label and (not text_lines or text_lines[-1] != label or label.startswith("=")):
                    text_lines.append(label)
                i += 8 + xb * rows
            else: raise ValueError(f"GS {op:#x} di byte {i}")
        elif b == 0x0A:
            flush(); i += 1
        elif 0x20 <= b <= 0x7E:
            line.append((chr(b), bold, tall, wide, reverse, small)); i += 1
        else:
            raise ValueError(f"byte {b:#x} di {i}")
    return img.crop((0, 0, dots, y + 10)), "\n".join(text_lines), cut


PAPER = {384: 464, 576: 640}  # titik: 58 mm kertas = 58 x 8, 80 mm = 80 x 8


def on_paper(img, dots):
    """Letakkan area cetak di tengah lembar kertas selebar sungguhan, dengan garis tepi tipis."""
    width = PAPER[dots]
    sheet = Image.new("L", (width + 2, img.height + 2), 200)
    sheet.paste(Image.new("L", (width, img.height), 255), (1, 1))
    sheet.paste(img, (1 + (width - dots) // 2, 1))
    return sheet


def main():
    src, out = Path(sys.argv[1]), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    pick = {"Nota dengan diskon, barang meter, nama panjang": "penjualan", "Nota biasa": "penjualan-biasa",
            "Tanda terima servis": "servis-penerimaan", "Bukti pengambilan servis": "servis-pengambilan",
"Salinan nota": "salinan-nota", "Nota dibatalkan": "nota-batal",
            "Belanja dan servis": "gabungan", "Mock ringkas": "mock"}
    kinds = {"Belanja": "belanja", "Servis": "servis", "Keduanya": "keduanya"}
    for kind, slug in kinds.items():
        for length, short in (("pendek", "pendek"), ("sedang", "sedang"), ("panjang", "panjang")):
            pick[f"Cetak tes {kind} {length}"] = f"tes-{slug}-{short}"
    for r in json.loads(src.read_text()):
        if r["name"] not in pick:
            continue
        dots = 576 if r["columns"] >= 48 else 384
        img, text, _ = emulate(base64.b64decode(r["escpos"]), dots)
        gaya = r.get("gaya", "garis")
        prefix = "" if gaya == "garis" else f"{gaya.replace('_', '-')}-"
        base = out / f"{prefix}{pick[r['name']]}-{r['paper'].replace(' ', '')}-setelan-{r.get('setelan', 'kosong')}"
        on_paper(img.convert("1", dither=Image.NONE).convert("L"), dots).save(base.with_suffix(".png"))
        base.with_suffix(".txt").write_text(text + "\n")
        print(base.name, img.size, f"{r['bytes']} byte")


if __name__ == "__main__":
    main()
