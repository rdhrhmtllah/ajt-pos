"""Offline smoke tests for the shipped v1 DDL, migration SQL and Room stock queries."""
import json
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/id/ajtelektronik/pos"
SCHEMA = ROOT / "app/schemas/id.ajtelektronik.pos.StoreDatabase/1.json"


class RoomSqlTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA foreign_keys=ON")
        schema = json.loads(SCHEMA.read_text())["database"]
        for entity in schema["entities"]:
            for sql in [entity["createSql"], *(i["createSql"] for i in entity.get("indices", []))]:
                self.db.execute(sql.replace("${TABLE_NAME}", entity["tableName"]))
        for sql in schema["setupQueries"]:
            self.db.execute(sql)
        self.db.execute("INSERT INTO Operator VALUES('o','Pemilik uji','salt','hash')")
        self.db.execute("INSERT INTO Product VALUES('p','Kabel','uji','METER',50,30,0,NULL,NULL,NULL)")
        self.db.execute("INSERT INTO StockReceipt VALUES('r','p',1000,300,'Uji','o',1)")
        self.db.execute("INSERT INTO StockMovement VALUES('m','p',1000,'MASUK','r','o',1)")
        self.db.execute("INSERT INTO Sale VALUES('s','o','Pemilik uji',2,50,0,NULL,50,100,'Tunai')")
        self.db.execute("INSERT INTO SaleLine VALUES('l','s','p','Kabel',100,'METER',50,30,50)")
        self.db.execute("INSERT INTO StockMovement VALUES('n','p',-100,'PENJUALAN','s','o',2)")
        self.db.execute("INSERT INTO AuditEvent VALUES('a','o','Pemilik uji','s','Penjualan',2)")
        self.old = {e["tableName"]: self.rows(e["tableName"]) for e in schema["entities"]}
        migration = (SRC / "Repair.kt").read_text(encoding="utf8")
        for sql in re.findall(r'db\.execSQL\("([^"]+)"\)', migration):
            self.db.execute(sql)
        source = (SRC / "StoreDatabase.kt").read_text(encoding="utf8")
        self.queries = re.findall(r'@Query\("""(.*?)"""\)', source, re.S)
        self.assertEqual(2, len(self.queries))

    def rows(self, table):
        return [tuple(r) for r in self.db.execute(f'SELECT * FROM "{table}" ORDER BY rowid')]

    def check_stock(self, physical, reserved):
        for query in self.queries:
            row = self.db.execute(query, {"id": "p"}).fetchone()
            self.assertEqual((physical, reserved), (row["stock"], row["reserved"]))

    def ticket(self, ticket, stage):
        self.db.execute("INSERT INTO Ticket VALUES(?, 'Uji','0800','Alamat','Barang','Keluhan',1,?,'',NULL,NULL,NULL,0,NULL,NULL,0,NULL,NULL)",
                        (ticket, stage))

    def test_migration_preserves_all_v1_rows(self):
        for name, values in self.old.items():
            self.assertEqual(values, [row[:len(values[0])] for row in self.rows(name)] if values else self.rows(name))
        self.check_stock(900, 0)
        self.assertEqual([], self.db.execute("PRAGMA foreign_key_check").fetchall())

    def test_multiple_tickets_and_partial_cancel_do_not_multiply_stock(self):
        self.ticket("a", "WORKING")
        self.ticket("b", "WAITING")
        self.db.executemany("INSERT INTO RepairPart(ticketId,productId,quantity,consumed) VALUES(?,'p',?,NULL)", [("a", 250), ("b", 300)])
        self.check_stock(900, 550)
        self.db.execute("UPDATE RepairPart SET consumed=50 WHERE ticketId='a'")
        self.db.execute("UPDATE Ticket SET cancelled=1, price=0, stage='READY' WHERE id='a'")
        self.check_stock(900, 350)
        self.db.execute("INSERT INTO StockMovement VALUES('svc','p',-50,'SERVIS','a','o',3)")
        self.db.execute("UPDATE Ticket SET stage='COLLECTED' WHERE id='a'")
        self.check_stock(850, 300)

    def test_payment_migration_backfills_only_collected_tickets(self):
        other = sqlite3.connect(":memory:")
        self.addCleanup(other.close)
        migration = (SRC / "Repair.kt").read_text(encoding="utf8")
        v2, v3 = migration.split("val migration2To3")
        for sql in re.findall(r'db\.execSQL\("([^"]+)"\)', v2):
            other.execute(sql)
        for stage in ("READY", "COLLECTED"):
            other.execute("INSERT INTO Ticket VALUES(?, 'Nama','0800','Alamat','Barang','Keluhan',1,?,'',NULL,NULL,100,0,NULL,NULL,0)",
                          (stage, stage))
        for sql in re.findall(r'db\.execSQL\("([^"]+)"\)', v3.split("val migration3To4")[0]):
            other.execute(sql)
        self.assertEqual([("COLLECTED", "Tunai"), ("READY", None)],
                         other.execute("SELECT stage,paymentMethod FROM Ticket ORDER BY stage").fetchall())

    def test_invalid_or_duplicate_part_is_rejected(self):
        self.ticket("a", "WORKING")
        self.db.execute("INSERT INTO RepairPart(ticketId,productId,quantity,consumed) VALUES('a','p',100,NULL)")
        for ticket, product in [("a", "p"), ("missing", "p"), ("a", "missing")]:
            with self.assertRaises(sqlite3.IntegrityError):
                self.db.execute("INSERT INTO RepairPart(ticketId,productId,quantity,consumed) VALUES(?,?,100,NULL)", (ticket, product))
        self.check_stock(900, 100)


if __name__ == "__main__":
    unittest.main()

