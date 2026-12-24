"""Runs the supplied checker's own provenance check (tools/check.py, check_provenance) on one document.

Used by ProvenanceCheckerParityTest. Standard library only; check.py is imported, never modified.

    python checker_provenance.py <repo_root> <document.txt> <output.json>

Reads the document exactly as the checker does (UTF-8, newline="") and prints the per-field results as JSON.
"""
import importlib.util
import json
import sys
from pathlib import Path

repo, doc_path, out_path = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
spec = importlib.util.spec_from_file_location("check", repo / "tools" / "check.py")
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)

with open(doc_path, encoding="utf-8", newline="") as f:
    text = f.read()
out = check.load_json(out_path)
json.dump(check.check_provenance(text, out), sys.stdout, ensure_ascii=True)
