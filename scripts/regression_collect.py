#!/usr/bin/env python3
"""全量回归收集：core + app:shared jvmTest，排除已知无关失败（其他会话/其他卡引入），输出观测 JSON。

用法（工作目录 = 仓库根）：
  ./gradlew :core:jvmTest :app:shared:jvmTest > /tmp/regression.log 2>&1
  python3 scripts/regression_collect.py /tmp/regression.log

输出 stdout 单个 JSON 对象：
  {"CORE_UNEXPECTED": "<n>", "SHARED_UNEXPECTED": "<m>", "CORE_TOTAL_FAILED": "<x>", "SHARED_TOTAL_FAILED": "<y>"}
失败判定以 test-results XML（非 gradle 日志）为准；CORE/SHARED 按 XML 文件所在模块目录归组。
"""
import glob
import json
import sys
import xml.etree.ElementTree as ET

# 已知与本计划无关的失败（其他会话/卡片引入，见 req-be72b289 报告与 req-04b36999 文档域工作）。
# 白名单按 (classname, name去[jvm]后缀) 匹配；白名单条目失效（对应测试被修复/删除）不报警。
KNOWN_UNRELATED = {
    ("xyz.mederi.ui.aeroui.ArOverviewAndModelFixesTest", "processRowsRenderBorderless"),
    ("xyz.mederi.ui.BatchToolProjectionTest", "parentBatchFailureKeepsOneGenericRowAndOriginalError"),
    ("xyz.mederi.ui.ExpandableDetailsTest", "failedBatchUsesGenericToolLabelAndPreservesDetails"),
    ("xyz.mederi.core.contract.ProjectDocumentHttpTest", "S3_cross_project"),
    ("xyz.mederi.core.contract.ProjectDocumentHttpTest", "crossProjectDocumentIsNotFound"),
}


def collect(results_glob: str):
    total_failed = 0
    unexpected = []
    for f in glob.glob(results_glob):
        for case in ET.parse(f).getroot().iter("testcase"):
            if any(x.tag in ("failure", "error") for x in case):
                total_failed += 1
                classname = case.get("classname") or ""
                name = (case.get("name") or "").replace("[jvm]", "").removesuffix("()")
                if (classname, name) not in KNOWN_UNRELATED:
                    unexpected.append(f"{classname}::{name}")
    return total_failed, unexpected


def main() -> None:
    core_total, core_unexpected = collect("/Users/liuzhe/Projects/mederi/core/build/test-results/jvmTest/*.xml")
    shared_total, shared_unexpected = collect("/Users/liuzhe/Projects/mederi/app/shared/build/test-results/jvmTest/*.xml")
    out = {
        "CORE_UNEXPECTED": len(core_unexpected),
        "SHARED_UNEXPECTED": len(shared_unexpected),
        "CORE_TOTAL_FAILED": core_total,
        "SHARED_TOTAL_FAILED": shared_total,
    }
    if core_unexpected or shared_unexpected:
        out["UNEXPECTED_DETAIL"] = ";".join(core_unexpected + shared_unexpected)[:400]
    print(json.dumps(out, ensure_ascii=False))


if __name__ == "__main__":
    sys.exit(main())
