#!/usr/bin/env bash
# Terbitkan APK AJT POS untuk pembaruan dari dalam aplikasi (Setelan > Pembaruan aplikasi).
#
#   terbitkan-apk.sh FOLDER_BUILD ["catatan singkat"]
#
# FOLDER_BUILD = folder hasil build Gradle (app/build/outputs/apk/debug) yang memuat output-metadata.json
# dan APK yang disebutnya; versionCode dan versionName diambil dari situ, bukan diketik tangan.
# APK harus ditandatangani kunci yang sama dengan aplikasi di HP (build dari laptop yang sama), kalau tidak
# Android menolak memasangnya. Versi lama tetap disimpan di folder, jadi bisa diterbitkan ulang.
set -euo pipefail
DIR="${AJT_APK_DIR:-$HOME/services/ajt-pos-admin/apk}"
src="${1:?Pemakaian: terbitkan-apk.sh FOLDER_BUILD [catatan]}"
notes="${2:-}"
meta="$src/output-metadata.json"
[ -f "$meta" ] || { echo "Tidak ada $meta"; exit 1; }

read -r code name file < <(python3 -I - "$meta" <<'EOF'
import json, sys
m = json.load(open(sys.argv[1]))
e = m["elements"][0]
assert m.get("applicationId") == "id.ajtelektronik.pos", "applicationId bukan AJT POS"
print(e["versionCode"], e["versionName"], e["outputFile"])
EOF
)
apk="$src/$file"
[ -f "$apk" ] || { echo "APK tidak ada: $apk"; exit 1; }
[[ $name =~ ^[0-9A-Za-z._-]+$ ]] || { echo "versionName tidak wajar: $name"; exit 1; }

umask 022; mkdir -p "$DIR"
if [ -f "$DIR/terbaru.json" ]; then
  old=$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["versionCode"])' "$DIR/terbaru.json")
  if [ "$code" -lt "$old" ]; then echo "versionCode $code lebih lama dari yang terbit ($old). Batal."; exit 1; fi
  if [ "$code" -eq "$old" ]; then echo "Peringatan: versionCode $code sama dengan yang terbit; HP yang sudah $code tidak akan memperbarui."; fi
fi

out="ajt-pos-$name-$code.apk"
cp "$apk" "$DIR/$out.part" && mv -f "$DIR/$out.part" "$DIR/$out"
size=$(stat -c %s "$DIR/$out")
sha=$(sha256sum "$DIR/$out" | cut -d' ' -f1)
python3 -I - "$DIR/terbaru.json" "$code" "$name" "$out" "$size" "$sha" "$notes" <<'EOF'
import json, os, sys, time
path, code, name, out, size, sha, notes = sys.argv[1:]
data = {"versionCode": int(code), "versionName": name, "file": out, "size": int(size), "sha256": sha,
        "notes": notes, "publishedAt": int(time.time() * 1000)}
tmp = path + ".part"
with open(tmp, "w") as f:
    json.dump(data, f, ensure_ascii=False, indent=1)
os.replace(tmp, path)
EOF
echo "Terbit: AJT POS $name (build $code), $out, $((size / 1024)) KB"
echo "HP akan melihatnya di Setelan > Pembaruan aplikasi (dicek otomatis saat aplikasi dibuka dan tiap 6 jam)."
