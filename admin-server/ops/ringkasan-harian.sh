#!/usr/bin/env bash
# Kirim ringkasan toko hari ini ke HP pemilik (notifikasi Turnline). Dijalankan oleh ajt-pos-ringkasan.timer.
# "--coba" hanya mencetak teksnya.
set -uo pipefail
BIN="${AJT_BIN:-$HOME/services/ajt-pos-admin/bin/ajt-admin}"
if ! teks=$("$BIN" ringkasan-harian); then teks="Ringkasan toko hari ini gagal dibuat. Periksa server AJT POS."; gagal=1; fi
if [ "${1:-}" = "--coba" ]; then printf '%s\n' "$teks"; else
  printf '%s\n' "$teks" | BUS_NAMA=elasticlabs/ajt-pos "$HOME/bin/bus" kirim hp selesai - || exit 1
fi
exit "${gagal:-0}"
