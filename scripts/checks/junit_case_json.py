#!/usr/bin/env python3
"""从 JUnit XML 的 system-out 中提取 MEDERI_CASES:{...} 并打印为单个 JSON 对象。"""
import glob
import json
import re
import sys

MARKER = "MEDERI_CASES:"

def main() -> int:
    pattern = sys.argv[1] if len(sys.argv) > 1 else ""
    merged = {}
    for path in glob.glob(pattern):
        try:
            text = open(path, encoding="utf-8", errors="replace").read()
        except OSError:
            continue
        for match in re.finditer(re.escape(MARKER) + r"(\{[^\n]*?\})", text):
            try:
                merged.update(json.loads(match.group(1)))
            except json.JSONDecodeError:
                pass
    if not merged:
        print(json.dumps({"error": "no-test-results"}))
        return 0
    print(json.dumps(merged, ensure_ascii=False))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
