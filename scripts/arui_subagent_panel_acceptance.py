#!/usr/bin/env python3
"""ArUI 子代理面板（arui_subagent_panel）统一验收收集器。

用法: python3 scripts/arui_subagent_panel_acceptance.py <mode> [mode ...]
  mode ∈ { st0 st1 st2 st3 st4 st5 }（可多模式参数，一次输出单个 JSON 对象）

行为（沿用 scripts/opencode_align_acceptance.py 结构与惯例）:
  1. 清旧 JUnit XML（防陈旧结果误判）——RESULTS_DIR = app/shared/build/test-results/jvmTest
  2. gradle --tests 过滤跑对应测试类（st5 跑全量 :app:shared:jvmTest）
  3. ElementTree 解析 JUnit XML 统计
  4. 输出单个 JSON 对象:
     - st0-st4: {"<mode>": "<该测试类通过的方法数>"}（字符串化）
     - st5: {"st5_failed": "<全部 XML failures+errors 总和>"}（字符串化）

未落盘的测试类（后续子任务才存在）不算失败：XML 里找不到指定类时输出 "0"，
gradle 提示打到 stderr，不异常退出。

退出码: 0 = 正常完成收集（观测值由框架比较）；用法错误时 1。
"""

import glob
import json
import os
import subprocess
import sys
import xml.etree.ElementTree as ET

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RESULTS_DIR = os.path.join(REPO, "app", "shared", "build", "test-results", "jvmTest")

# st0-st4: 对应 jvmTest 测试类全名（st5 全量无过滤）
SUITE_CLASSES = {
    "st0": "xyz.mederi.ui.aeroui.data.ArSubagentProjectionTest",
    "st1": "xyz.mederi.ui.aeroui.data.ArSubagentObservationTest",
    "st2": "xyz.mederi.ui.aeroui.ArSubagentPanelMviTest",
    "st3": "xyz.mederi.ui.aeroui.ArSubagentPanelUiTest",
    "st4": "xyz.mederi.ui.aeroui.ArSubagentPanelEntryTest",
    "st5": None,
}


def clear_old_xmls():
    for path in glob.glob(os.path.join(RESULTS_DIR, "TEST-*.xml")):
        os.remove(path)


def run_gradle(test_class):
    """跑 gradle；测试类未落盘时 gradle 会非零退出（No tests found）——只打 stderr 提示，不退出。"""
    cmd = ["./gradlew", ":app:shared:jvmTest", "--console=plain"]
    if test_class is not None:
        cmd += ["--tests", test_class]
    proc = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
    if proc.returncode != 0:
        label = test_class or ":app:shared:jvmTest (full)"
        sys.stderr.write(f"gradle failed/nonzero ({label}):\n")
        sys.stderr.write(proc.stdout[-3000:] + "\n")
        sys.stderr.write(proc.stderr[-2000:] + "\n")
    return proc.returncode


def load_suite_stats(test_class):
    """解析指定测试类的 JUnit XML → (tests, failures, errors)；找不到返回 None。

    找不到指定类的 XML = 测试类尚未落盘（后续子任务），由调用方输出 "0"。
    """
    path = os.path.join(RESULTS_DIR, f"TEST-{test_class}.xml")
    if not os.path.exists(path):
        sys.stderr.write(f"no JUnit XML for {test_class} (test class not present yet?)\n")
        return None
    root = ET.parse(path).getroot()
    return (int(root.get("tests", 0)), int(root.get("failures", 0)), int(root.get("errors", 0)))


def load_all_failed():
    """全量 XML 的 failures+errors 求和（st5）；无 XML 时 0。"""
    total = 0
    for path in glob.glob(os.path.join(RESULTS_DIR, "TEST-*.xml")):
        root = ET.parse(path).getroot()
        total += int(root.get("failures", 0)) + int(root.get("errors", 0))
    return total


def main():
    modes = sys.argv[1:]
    if not modes or any(m not in SUITE_CLASSES for m in modes):
        sys.stderr.write("usage: python3 scripts/arui_subagent_panel_acceptance.py <mode> [mode ...]\n")
        sys.stderr.write("  mode ∈ st0 st1 st2 st3 st4 st5\n")
        sys.exit(1)

    # 输出键 = 验收 case ID（st0-st4 → "<mode>-methods"；st5 → "st5-failed"）：
    # 验收框架按 case ID 键取观测标量，键名必须与计划内 case ID 完全一致。
    observations = {}
    for mode in modes:
        test_class = SUITE_CLASSES[mode]
        clear_old_xmls()
        run_gradle(test_class)
        if mode == "st5":
            observations["st5-failed"] = str(load_all_failed())
        else:
            stats = load_suite_stats(test_class)
            if stats is None:
                observations[f"{mode}-methods"] = "0"
            else:
                tests, failures, errors = stats
                observations[f"{mode}-methods"] = str(tests - failures - errors)

    print(json.dumps(observations, ensure_ascii=False))


if __name__ == "__main__":
    main()
