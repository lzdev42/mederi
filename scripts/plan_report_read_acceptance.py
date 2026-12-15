#!/usr/bin/env python3
"""计划汇报已读（store/contract/ui）统一验收收集器。

用法: python3 scripts/plan_report_read_acceptance.py <mode> [mode ...]
  mode ∈ { store contract ui }

行为（沿用 scripts/arui_turn_artifacts_acceptance.py 惯例）:
  1. 清该模块旧 JUnit XML（TEST-*.xml）
  2. 删除目标观测文件，跑 ./gradlew <task> --console=plain --no-build-cache --tests <class>
     （--no-build-cache 必需：否则 Gradle 会从构建缓存恢复 JUnit XML 而不真正执行测试，
      观测文件不会重写，验收会拿到陈旧结果）
  3. 校验观测文件 mtime ≥ 本次启动时间；存在且新鲜则并入输出，
     缺失/陈旧则输出 collector_missing_observations=1
  4. ui 模式额外串行跑四类回归（各自独立 gradle 调用），统计 failures+errors，
     缺失 XML 计 +1，合计写入 REGRESSION_FAILURES

contract/ui 的测试类本子任务尚未落盘：gradle 非零只写 stderr，脚本不崩。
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

# mode → (gradle 任务, 测试类全名, 观测文件相对仓库根路径, JUnit 结果目录)
MODES = {
    "store": (
        ":core:jvmTest",
        "xyz.mederi.plan.PlanReportReadStoreTest",
        "core/build/plan-report-read-store-observations.json",
        "core/build/test-results/jvmTest",
    ),
    "contract": (
        ":app:shared:jvmTest",
        "xyz.mederi.core.contract.PlanReportReadContractTest",
        "app/shared/build/plan-report-read-contract-observations.json",
        "app/shared/build/test-results/jvmTest",
    ),
    "ui": (
        ":app:shared:jvmTest",
        "xyz.mederi.ui.aeroui.ArPlanReportReadPaneTest",
        "app/shared/build/plan-report-read-ui-observations.json",
        "app/shared/build/test-results/jvmTest",
    ),
}

REGRESSION_CLASSES = [
    "xyz.mederi.ui.aeroui.ArProjectPaneExecutingPlansTest",
    "xyz.mederi.ui.aeroui.ProjectPlansUiContractTest",
    "xyz.mederi.ui.aeroui.ArTurnArtifactsResolutionTest",
    "xyz.mederi.ui.aeroui.ArBoardReviewUiTest",
]


def clear_old_xmls(results_dir):
    for path in glob.glob(os.path.join(results_dir, "TEST-*.xml")):
        os.remove(path)


def run_gradle(task, test_class, results_dir):
    """测试类未落盘时 gradle 非零退出（No tests found），只写 stderr。"""
    clear_old_xmls(results_dir)
    cmd = ["./gradlew", task, "--console=plain", "--no-build-cache", "--tests", test_class]
    proc = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
    if proc.returncode != 0:
        sys.stderr.write(f"gradle failed/nonzero ({test_class}):\n")
        sys.stderr.write(proc.stdout[-3000:] + "\n")
        sys.stderr.write(proc.stderr[-2000:] + "\n")
    return proc.returncode


def regression_failures(results_dir):
    """串行跑回归类，累计各自 XML 的 failures+errors（避免同 JVM 混跑抖动）。"""
    total = 0
    for test_class in REGRESSION_CLASSES:
        clear_old_xmls(results_dir)
        run_gradle(":app:shared:jvmTest", test_class, results_dir)
        path = os.path.join(results_dir, f"TEST-{test_class}.xml")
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
        sys.stderr.write("usage: python3 scripts/plan_report_read_acceptance.py <mode> [mode ...]\n")
        sys.stderr.write("  mode ∈ store contract ui\n")
        sys.exit(1)

    output = {}
    for mode in modes:
        task, test_class, observation_rel, results_rel = MODES[mode]
        results_dir = os.path.join(REPO, results_rel)
        clear_old_xmls(results_dir)
        observation = os.path.join(REPO, observation_rel)
        if os.path.exists(observation):
            os.remove(observation)
        started_at = time.time()
        run_gradle(task, test_class, results_dir)
        fresh = os.path.exists(observation) and os.path.getmtime(observation) >= started_at
        if fresh:
            with open(observation, encoding="utf-8") as handle:
                output.update(json.load(handle))
        else:
            sys.stderr.write(f"missing observations: {observation_rel}\n")
            output["collector_missing_observations"] = "1"
        if mode == "ui":
            output["REGRESSION_FAILURES"] = str(regression_failures(results_dir))

    print(json.dumps(output, ensure_ascii=False))


if __name__ == "__main__":
    main()
