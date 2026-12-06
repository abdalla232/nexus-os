"""Owner-invoked offline import of a V18 Shrine recording into the strategy lab."""
import argparse
import hashlib
import json
from pathlib import Path

from .engine import DATA, ms
from .ledger import Ledger, encode
from .market import shrine_trade
from .research import MAX_REPLAY_ROWS, experiment


def digest(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def import_v18(ledger, folder):
    raw_market = folder/"paper-market-v18.jsonl"
    raw_health = folder/"stream-v18.log"
    config = json.loads((folder/"dynamic-pools-v72.json").read_text())
    pools = {row["pool"]: row["mint"] for row in config if row.get("verified") is True}
    identity = hashlib.sha256((digest(raw_market)+digest(raw_health)).encode()).hexdigest()
    health = []
    with raw_health.open() as source:
        for line in source:
            if not line.startswith("HEALTH "):
                continue
            row = json.loads(line[7:])
            kind = row["kind"]
            if kind in {"CONNECT", "DISCONNECT", "STOP"}:
                health.append((row["at"], kind, None))
            elif kind == "SUB_ACK" and row.get("ok") is True and row.get("pool") in pools:
                health.append((row["at"], kind, row["pool"]))
            if len(health) > 10000:
                raise ValueError("ARCHIVE_COVERAGE_LIMIT")
    if not health or health[0][1] != "CONNECT":
        raise ValueError("ARCHIVE_COVERAGE")
    end = max(stamp for stamp, _, _ in health)
    inserted = 0
    with ledger.transaction() as db:
        if db.execute("SELECT 1 FROM sessions WHERE id=?", (identity,)).fetchone():
            return identity
        db.execute("INSERT INTO sessions VALUES(?,?,?,?,?,?)",
                   (identity, encode(sorted(set(pools.values()))), "ARCHIVE", health[0][0], "ARCHIVE", end))
        db.executemany("INSERT INTO coverage(session,at_ms,kind,pool) VALUES(?,?,?,?)",
                       [(identity, *row) for row in health])
        with raw_market.open() as source:
            for line_number, line in enumerate(source, 1):
                if line_number > MAX_REPLAY_ROWS or len(line) > 65536:
                    raise ValueError("ARCHIVE_VOLUME")
                row = json.loads(line)
                seen = row.get("availableAt")
                if row.get("source") != "LIVE" or type(seen) is not int or not health[0][0] <= seen <= end:
                    continue
                try:
                    trade = shrine_trade(row, pools, seen, historical=True)
                except ValueError:
                    continue
                inserted += ledger.observe(db, identity, trade)
        if not inserted:
            raise ValueError("ARCHIVE_EMPTY")
    return identity


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording", type=Path)
    parser.add_argument("--database", type=Path, default=DATA/"autotrade.sqlite3")
    args = parser.parse_args()
    ledger = Ledger(args.database)
    session = import_v18(ledger, args.recording)
    result = experiment(ledger, session, ms())
    print(encode(dict(session=session, experiment=result["id"], observed_trades=result["observed_trades"])))


if __name__ == "__main__":
    main()
