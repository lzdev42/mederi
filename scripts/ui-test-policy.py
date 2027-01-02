#!/usr/bin/env python3
# 用途：UI 测试策略检查脚本，按行正则扫描 Kotlin 测试源码并汇总禁用模式/结构断言/交互次数，
# 可选执行指定 gradle TASK 并从 JUnit XML 汇总 tests / failures，供策略契约采集观测数值。
#
# 口径（工作目录 = 仓库根，stdout 只输出一个 JSON 对象，值为字符串形式的整数）：
# - --scope 可重复：目录递归收集 *.kt，文件直接扫描；注释行（strip 后以 //、*、/* 开头）不计入任何 measure。
# - style：几何读数（getUnclippedBoundsInRoot、getBoundsInRoot、boundsInRoot、getBoundsInWindow、boundsInWindow）、
#   像素/截图（toPixelMap、getRGB(、ImageIO.write、toAwtImage）、数值换算（\.value\.roundToInt\(\)、roundToInt\(\)\.toString\(\)）、
#   字面数字串比对（assertEquals\("[0-9]+"）的逐行命中次数，一行多处按次计。
#   豁免：文件内容含字面量 `ui-test-policy: allow-height` 时，该文件不统计「几何读数」这一组正则，其余三组照常统计
#   （供「切语言后高度自适应」这类必须读相对高度的用例使用）。
# - text：仅统计内容含 setContent 的「渲染型」文件（纯逻辑/投影文件豁免）；
#   命中 onNodeWithText(、onAllNodesWithText(、assertTextEquals(、assertTextContains(、hasText(，
#   以及含 assert 的行里出现 .length 或 charCount。
# - violations = style + text（无 --scope 时为 0）。
# - structure：assertExists(、assertCountEquals(、assertDoesNotExist( 出现次数之和。
# - interactions：performClick(、performTextInput(、performKeyInput(、performMouseInput(、performTouchInput(、performScroll( 出现次数之和。
# - tests / failures：仅给定 --gradle 时有效；逐个 TASK 执行 ./gradlew <TASK> [--tests '<FILTER>' ...]，
#   结果目录由 :<path>:jvmTest 推导为 <path 里 : 换成 />/build/test-results/jvmTest，
#   解析 TEST-*.xml 的 <testsuite tests=... failures=... errors=...>，tests 累加 tests，failures 累加 failures + errors；
#   有 --tests 时只统计文件名匹配过滤类名的 XML，目录不存在或无 XML 时均为 0。
# - --clean-sample-key：自检用，在临时目录写入干净样例并复用 scan()，输出其 violations 后清理临时目录。
# 脚本正常跑完一律 exit 0（gradle 失败也只体现在数字里），仅参数错误时 exit 非零并在 stderr 说明。

import argparse
import glob
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

GEOMETRY_PATTERNS = [
    "getUnclippedBoundsInRoot",
    "getBoundsInRoot",
    "boundsInRoot",
    "getBoundsInWindow",
    "boundsInWindow",
]
PIXEL_PATTERNS = [
    "toPixelMap",
    r"getRGB\(",
    r"ImageIO\.write",
    "toAwtImage",
]
NUMERIC_PATTERNS = [
    r"\.value\.roundToInt\(\)",
    r"roundToInt\(\)\.toString\(\)",
]
LITERAL_PATTERNS = [
    r'assertEquals\("[0-9]+"',
]
TEXT_PATTERNS = [
    r"onNodeWithText\(",
    r"onAllNodesWithText\(",
    r"assertTextEquals\(",
    r"assertTextContains\(",
    r"hasText\(",
]
STRUCTURE_PATTERNS = [
    r"assertExists\(",
    r"assertCountEquals\(",
    r"assertDoesNotExist\(",
]
INTERACTION_PATTERNS = [
    r"performClick\(",
    r"performTextInput\(",
    r"performKeyInput\(",
    r"performMouseInput\(",
    r"performTouchInput\(",
    r"performScroll\(",
]

ALLOW_HEIGHT_MARKER = "ui-test-policy: allow-height"
MEASURES = {"violations", "style", "text", "structure", "interactions", "tests", "failures"}


def is_comment_line(line: str) -> bool:
    stripped = line.strip()
    return stripped.startswith("//") or stripped.startswith("*") or stripped.startswith("/*")


def count_patterns(line: str, patterns) -> int:
    return sum(len(re.findall(pattern, line)) for pattern in patterns)


def collect_files(scopes) -> list:
    files = []
    seen = set()
    for scope in scopes or []:
        candidates = []
        if os.path.isdir(scope):
            for root, _dirs, names in os.walk(scope):
                for name in names:
                    if name.endswith(".kt"):
                        candidates.append(os.path.join(root, name))
            candidates.sort()
        else:
            candidates.append(scope)
        for path in candidates:
            normalized = os.path.abspath(path)
            if normalized not in seen:
                seen.add(normalized)
                files.append(normalized)
    return files


def scan(files) -> dict:
    style = 0
    text = 0
    structure = 0
    interactions = 0
    for path in files:
        with open(path, encoding="utf-8", errors="replace") as handle:
            content = handle.read()
        allow_height = ALLOW_HEIGHT_MARKER in content
        render_file = "setContent" in content
        for line in content.splitlines():
            if is_comment_line(line):
                continue
            # style 只在渲染型文件里统计：纯逻辑/契约测试里的数字字面量断言（如 assertEquals("30", cmd["timeout_seconds"])）
            # 是数据值断言，不是界面尺寸测量，否则会把数据断言误判成样式违规。
            if render_file:
                if not allow_height:
                    style += count_patterns(line, GEOMETRY_PATTERNS)
                style += count_patterns(line, PIXEL_PATTERNS)
                style += count_patterns(line, NUMERIC_PATTERNS)
                style += count_patterns(line, LITERAL_PATTERNS)
                text += count_patterns(line, TEXT_PATTERNS)
                if "assert" in line and (".length" in line or "charCount" in line):
                    text += 1
            structure += count_patterns(line, STRUCTURE_PATTERNS)
            interactions += count_patterns(line, INTERACTION_PATTERNS)
    return {
        "style": style,
        "text": text,
        "violations": style + text,
        "structure": structure,
        "interactions": interactions,
    }


def result_dir_for_task(task: str):
    parts = [part for part in task.lstrip(":").split(":") if part]
    if len(parts) < 2:
        return None
    module_path = "/".join(parts[:-1])
    return os.path.join(REPO_ROOT, module_path, "build", "test-results", parts[-1])


def filter_class_names(tests) -> set:
    names = set()
    for test_filter in tests or []:
        parts = [part.strip().replace("*", "") for part in test_filter.split(".") if part.strip()]
        cls = next((part for part in parts if part[:1].isupper()), "")
        if cls:
            names.add(cls)
    return names


def xml_matches_filter(filename: str, names: set) -> bool:
    for cls in names:
        if filename == "TEST-" + cls + ".xml" or filename.endswith("." + cls + ".xml"):
            return True
    return False


def parse_testsuite_attr(attrs: str, name: str) -> int:
    match = re.search(r'\b' + name + r'\s*=\s*"([^"]*)"', attrs)
    if not match or not match.group(1).isdigit():
        return 0
    return int(match.group(1))


def run_gradle(tasks, tests) -> dict:
    total_tests = 0
    total_failures = 0
    filter_args = []
    for test_filter in tests or []:
        filter_args.extend(["--tests", test_filter])
    names = filter_class_names(tests)
    for task in tasks or []:
        result_dir = result_dir_for_task(task)
        # 先清掉上一轮的结果目录：测试编译失败时 gradle 不会写新 XML，
        # 残留的旧 XML 会把失败数读成 0（假绿）。
        if result_dir and os.path.isdir(result_dir):
            shutil.rmtree(result_dir, ignore_errors=True)
        subprocess.run(["./gradlew", task] + filter_args, cwd=REPO_ROOT, capture_output=True)
        if not result_dir or not os.path.isdir(result_dir):
            continue
        for xml_path in sorted(glob.glob(os.path.join(result_dir, "TEST-*.xml"))):
            filename = os.path.basename(xml_path)
            if names and not xml_matches_filter(filename, names):
                continue
            with open(xml_path, encoding="utf-8", errors="replace") as handle:
                content = handle.read()
            suite = re.search(r"<testsuite\b([^>]*)>", content)
            if not suite:
                continue
            attrs = suite.group(1)
            total_tests += parse_testsuite_attr(attrs, "tests")
            total_failures += parse_testsuite_attr(attrs, "failures") + parse_testsuite_attr(attrs, "errors")
    return {"tests": total_tests, "failures": total_failures}


def clean_sample() -> int:
    tmp_dir = tempfile.mkdtemp()
    try:
        sample = (
            "fun sampleCleanTest() {\n"
            "    setContent {\n"
            "        assertExists()\n"
            "        assertCountEquals(1)\n"
            "        performClick()\n"
            "    }\n"
            "}\n"
        )
        path = os.path.join(tmp_dir, "SampleCleanTest.kt")
        with open(path, "w", encoding="utf-8") as handle:
            handle.write(sample)
        return scan([path])["violations"]
    finally:
        shutil.rmtree(tmp_dir, ignore_errors=True)


def main() -> int:
    parser = argparse.ArgumentParser(description="UI 测试策略检查脚本")
    parser.add_argument("--scope", action="append", help="扫描的 Kotlin 文件或目录（可重复）")
    parser.add_argument("--map", action="append", help="caseId=measure（可重复）")
    parser.add_argument("--gradle", action="append", help="gradle TASK（可重复）")
    parser.add_argument("--tests", action="append", help="传给 gradle 的 --tests 过滤（可重复）")
    parser.add_argument("--clean-sample-key", help="干净样例自检结果的输出键")
    args = parser.parse_args()

    mappings = []
    map_items = []
    for raw in args.map or []:
        # --map 既可重复传，也支持一次传逗号分隔的多项（契约命令用逗号写法）
        map_items.extend(part for part in (piece.strip() for piece in raw.split(",")) if part)
    for item in map_items:
        if "=" not in item:
            print(f"错误：--map 需要 caseId=measure 格式，收到：{item}", file=sys.stderr)
            return 2
        case_id, measure = item.split("=", 1)
        if not case_id or measure not in MEASURES:
            print(f"错误：--map 的 caseId 为空或 measure 不支持：{item}", file=sys.stderr)
            return 2
        mappings.append((case_id, measure))

    for scope in args.scope or []:
        if not os.path.exists(scope):
            print(f"错误：--scope 路径不存在：{scope}", file=sys.stderr)
            return 2
    if args.tests and not args.gradle:
        print("错误：--tests 需要同时提供 --gradle", file=sys.stderr)
        return 2

    files = collect_files(args.scope)
    scanned = scan(files)
    gradle_result = run_gradle(args.gradle, args.tests) if args.gradle else {"tests": 0, "failures": 0}
    metrics = dict(scanned)
    metrics.update(gradle_result)

    output = {case_id: str(int(metrics[measure])) for case_id, measure in mappings}
    if args.clean_sample_key:
        output[args.clean_sample_key] = str(int(clean_sample()))
    print(json.dumps(output, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
