#!/usr/bin/env python3
"""Read-only audit of the downloaded TSETMC SQLite snapshot."""
import argparse, json, os, sqlite3
from pathlib import Path

EXPECTED = ["sectors", "instruments", "daily_prices", "client_types",
            "price_adjustments", "share_changes", "sync_meta"]

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", required=True)
    ap.add_argument("--out", default="reports/data_audit.json")
    args = ap.parse_args()
    db = Path(args.db)
    if not db.exists():
        raise SystemExit(f"Database not found: {db}")
    con = sqlite3.connect(f"file:{db.resolve()}?mode=ro", uri=True)
    con.row_factory = sqlite3.Row
    report = {"database_bytes": db.stat().st_size, "tables": {}, "expected_tables": EXPECTED}
    tables = [r[0] for r in con.execute(
        "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")]
    for table in tables:
        cols = [dict(r) for r in con.execute(f'PRAGMA table_info("{table}")')]
        count = con.execute(f'SELECT COUNT(*) FROM "{table}"').fetchone()[0]
        item = {"rows": count, "columns": cols}
        if table in ("daily_prices", "client_types", "price_adjustments"):
            names = {c["name"] for c in cols}
            date_col = next((x for x in ("date", "d_even", "dEven", "trade_date") if x in names), None)
            if date_col:
                item["date_min_max"] = con.execute(
                    f'SELECT MIN("{date_col}"), MAX("{date_col}") FROM "{table}"').fetchone()
                item["date_min_max"] = list(item["date_min_max"])
        report["tables"][table] = item
    report["missing_expected_tables"] = sorted(set(EXPECTED)-set(tables))
    # Small samples help map the actual schema before writing the strategy adapter.
    for table in ("instruments", "daily_prices", "client_types", "price_adjustments"):
        if table in tables:
            report.setdefault("samples", {})[table] = [
                dict(r) for r in con.execute(f'SELECT * FROM "{table}" LIMIT 2')]
    con.close()
    Path(args.out).parent.mkdir(parents=True, exist_ok=True)
    Path(args.out).write_text(json.dumps(report, ensure_ascii=False, indent=2, default=str), encoding="utf-8")
    print(json.dumps({
        "db_bytes": report["database_bytes"],
        "tables": {k:v["rows"] for k,v in report["tables"].items()},
        "missing_expected_tables": report["missing_expected_tables"],
        "report": args.out
    }, ensure_ascii=False, indent=2))

if __name__ == "__main__":
    main()
