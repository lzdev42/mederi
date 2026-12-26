#!/bin/bash
# 一次性数据修复（2026-12-16）：截断历史会话中超大 ToolResult。
#
# 背景：工具结果曾无上界（bash 前台只有 4MB 防 OOM 内存顶），会话 sess_ae22ba00
# 因 4MB grep 输出塞爆上下文被供应商 400 context_length_exceeded 拒绝后永久打死。
# 代码层修复见 plan_814a8850（64k 工具结果上界，四层截断）；本脚本处理存量数据。
#
# 修复规则：payload > 200k 且含 ToolResult 的消息，parts[*].output 超 100k 字符的
# 截断到 2000 字符并标注省略量；保留消息 id / 轮次结构。
# 已于 2026-12-16 在本机执行（6 条：sess_50d7a999 / sess_60ae41ba / sess_ce0192ea /
# sess_b17caaa3 / sess_df23b49b / sess_ae22ba00）。重跑幂等：截断后不再命中条件。

set -euo pipefail
DB="${1:-$HOME/Mederi/data/data.db}"

read -r -p "将直接修改 $DB，执行前请确认已备份。继续？(y/N) " confirm
[ "$confirm" = "y" ] || exit 1

sqlite3 "$DB" "
UPDATE message_history
SET payload = json_set(
  json_set(payload,
    '\$.parts[0].output',
    CASE WHEN length(json_extract(payload,'\$.parts[0].output')) > 100000
         THEN substr(json_extract(payload,'\$.parts[0].output'), 1, 2000) || '... [legacy oversized tool result: ' || (length(json_extract(payload,'\$.parts[0].output')) - 2000) || ' chars truncated during 2026-12-16 fix]'
         ELSE json_extract(payload,'\$.parts[0].output') END),
  '\$.parts[1].output',
  CASE WHEN json_extract(payload,'\$.parts[1].output') IS NOT NULL AND length(json_extract(payload,'\$.parts[1].output')) > 100000
       THEN substr(json_extract(payload,'\$.parts[1].output'), 1, 2000) || '... [legacy oversized tool result: ' || (length(json_extract(payload,'\$.parts[1].output')) - 2000) || ' chars truncated during 2026-12-16 fix]'
       ELSE json_extract(payload,'\$.parts[1].output') END)
WHERE instr(payload,'ToolResult')>0 AND length(payload)>200000;
SELECT changes();
"

echo "剩余超大 ToolResult 行数（应为 0）："
sqlite3 "$DB" "SELECT count(*) FROM message_history WHERE instr(payload,'ToolResult')>0 AND length(payload)>200000;"
