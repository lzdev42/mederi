#!/usr/bin/env python3
"""ArUI 需求详情整窗推入页/轮次产物统一验收收集器。

用法: python3 scripts/arui_turn_artifacts_acceptance.py <mode> [mode ...]
  mode ∈ { detail projection ui resolution }

行为（沿用 scripts/arui_resizable_drawer_acceptance.py 惯例）:
  1. 清旧 JUnit XML（app/shared/build/test-results/jvmTest/TEST-*.xml）
  2. 删除目标观测文件，跑 ./gradlew :app:shared:jvmTest --tests <class> --no-build-cache
     （--no-build-cache 必需：否则 Gradle 会从构建缓存恢复 JUnit XML 而不真正执行测试，
      观测文件不会重写，验收会拿到陈旧结果）
  3. 读取观测文件：存在且比本次运行新则原样输出，缺失/陈旧则输出 collector_missing_observations=1
   4. resolution 额外串行跑七类回归（各自独立 gradle 调用），统计 failures+errors
     写入 REGRESSION_FAILURES

projection/ui/resolution 的测试类本子任务尚未落盘：gradle 非零只写 stderr，脚本不崩。
退出码: 0 = 正常完成收集；用法错误（无参数 / 未知 mode）= 1。
"""

import glob
import json
import os
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RESULTS_DIR = os.path.join(REPO, "app", "shared", "build", "test-results", "jvmTest")

# mode → (jvmTest 测试类全名, 观测文件相对仓库根路径)
MODES = {
    "detail": (
        "xyz.mederi.ui.aeroui.ArRequirementDetailPageContractTest",
        "app/shared/build/arui-detail-page-observations.json",
    ),
    "projection": (
        "xyz.mederi.ui.aeroui.ArTurnArtifactsContractTest",
        "app/shared/build/arui-turn-artifacts-observations.json",
    ),
    "ui": (
        "xyz.mederi.ui.aeroui.ArTurnArtifactsUiTest",
        "app/shared/build/arui-turn-artifacts-ui-observations.json",
    ),
    "resolution": (
        "xyz.mederi.ui.aeroui.ArTurnArtifactsResolutionTest",
        "app/shared/build/arui-turn-artifacts-resolution-observations.json",
    ),
}

REGRESSION_CLASSES = [
    "xyz.mederi.ui.aeroui.ArRequirementDetailPageContractTest",
    "xyz.mederi.ui.aeroui.ArTurnArtifactsContractTest",
    "xyz.mederi.ui.aeroui.ArTurnArtifactsUiTest",
    "xyz.mederi.ui.aeroui.ArBoardReviewUiTest",
    "xyz.mederi.ui.aeroui.ArConversationInteractionsTest",
    "xyz.mederi.ui.aeroui.ProjectPlansUiContractTest",
    "xyz.mederi.ui.aeroui.ArSubagentTimelineTest",
]


def clear_old_xmls():
    for path in glob.glob(os.path.join(RESULTS_DIR, "TEST-*.xml")):
        os.remove(path)


def run_gradle(test_class):
    """测试类未落盘时 gradle 非零退出（No tests found），只写 stderr。"""
    cmd = ["./gradlew", ":app:shared:jvmTest", "--console=plain", "--no-build-cache", "--tests", test_class]
    proc = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
    if proc.returncode != 0:
        sys.stderr.write(f"gradle failed/nonzero ({test_class}):\n")
        sys.stderr.write(proc.stdout[-3000:] + "\n")
        sys.stderr.write(proc.stderr[-2000:] + "\n")
    return proc.returncode


def regression_failures():
    """串行跑回归类，累计各自 XML 的 failures+errors（避免同 JVM 混跑抖动）。"""
    total = 0
    for test_class in REGRESSION_CLASSES:
        clear_old_xmls()
        run_gradle(test_class)
        path = os.path.join(RESULTS_DIR, f"TEST-{test_class}.xml")
        if not os.path.exists(path):
            # 缺 XML = 该类根本没跑成（编译失败 / 无此测试类 / gradle 异常）——
            # 必须计入失败，否则回归会假绿。
            sys.stderr.write(f"no JUnit XML for {test_class} (treated as failure)\n")
            total += 1
            continue
        root = ET.parse(path).getroot()
        total += int(root.get("failures", 0)) + int(root.get("errors", 0))
    return total


def main():
    modes = sys.argv[1:]
    if not modes or any(mode not in MODES for mode in modes):
        sys.stderr.write("usage: python3 scripts/arui_turn_artifacts_acceptance.py <mode> [mode ...]\n")
        sys.stderr.write("  mode ∈ detail projection ui resolution\n")
        sys.exit(1)

    output = {}
    for mode in modes:
        test_class, observation_rel = MODES[mode]
        clear_old_xmls()
        observation = os.path.join(REPO, observation_rel)
        if os.path.exists(observation):
            os.remove(observation)
        started_at = time.time()
        run_gradle(test_class)
        fresh = os.path.exists(observation) and os.path.getmtime(observation) >= started_at - 1
        if fresh:
            with open(observation, encoding="utf-8") as handle:
                output.update(json.load(handle))
        else:
            sys.stderr.write(f"missing observations: {observation_rel}\n")
            output["collector_missing_observations"] = "1"
        if mode == "resolution":
            output["REGRESSION_FAILURES"] = str(regression_failures())

    print(json.dumps(output, ensure_ascii=False))


if __name__ == "__main__":
    main()
