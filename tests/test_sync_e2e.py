"""Simulasi antrean sinkron HP: skema Room v7 + trigger antrean yang sama dengan ServerSync.kt.

Dipakai oleh tests/test_admin_server.py (server Rust + Postgres).
"""
import json, os, re, sqlite3, subprocess, sys, tempfile, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = (ROOT / "app/src/main/java/id/ajtelektronik/pos/ServerSync.kt").read_text()
TABLES = []
for m in re.finditer(r'Table\("(\w+)", listOf\(([^)]*)\)(, intKey = true)?(?:, skip = setOf\(([^)]*)\))?\)', SRC):
    TABLES.append((m[1], re.findall(r'"(\w+)"', m[2]), bool(m[3]), set(re.findall(r'"(\w+)"', m[4] or ""))))
assert len(TABLES) == 12, TABLES

def kv(prefix, keys, name):
    return f"'{name}', {prefix}.`{keys[0]}`, " + (f"{prefix}.`{keys[1]}`" if len(keys) > 1 else "NULL")

def install(db):
    db.execute("CREATE TABLE IF NOT EXISTS SyncOutbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, tbl TEXT NOT NULL, k1 TEXT NOT NULL, k2 TEXT)")
    for n, keys, _, _ in TABLES:
        db.execute(f"CREATE TRIGGER IF NOT EXISTS ajt_sync_{n}_ins AFTER INSERT ON `{n}` BEGIN INSERT INTO SyncOutbox(tbl, k1, k2) VALUES ({kv('NEW', keys, n)}); END")
        cond = " OR ".join(f"OLD.`{k}` IS NOT NEW.`{k}`" for k in keys)
        db.execute(f"CREATE TRIGGER IF NOT EXISTS ajt_sync_{n}_upd AFTER UPDATE ON `{n}` BEGIN "
                   f"INSERT INTO SyncOutbox(tbl, k1, k2) SELECT {kv('OLD', keys, n)} WHERE {cond}; "
                   f"INSERT INTO SyncOutbox(tbl, k1, k2) VALUES ({kv('NEW', keys, n)}); END")
        db.execute(f"CREATE TRIGGER IF NOT EXISTS ajt_sync_{n}_del AFTER DELETE ON `{n}` BEGIN INSERT INTO SyncOutbox(tbl, k1, k2) VALUES ({kv('OLD', keys, n)}); END")

def enqueue_all(db):
    for n, keys, _, _ in TABLES:
        db.execute(f"INSERT INTO SyncOutbox(tbl, k1, k2) SELECT {kv('x', keys, n)} FROM `{n}` x")

def read_batch(db):
    rows = db.execute("SELECT seq, tbl, k1, k2 FROM SyncOutbox ORDER BY seq LIMIT 300").fetchall()
    if not rows: return None
    seen = dict.fromkeys((r[1], r[2], r[3]) for r in rows)
    changes = []
    for tbl, k1, k2 in seen:
        _, keys, intkey, skip = next(t for t in TABLES if t[0] == tbl)
        key = [int(k1) if intkey else k1] + ([k2] if k2 is not None else [])
        where = " AND ".join(f"`{k}` = ?" for k in keys)
        cur = db.execute(f"SELECT * FROM `{tbl}` WHERE {where}", [k1] + ([k2] if k2 is not None else []))
        row = cur.fetchone()
        if row is None:
            changes.append({"t": tbl, "op": "d", "k": key})
        else:
            cols = [d[0] for d in cur.description]
            changes.append({"t": tbl, "op": "u", "k": key, "r": {c: v for c, v in zip(cols, row) if c not in skip}})
    return rows[-1][0], changes

def post(url, body, token=None):
    req = urllib.request.Request(url, json.dumps(body).encode(), {"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})})
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.load(r)

def send_all(db, base, token):
    sent = 0
    while (b := read_batch(db)):
        seq, changes = b
        post(base + "/api/v1/sync", {"seq": seq, "changes": changes}, token)
        db.execute("DELETE FROM SyncOutbox WHERE seq <= ?", (seq,)); db.commit()
        sent += len(changes)
    return sent
