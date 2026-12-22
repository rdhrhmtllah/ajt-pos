#!/usr/bin/env bash
# Pindahkan data server pusat lama (Go + SQLite) ke Postgres. Aman diulang: baris yang sudah ada dilewati.
# Pemakaian: migrate-sqlite.sh PATH_SQLITE   (skema Postgres harus sudah dibuat oleh ajt-admin)
set -euo pipefail
SRC="$1"; PSQL=(docker exec -i ajt-pos-db psql -U ajt -d "${PGDB:-ajt_pos}" -v ON_ERROR_STOP=1 -q)
copy() { # tabel, kolom-sqlite (select), kolom-postgres, konflik
  local t="$1" sel="$2" cols="$3"
  local n; n=$(sqlite3 "$SRC" "SELECT COUNT(*) FROM \"$t\"")
  [ "$n" = 0 ] && { echo "$t: 0"; return; }
  { echo "CREATE TEMP TABLE m (LIKE \"$t\" INCLUDING DEFAULTS); COPY m ($cols) FROM STDIN WITH (FORMAT csv);"
    sqlite3 -csv "$SRC" "SELECT $sel FROM \"$t\""
    echo '\.'
    echo "INSERT INTO \"$t\" ($cols) SELECT $cols FROM m ON CONFLICT DO NOTHING; DROP TABLE m;"; } | "${PSQL[@]}"
  echo "$t: $n"
}
# Pengguna: salt/hash BLOB → BYTEA lewat hex.
n=$(sqlite3 "$SRC" "SELECT COUNT(*) FROM users")
{ echo "CREATE TEMP TABLE m (username TEXT, salt TEXT, hash TEXT, created_at BIGINT); COPY m FROM STDIN WITH (FORMAT csv);"
  sqlite3 -csv "$SRC" "SELECT username, hex(salt), hex(hash), created_at FROM users"
  echo '\.'
  echo "INSERT INTO users SELECT username, decode(salt,'hex'), decode(hash,'hex'), created_at FROM m ON CONFLICT DO NOTHING;"; } | "${PSQL[@]}"
echo "users: $n"
copy devices "id,name,token_hash,created_at,last_sync_at,last_seq,revoked_at" "id,name,token_hash,created_at,last_sync_at,last_seq,revoked_at"
for t in Operator Product StockMovement StockReceipt Sale SaleLine AuditEvent Ticket RepairPart Category UnitDef ReceiptSettings; do
  cols=$(sqlite3 "$SRC" "SELECT group_concat('\"' || name || '\"', ',') FROM pragma_table_info('$t')")
  copy "$t" "$cols" "$cols"
done
