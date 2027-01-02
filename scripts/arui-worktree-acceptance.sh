#!/usr/bin/env bash
# 工作区验收收集器：运行指定测试类，从 jvmTest XML 汇总 ACCEPTANCE_JSON（只输出一行 JSON）。
cd "$(dirname "$0")/.." || exit 0

if [ "$#" -eq 0 ]; then
    echo '{"acceptance_error":"no_test_class"}'
    exit 0
fi

args=(:app:shared:jvmTest)
for cls in "$@"; do
    args+=(--tests "$cls")
done
args+=(--rerun --console=plain)

./gradlew "${args[@]}" > /tmp/arui-wt-gradle.log 2>&1 || true

python3 - "$@" <<'PY'
import html
import json
import re
import sys
from pathlib import Path

merged = {}
silent_classes = []
for cls in sys.argv[1:]:
    path = Path("app/shared/build/test-results/jvmTest/TEST-" + cls + ".xml")
    if not path.exists():
        print(json.dumps({"acceptance_error": "no_result_xml:" + cls}))
        sys.exit(0)
    s = path.read_text(encoding="utf-8", errors="replace")
    if "<failure" in s or "<error" in s:
        print(json.dumps({"acceptance_error": "tests_failed:" + cls}))
        sys.exit(0)
    s = html.unescape(s)
    hits = re.findall(r'ACCEPTANCE_JSON:(\{[^\n]*\})', s)
    if not hits:
        # 纯回归类（只跑不断言输出）不打印 ACCEPTANCE_JSON：绿了就跳过，不当失败
        silent_classes.append(cls)
        continue
    # 一个测试类可含多个 @Test，各自打印一行 ACCEPTANCE_JSON：全部合并（同 key 后者覆盖前者）
    for hit in hits:
        merged.update(json.loads(hit))

if not merged:
    # 一个类都没打出 ACCEPTANCE_JSON：整批没有可比的观测值，按失败报出
    print(json.dumps({"acceptance_error": "no_acceptance_json:" + (silent_classes[0] if silent_classes else "")}))
    sys.exit(0)

print(json.dumps(merged, ensure_ascii=False))
PY
