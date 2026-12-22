#!/usr/bin/env bash
# Backup Postgres AJT POS: pg_dump format custom, lalu DIUJI dengan memulihkannya ke database sementara
# dan membandingkan jumlah baris semua tabel. Backup yang gagal uji dihapus dan skrip keluar dengan galat.
# Simpan 30 hari. Pemulihan sungguhan: lihat restore.sh.
set -euo pipefail
DIR="${BACKUP_DIR:-$HOME/services/ajt-pos-admin/backup}"; C=ajt-pos-db; DB="${PGDB:-ajt_pos}"; T=ajt_restore_check
umask 077; mkdir -p "$DIR"
out="$DIR/ajt-pos-$(date +%Y%m%d-%H%M%S).dump"
docker exec "$C" pg_dump -U ajt -d "$DB" -Fc -Z 6 > "$out.part"
mv "$out.part" "$out"
counts() { docker exec "$C" psql -U ajt -d "$1" -tAc "SELECT string_agg(t || '=' || n, ' ' ORDER BY t) FROM (
  SELECT c.relname AS t, (xpath('/row/n/text()', query_to_xml(format('SELECT COUNT(*) AS n FROM %I', c.relname), false, true, '')))[1]::text AS n
  FROM pg_class c JOIN pg_namespace s ON s.oid = c.relnamespace WHERE s.nspname = 'public' AND c.relkind = 'r') x"; }
docker exec "$C" psql -U ajt -d "$DB" -qc "DROP DATABASE IF EXISTS $T" -c "CREATE DATABASE $T"
docker exec -i "$C" pg_restore -U ajt -d "$T" --no-owner --exit-on-error < "$out"
a=$(counts "$DB"); b=$(counts "$T")
docker exec "$C" psql -U ajt -d "$DB" -qc "DROP DATABASE $T"
if [ "$a" != "$b" ]; then echo "UJI PULIH GAGAL: $out"; echo "asli : $a"; echo "pulih: $b"; rm -f "$out"; exit 1; fi
find "$DIR" -name 'ajt-pos-*.dump' -mtime +30 -delete
echo "backup ok + uji pulih ok: $out ($(du -h "$out" | cut -f1)); $b"
