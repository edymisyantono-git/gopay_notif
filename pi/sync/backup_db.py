#!/usr/bin/env python3
"""Daily consistent backup of the UChick shop database (SQLite online backup API, safe while
the server runs). Keeps the newest KEEP copies. Run from cron, e.g.:
  30 23 * * * /usr/bin/python3 /home/admin/gopaysuara/sync/backup_db.py
"""
import datetime
import os
import pathlib
import sqlite3

DB = os.environ.get("SYNC_DB", "/home/admin/gopaysuara/sync/uchick-sync.db")
DIR = pathlib.Path(os.environ.get("BACKUP_DIR", "/home/admin/gopaysuara/backups"))
KEEP = int(os.environ.get("KEEP", 30))

DIR.mkdir(parents=True, exist_ok=True)
dst = DIR / f"uchick-{datetime.datetime.now():%Y%m%d-%H%M}.db"
src = sqlite3.connect(DB)
out = sqlite3.connect(dst)
with out:
    src.backup(out)
out.close()
src.close()
os.chmod(dst, 0o600)
for old in sorted(DIR.glob("uchick-*.db"))[:-KEEP]:
    old.unlink()
print(f"backup {dst} ({dst.stat().st_size} bytes)")
