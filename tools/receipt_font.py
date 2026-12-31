"""Huruf struk ringkas: ASCII 32-126 dari DejaVu Sans Mono sebagai gambar 1-bit, ditulis ke ReceiptFont.kt.

Struk ringkas dikirim ke printer sebagai gambar, karena printer thermal murah (contoh: RPP02N) mengabaikan huruf kecil
(ESC M) dan menafsirkan jarak baris (ESC 3) secara berbeda. Huruf ikut aplikasi, jadi hasilnya sama di semua HP.

Pakai:  python3 tools/receipt_font.py   (perlu Pillow dan fonts-dejavu)
"""
import base64
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/src/main/java/id/ajtelektronik/pos/ReceiptFont.kt"
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono%s.ttf"
SS = 8  # render besar lalu dikecilkan, supaya tebal garis bisa diatur lewat ambang
# nama: (berkas, ukuran, lebar sel, tinggi baris, garis dasar, ambang hitam 0-1; kecil = lebih tebal)
FACES = {
    "NORMAL": ("", 18, 11, 22, 17, 0.42),
    "BOLD": ("-Bold", 18, 11, 22, 17, 0.50),
    "SMALL": ("", 15, 9, 17, 13, 0.34),
    "BIG": ("-Bold", 26, 16, 31, 24, 0.50),
}


def face(suffix, size, width, height, base, limit):
    font = ImageFont.truetype(FONT % suffix, size * SS)
    out = bytearray()
    for code in range(32, 127):
        big = Image.new("L", (width * SS, height * SS), 0)
        advance = font.getlength("0")
        ImageDraw.Draw(big).text(((width * SS - advance) / 2, base * SS), chr(code), font=font, fill=255, anchor="ls")
        px = big.resize((width, height), Image.BOX).load()
        for y in range(height):
            bits = 0
            for x in range(width):
                if px[x, y] >= 255 * limit:
                    bits |= 0x8000 >> x
            out += bits.to_bytes(2, "big")
    return base64.b64encode(bytes(out)).decode()


def main():
    parts = []
    for name, (suffix, size, width, height, base, limit) in FACES.items():
        data = face(suffix, size, width, height, base, limit)
        rows = " +\n".join(f'            "{data[i:i + 120]}"' for i in range(0, len(data), 120))
        parts.append(f"        val {name} = ReceiptFont({width}, {height},\n{rows})")
    OUT.write_text('''package id.ajtelektronik.pos

import java.util.Base64

/**
 * Huruf struk ringkas (DejaVu Sans Mono, ASCII 32-126) sebagai gambar 1-bit; [width] x [height] titik per huruf.
 * Tiap baris huruf 2 byte, bit tertinggi = kiri. Dibuat oleh tools/receipt_font.py. Jangan diubah manual.
 */
internal class ReceiptFont private constructor(val width: Int, val height: Int, data: String) {
    private val glyphs: ByteArray by lazy { Base64.getDecoder().decode(data) }

    /** 16 titik (bit tertinggi = kiri) baris ke-[row] dari huruf [char]; huruf di luar ASCII menjadi "?". */
    fun row(char: Char, row: Int): Int {
        val index = (if (char in ' '..'~') char - ' ' else '?' - ' ') * height + row
        return (glyphs[index * 2].toInt() and 0xff shl 8) or (glyphs[index * 2 + 1].toInt() and 0xff)
    }

    companion object {
''' + "\n".join(parts) + "\n    }\n}\n")
    print(OUT, OUT.stat().st_size)


if __name__ == "__main__":
    main()
