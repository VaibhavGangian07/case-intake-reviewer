"""Runs the supplied checker's own value validation (tools/check.py, Catalog.validate) over the parity cases.

Used by CheckerParityTest, and by hand to refresh the recorded verdicts. Standard library only.
check.py is imported, never modified; its main() does not run on import.

    python checker_verdicts.py <repo_root> <catalog.json> <cases.json>           # print verdicts as JSON
    python checker_verdicts.py <repo_root> <catalog.json> <cases.json> --write   # record them in cases.json

Each case holds "raw": the value as JSON text, parsed with json.loads exactly as the checker parses
output files (so 54 and 54.0, NaN and 1e400 keep their Python meaning).
"""
import importlib.util
import json
import sys
from pathlib import Path

repo, catalog_path, cases_path = Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3])
spec = importlib.util.spec_from_file_location("check", repo / "tools" / "check.py")
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)

catalog = check.Catalog(json.loads(catalog_path.read_text(encoding="utf-8")))
cases = json.loads(cases_path.read_text(encoding="utf-8"))
verdicts = []
for case in cases["cases"]:
    reason = catalog.validate(case["field"], json.loads(case["raw"]))
    verdicts.append({"accepted": reason is None, "reason": reason})

if "--write" in sys.argv:
    for case, verdict in zip(cases["cases"], verdicts):
        case["accepted"] = verdict["accepted"]
        case["checker_reason"] = verdict["reason"]
    cases_path.write_text(json.dumps(cases, indent=2, ensure_ascii=True) + "\n", encoding="utf-8")
else:
    json.dump(verdicts, sys.stdout, ensure_ascii=True)
