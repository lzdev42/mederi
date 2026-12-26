package xyz.mederi.tools

/** 工具结果面向 LLM 上下文的统一字符上限；与后台进程的 4MiB 内存顶是正交语义。 */
internal const val TOOL_RESULT_MAX_CHARS = 64 * 1024

/**
 * 有界化工具返回值：防止 read_file / MCP / office / batch 等无隐式上限的结果打爆会话上下文。
 *
 * 提示语长度从保留前缀里扣除——含提示的总长度也不超过 [maxChars]；省略字符数取自原始长度与上限之差。
 */
internal fun boundedToolResult(raw: String, maxChars: Int = TOOL_RESULT_MAX_CHARS): String {
    if (raw.length <= maxChars) return raw
    val omitted = raw.length - maxChars
    val note = "\n... [tool result truncated, ~$omitted chars omitted. " +
        "Use narrower parameters (fewer lines / max_chars / head) to re-read the part you need.]"
    return raw.take((maxChars - note.length).coerceAtLeast(0)) + note
}
