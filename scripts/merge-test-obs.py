#!/usr/bin/env python3
import json, sys, glob, os
d = {}
for p in sorted(glob.glob(os.path.join(sys.argv[1], "*.json"))):
    with open(p, encoding="utf-8") as f:
        d.update(json.load(f))
print(json.dumps(d))
