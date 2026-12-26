"""Gambar pratinjau struk dari byte ESC/POS yang dikirim aplikasi (receipts.json dari ReceiptPreviewExport).

Yang ditafsirkan sama dengan perintah yang dipakai EscPos.kt: ESC @, ESC t, ESC a (rata), ESC E (tebal),
GS ! (tinggi ganda), GS v 0 (gambar raster: logo), LF, ESC J (umpan n titik), ESC d (umpan kertas), GS V (potong).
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

from PIL import Image, ImageDraw, ImageFont

FONT = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf", 20)
CW, CH, LS = 12, 24, 30


def cell(ch, bold):
    im = Image.new("L", (CW + 2, CH), 255)
    d = ImageDraw.Draw(im)
    for dx in ((0, 1) if bold else (0,)):
        d.text((dx, 1), ch, font=FONT, fill=0)
    return im.crop((0, 0, CW, CH))


def emulate(data: bytes, dots: int):
    """Hasil: (gambar, teks polos). Perintah yang tidak dikenal menghentikan proses (supaya tidak diam-diam salah)."""
    img = Image.new("L", (dots, 6000), 255)
    y, i = 6, 0
    align = bold = tall = 0
    line, text_lines, cut = "", [], False

    def flush():
        nonlocal y, line
        h = CH * 2 if tall else CH
        width = len(line) * CW
        x0 = {0: 0, 1: (dots - width) // 2, 2: dots - width}[align]
        for k, ch in enumerate(line):
            if ch != " ":
                c = cell(ch, bold)
                if tall:
                    c = c.resize((CW, CH * 2), Image.NEAREST)
                img.paste(c, (x0 + k * CW, y))
        text_lines.append(" " * (x0 // CW) + line)
        y += LS + (CH if tall else 0)
        line = ""

    while i < len(data):
        b = data[i]
        if b == 0x1B:
            op = data[i + 1]
            if op == 0x40: align = bold = tall = 0; i += 2
            elif op == 0x74: i += 3
            elif op == 0x61: align = data[i + 2]; i += 3
            elif op == 0x45: bold = data[i + 2]; i += 3
            elif op == 0x64: y += LS * data[i + 2]; i += 3
            elif op == 0x4A: y += data[i + 2]; i += 3
            else: raise ValueError(f"ESC {op:#x} di byte {i}")
        elif b == 0x1D:
            op = data[i + 1]
            if op == 0x21: tall = data[i + 2] & 0x0F; i += 3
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
                if not text_lines or text_lines[-1] != "[LOGO AJT]":
                    text_lines.append("[LOGO AJT]")
                i += 8 + xb * rows
            else: raise ValueError(f"GS {op:#x} di byte {i}")
        elif b == 0x0A:
            flush(); i += 1
        elif 0x20 <= b <= 0x7E:
            line += chr(b); i += 1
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
            "Cetak tes": "cetak-tes", "Salinan nota": "salinan-nota", "Nota dibatalkan": "nota-batal"}
    for r in json.loads(src.read_text()):
        if r["name"] not in pick:
            continue
        dots = 576 if r["columns"] >= 48 else 384
        img, text, _ = emulate(base64.b64decode(r["escpos"]), dots)
        base = out / f"{pick[r['name']]}-{r['paper'].replace(' ', '')}-setelan-{r.get('setelan', 'kosong')}"
        on_paper(img.convert("1", dither=Image.NONE).convert("L"), dots).save(base.with_suffix(".png"))
        base.with_suffix(".txt").write_text(text + "\n")
        print(base.name, img.size, f"{r['bytes']} byte")


if __name__ == "__main__":
    main()
