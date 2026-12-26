#!/usr/bin/env python3
"""ArUI 浏览器 dock / 布局 / 滚动 / 回归 统一验收收集器。

用法: python3 scripts/arui_browser_layout_acceptance.py <mode> [mode ...]
  mode ∈ { open layout scroll mutual regression }

行为（沿用 scripts/browser_open_acceptance.py 惯例）:
  1. 清该模块旧 JUnit XML（TEST-*.xml）
  2. 删除目标观测文件，跑 ./gradlew :app:shared:jvmTest --console=plain --no-build-cache --tests <class>
     （--no-build-cache 必需：否则 Gradle 会从构建缓存恢复 JUnit XML 而不真正执行测试，
      观测文件不会重写，验收会拿到陈旧结果）
  3. 校验观测文件 mtime ≥ 本次启动时间；存在且新鲜则并入输出，
     缺失/陈旧则输出 collector_missing_observations=1
  4. regression 模式串行跑回归类（各自独立 gradle 调用），统计 failures+errors，
     缺失 XML 计 +1，合计写入 regression_failures；并统计 app/shared/build/outputs/ui-verify/
     下本轮 arui- 前缀 PNG 数写 screenshots_taken，架构文档同步篇数写 docs_synced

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
RESULTS_REL = "app/shared/build/test-results/jvmTest"

# mode → (gradle 任务, 测试类全名, 观测文件相对仓库根路径)
# regression 无单一观测文件，在 main 中单独处理。
MODES = {
    "open": (
        ":app:shared:jvmTest",
        "xyz.mederi.ui.aeroui.ArBrowserOpenWiringTest",
        "app/shared/build/arui-browser-open-observations.json",
    ),
    "layout": (
        ":app:shared:jvmTest",
        "xyz.mederi.ui.aeroui.ArOverlayAnchorTest",
        "app/shared/build/arui-layout-observations.json",
    ),
    "scroll": (
        ":app:shared:jvmTest",
        "xyz.mederi.ui.aeroui.ArScrollAreaTest",
        "app/shared/build/arui-scroll-observations.json",
    ),
    "mutual": (
        ":app:shared:jvmTest",
        "xyz.mederi.ui.aeroui.ArPaneCollapseSlideTest",
        "app/shared/build/arui-mutual-observations.json",
    ),
    "regression": (None, None, None),
}

# (gradle 任务, 测试类全名)
# 注：全部类实际包名均为 xyz.mederi.ui.aeroui（非 .contract），按仓库现状登记；
# ArScrollAreaTest 与 ArLayoutScreenshotTest 同样纳入回归，后者产出 ui-verify 截图。
REGRESSION_CLASSES = [
    (":app:shared:jvmTest", "xyz.mederi.ui.aeroui.ArBrowserOpenWiringTest"),
    (":app:shared:jvmTest", "xyz.mederi.ui.aeroui.ArOverlayAnchorTest"),
    (":app:shared:jvmTest", "xyz.mederi.ui.aeroui.ArScrollAreaTest"),
    (":app:shared:jvmTest", "xyz.mederi.ui.aeroui.ArPaneCollapseSlideTest"),
    (":app:shared:jvmTest", "xyz.mederi.ui.aeroui.ArWorkspaceReadGuardTest"),
    (":app:shared:jvmTest", "xyz.mederi.ui.aeroui.ArUiStateDefaultsContractTest"),
    (":app:shared:jvmTest", "xyz.mederi.ui.aeroui.ArLayoutScreenshotTest"),
]

DOCS_SYNCED = [
    "docs/architecture/02-app-shared.md",
    "docs/architecture/04-flows.md",
]

UI_VERIFY_DIR = "app/shared/build/outputs/ui-verify"


def clear_old_xmls(results_dir):
    for path in glob.glob(os.path.join(results_dir, "TEST-*.xml")):
        os.remove(path)


def run_gradle(task, test_class):
    """测试类未落盘时 gradle 非零退出（No tests found），只写 stderr。"""
    results_dir = os.path.join(REPO, RESULTS_REL)
    clear_old_xmls(results_dir)
    cmd = ["./gradlew", task, "--console=plain", "--no-build-cache", "--tests", test_class]
    proc = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
    if proc.returncode != 0:
        sys.stderr.write(f"gradle failed/nonzero ({test_class}):\n")
        sys.stderr.write(proc.stdout[-3000:] + "\n")
        sys.stderr.write(proc.stderr[-2000:] + "\n")
    return proc.returncode


def regression_failures():
    """串行跑回归类，累计各自 XML 的 failures+errors（避免同 JVM 混跑抖动）。"""
    total = 0
    results_dir = os.path.join(REPO, RESULTS_REL)
    for task, test_class in REGRESSION_CLASSES:
        clear_old_xmls(results_dir)
        run_gradle(task, test_class)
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


def screenshots_taken():
    """本轮 ui-verify 产物中 arui- 前缀 PNG 数。"""
    pattern = os.path.join(REPO, UI_VERIFY_DIR, "arui-*.png")
    return len(glob.glob(pattern))


def docs_synced():
    """架构文档中已同步 BROWSER_OPENED 或覆盖层的篇数。"""
    count = 0
    for rel in DOCS_SYNCED:
        path = os.path.join(REPO, rel)
        if os.path.exists(path):
            with open(path, encoding="utf-8") as handle:
                text = handle.read()
                if "BROWSER_OPENED" in text or "覆盖层" in text:
                    count += 1
    return count


def main():
    modes = sys.argv[1:]
    if not modes or any(mode not in MODES for mode in modes):
        sys.stderr.write("usage: python3 scripts/arui_browser_layout_acceptance.py <mode> [mode ...]\n")
        sys.stderr.write("  mode ∈ open layout scroll mutual regression\n")
        sys.exit(1)

    output = {}
    for mode in modes:
        if mode == "regression":
            output["regression_failures"] = str(regression_failures())
            output["screenshots_taken"] = str(screenshots_taken())
            output["docs_synced"] = str(docs_synced())
            continue
        task, test_class, observation_rel = MODES[mode]
        clear_old_xmls(os.path.join(REPO, RESULTS_REL))
        observation = os.path.join(REPO, observation_rel)
        if os.path.exists(observation):
            os.remove(observation)
        started_at = time.time()
        run_gradle(task, test_class)
        fresh = os.path.exists(observation) and os.path.getmtime(observation) >= started_at
        if fresh:
            with open(observation, encoding="utf-8") as handle:
                output.update(json.load(handle))
        else:
            sys.stderr.write(f"missing observations: {observation_rel}\n")
            output["collector_missing_observations"] = "1"
        if mode == "mutual":
            failures = str(regression_failures())
            output["ar_regression_failures_v2"] = failures
            output["ar_regression_failures"] = failures
            if fresh:
                with open(observation, encoding="utf-8") as handle:
                    payload = json.load(handle)
                payload["ar_regression_failures_v2"] = failures
                with open(observation, "w", encoding="utf-8") as handle:
                    json.dump(payload, handle, ensure_ascii=False)

    print(json.dumps(output, ensure_ascii=False))


if __name__ == "__main__":
    main()
