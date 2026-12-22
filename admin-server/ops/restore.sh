#!/usr/bin/env bash
# Pulihkan backup ke database AJT POS. Menghentikan server, membuat backup darurat dulu, lalu mengganti isi database.
# Pemakaian: restore.sh FILE.dump
set -euo pipefail
F="$1"; C=ajt-pos-db; DB=ajt_pos
[ -s "$F" ] || { echo "file tidak ada: $F"; exit 1; }
systemctl --user stop ajt-pos-admin
BACKUP_DIR="$HOME/services/ajt-pos-admin/backup/sebelum-pulih" "$(dirname "$0")/backup.sh"
docker exec "$C" psql -U ajt -d postgres -qc "DROP DATABASE $DB WITH (FORCE)" -c "CREATE DATABASE $DB"
docker exec -i "$C" pg_restore -U ajt -d "$DB" --no-owner --exit-on-error < "$F"
systemctl --user start ajt-pos-admin
echo "dipulihkan dari $F"
