"""Verify observed recovery invariants, reporting all discrepancies together."""
import json
import re
import sys
from pathlib import Path

root = Path(sys.argv[1])
text = ("\n".join((root / name).read_text() for name in ("http.txt", "recovery.txt"))
        if (root / "http.txt").exists() else (root / "summary.txt").read_text())
metrics = [json.loads((root / f"vu{n}.json").read_text()) for n in (2, 4, 12)]
requests = [item for run in metrics for item in run.values() if isinstance(item, dict)]
total = sum(item["count"] for item in requests)
print("HTTP requests", total)
checks = {
    "all 8 APIs complete without unexpected status": len(requests) == 24 and
        all(item["count"] and not item["errorRate"] for item in requests),
    "one notification despite replay": text.count("receipts, notifications, owner 3|1|8") >= 2,
    "no missing or foreign event IDs": bool(re.search(r"outage ID copies (\d+) \d+ \1 0 0 ", text)),
    "no producer payload log": "producer log copies 0 " in text,
    "permanent failure isolated on first attempt": text.count("invalid topic|1|f|InvalidTopicException") == 4,
    "reveal recorded before first ACK timeout": float(re.search(r"stall (\S+)",text)[1]) < 10,
    "no outage transaction sampled": "idle_outbox_seconds " in text and
        not any(float(x) for x in re.findall(r"idle_outbox_seconds (\S+)",text)),
}
if root.name == "fixed":
    checks["34k fixed-work replay"] = total == 34000
if root.name == "m2-audit":
    del checks["no outage transaction sampled"]
    print("SKIP before idle sampling (manual observation only)")
for name, passed in checks.items():
    print("PASS" if passed else "FAIL", name)
sys.exit(int(not all(checks.values())))
