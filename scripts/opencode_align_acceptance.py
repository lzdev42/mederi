#!/usr/bin/env python3
"""opencode 对齐工程（plan_187d7aa0）统一验收收集器。

用法: python3 scripts/opencode_align_acceptance.py <suite>
  suite ∈ { st0 st1 st2 st3 st4 st5 st6 }

行为:
  1. 删除 core JUnit XML（防陈旧结果误判）
  2. 运行对应 gradle 过滤测试类（编译含全部 commonTest/jvmTest 源）
  3. 逐测试方法从 JUnit XML 判定 PASS/FAIL（方法含 <failure>/<error> 即 FAIL）
  4. 输出单个 JSON 对象，观测值格式按 suite 模式：
     - count 模式: {"<case-id>": "<pass>/<total> methods PASS"}
       （钉方法总数——这些测试类在本计划后续子任务中不再变动）
     - pin 模式:   {"<case-id>": "<label>: PASS; ...; suite <N> failed"}
       （钉新增测试方法名（必须存在且通过）+ 该测试类零失败；
        st2/st5 共用 MederiOpenAILLMClientTest，pin 不随测试数量增长漂移）
     - full 模式:  {"<case-id>": "<N> failed"}
       （全量 core:jvmTest，只钉失败数）

退出码: 0 = gradle 成功且 XML 存在（观测值由框架比较）; 1 = gradle 失败或 XML 缺失。
"""

import glob
import json
import os
import re
import subprocess
import sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RESULTS_DIR = os.path.join(REPO, "core", "build", "test-results", "jvmTest")

TESTCASE_RE = re.compile(r'<testcase name="([^"]+)"')


def suite_config(suite):
    """每个 suite: case（case ID）、filters（gradle --tests）、mode、pins（pin 模式专用）。"""
    configs = {
        "st0": {
            "case": "AC-1-dump",
            "filters": [
                "xyz.mederi.http.ProviderRetryMetadataTest",
                "xyz.mederi.http.ProviderHttpDumpTest",
            ],
            "mode": "count",
        },
        "st1": {
            "case": "AC-2-max-tokens",
            "filters": [
                "xyz.mederi.provider.infrastructure.koog.KoogParamsBuilderMaxTokensTest",
            ],
            "mode": "count",
        },
        "st2": {
            "case": "AC-3-interleaved",
            "filters": [
                "xyz.mederi.provider.infrastructure.koog.sanitize.MederiOpenAILLMClientTest",
            ],
            "mode": "pin",
            # 钉 ST2 新增测试方法（spec 规定该确切方法名）
            "pins": [("interleaved tool call indices", "interleaved tool call indices")],
        },
        "st3": {
            "case": "AC-4-feedback",
            "filters": [
                "xyz.mederi.koog.ToolCallArgumentsTest",
                "xyz.mederi.browser.BrowserLLMMalformedArgsTest",
            ],
            "mode": "count",
        },
        "st4": {
            "case": "AC-5-classify",
            "filters": [
                "xyz.mederi.provider.infrastructure.koog.retry.ProviderRetryPolicyTest",
            ],
            "mode": "count",
        },
        "st5": {
            "case": "AC-6-store",
            "filters": [
                "xyz.mederi.provider.infrastructure.koog.sanitize.MederiOpenAILLMClientTest",
            ],
            "mode": "pin",
            # 钉 ST5 新增测试方法（spec 规定该确切方法名）
            "pins": [
                ("store false", "store false"),
                ("strict", "strict"),
            ],
        },
        "st6": {
            "case": "AC-7-regression",
            "filters": [],
            "mode": "full",
        },
    }
    return configs.get(suite)


def parse_xml_results(xml_text):
    """逐方法判定：[(method, PASS|FAIL), ...]（含 <failure>/<error> 即 FAIL）。"""
    results = []
    for m in TESTCASE_RE.finditer(xml_text):
        name = re.sub(r"\[jvm\]$", "", m.group(1))
        start = m.end()
        nxt = xml_text.find("<testcase ", start)
        seg = xml_text[start: nxt if nxt != -1 else len(xml_text)]
        results.append((name, "FAIL" if ("<failure" in seg or "<error" in seg) else "PASS"))
    return results


def clear_old_xmls():
    for path in glob.glob(os.path.join(RESULTS_DIR, "TEST-*.xml")):
        os.remove(path)


def run_gradle(filters):
    cmd = ["./gradlew", ":core:jvmTest", "--console=plain"]
    for f in filters:
        cmd += ["--tests", f]
    proc = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
    if proc.returncode != 0:
        sys.stderr.write("gradle failed:\n")
        sys.stderr.write(proc.stdout[-3000:] + "\n")
        sys.stderr.write(proc.stderr[-2000:] + "\n")
        sys.exit(1)


def collect():
    xmls = sorted(glob.glob(os.path.join(RESULTS_DIR, "TEST-*.xml")))
    if not xmls:
        sys.stderr.write("no JUnit XML found after test run\n")
        sys.exit(1)
    results = []
    for path in xmls:
        with open(path, "r", encoding="utf-8") as f:
            results.extend(parse_xml_results(f.read()))
    return results


def main():
    if len(sys.argv) != 2 or suite_config(sys.argv[1]) is None:
        sys.stderr.write("usage: python3 scripts/opencode_align_acceptance.py <suite>\n")
        sys.stderr.write("  suite ∈ st0 st1 st2 st3 st4 st5 st6\n")
        sys.exit(1)
    suite = sys.argv[1]
    config = suite_config(suite)

    clear_old_xmls()
    run_gradle(config["filters"])
    results = collect()

    if config["mode"] == "count":
        total = len(results)
        passed = sum(1 for _, v in results if v == "PASS")
        observation = f"{passed}/{total} methods PASS"
    elif config["mode"] == "pin":
        parts = []
        for label, pattern in config["pins"]:
            matched = [(n, v) for n, v in results if re.search(pattern, n)]
            if not matched:
                verdict = "MISSING"
            elif all(v == "PASS" for _, v in matched):
                verdict = "PASS"
            else:
                verdict = "FAIL"
            parts.append(f"{label}: {verdict}")
        failed = sum(1 for _, v in results if v == "FAIL")
        parts.append(f"suite {failed} failed")
        observation = "; ".join(parts)
    else:  # full
        failed = sum(1 for _, v in results if v == "FAIL")
        observation = f"{failed} failed"

    print(json.dumps({config["case"]: observation}, ensure_ascii=False))


if __name__ == "__main__":
    main()
