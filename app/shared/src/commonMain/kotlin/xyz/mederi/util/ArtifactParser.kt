package xyz.mederi.util

/**
 * 解析出的独立文档产物数据。
 */
data class ParsedArtifact(
    val identifier: String,
    val title: String,
    val type: String = "text/markdown",
    val content: String,
    val isCompleted: Boolean,
    val lineCount: Int,
    val charCount: Int,
    /** 已物化文档 id（紧凑自描述标签携带）；无则用空串。 */
    val docId: String? = null,
    /** 文档所属项目（紧凑自描述标签携带）；无则 null。 */
    val projectId: String? = null,
    /** 文档在项目内的路径（紧凑自描述标签携带）；无则 null。 */
    val url: String? = null,
    /** 标签自身即完整引用（无正文、闭合即完成），而非流式正文信封。 */
    val isReference: Boolean = false,
)

/**
 * 消息文本提取结果：前置导言 + 独立文档 + 后置文本。
 */
data class ArtifactParseResult(
    val preamble: String,
    val artifact: ParsedArtifact?,
    val postscript: String = "",
)

object ArtifactParser {

    private const val ARTIFACT_CLOSE_TAG = "</mederi artifact>"

    /** 引号感知的开标签词法：属性值里允许出现 `>`（如标题含字面标签），只认引号外的 `>` 为标签结束。 */
    private data class OpenTag(val start: Int, val endExclusive: Int, val attributes: String, val selfClosing: Boolean)

    /** Markdown 代码区域，右开区间：围栏代码块（含关闭行换行）与行内反引号 span。 */
    private data class CodeRegion(val start: Int, val endExclusive: Int)

    private fun findOpenTag(text: String, from: Int, codeRegions: List<CodeRegion>): OpenTag? {
        var i = from
        while (true) {
            i = text.indexOf("<mederi", i, ignoreCase = true)
            if (i < 0) return null
            // 代码区域里的标签是文档示例：推进到区域末尾继续找真实标签，不解析、也不当作未闭合标签。
            val inCode = codeRegions.firstOrNull { i >= it.start && i < it.endExclusive }
            if (inCode != null) {
                i = inCode.endExclusive
                continue
            }
            var j = i + "<mederi".length
            while (j < text.length && text[j].isWhitespace()) j++
            val marker = "artifact"
            if (j + marker.length <= text.length && text.regionMatches(j, marker, 0, marker.length, ignoreCase = true)) {
                var k = j + marker.length
                val attrStart = k
                var quote: Char? = null
                while (k < text.length) {
                    val c = text[k]
                    when {
                        quote != null -> if (c == quote) quote = null
                        c == '"' || c == '\'' -> quote = c
                        c == '>' -> {
                            var attrsEnd = k
                            var selfClosing = false
                            if (attrsEnd > attrStart && text[attrsEnd - 1] == '/') {
                                selfClosing = true
                                attrsEnd--
                            }
                            return OpenTag(i, k + 1, text.substring(attrStart, attrsEnd).trim(), selfClosing)
                        }
                    }
                    k++
                }
                return null // 开标签到文末都没闭合
            }
            i += 1
        }
    }

    /**
     * 计算全文中的代码区域（右开）。规则：
     * - 围栏：行首空格/制表缩进后以 3+ 个连续反引号或波浪号开头即开启；之后同字符、重复数不少于
     *   开栏且其后只剩空白（CRLF 的 `\r` 也算空白）的行关闭，关闭行及其换行一并纳入代码区；
     *   未闭合则延伸到文末。
     * - 行内：围栏之外逐行扫反引号 run，找到本行后续长度恰好相等的 run 时，整段（含两端反引号）
     *   为代码区；找不到则把该 run 当普通字符。行内 span 不跨行。
     */
    private fun computeCodeRegions(text: String): List<CodeRegion> {
        val regions = mutableListOf<CodeRegion>()
        var lineStart = 0
        while (lineStart < text.length) {
            val newline = text.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) text.length else newline // `\r` 留在行内，按行尾空白处理
            val nextLineStart = if (newline < 0) text.length else newline + 1
            val fence = fenceMarker(text, lineStart, lineEnd)

            if (fence != null) {
                val (fenceChar, fenceLength) = fence
                var cursor = nextLineStart
                var regionEnd = text.length
                while (cursor < text.length) {
                    val closeNewline = text.indexOf('\n', cursor)
                    val closeLineEnd = if (closeNewline < 0) text.length else closeNewline
                    var runEnd = skipLineIndent(text, cursor, closeLineEnd)
                    val runStart = runEnd
                    while (runEnd < closeLineEnd && text[runEnd] == fenceChar) runEnd++
                    val restIsBlank = (runEnd until closeLineEnd).all { text[it].isWhitespace() }
                    if (runEnd - runStart >= fenceLength && restIsBlank) {
                        regionEnd = if (closeNewline < 0) text.length else closeLineEnd + 1
                        break
                    }
                    cursor = if (closeNewline < 0) text.length else closeLineEnd + 1
                }
                regions += CodeRegion(lineStart, regionEnd)
                lineStart = regionEnd
                continue
            }

            var i = lineStart
            while (i < lineEnd) {
                if (text[i] != '`') {
                    i++
                    continue
                }
                var openRunEnd = i + 1
                while (openRunEnd < lineEnd && text[openRunEnd] == '`') openRunEnd++
                val openRunLength = openRunEnd - i
                var closeRunEnd = -1
                var candidate = openRunEnd
                while (candidate < lineEnd) {
                    if (text[candidate] != '`') {
                        candidate++
                        continue
                    }
                    var candidateEnd = candidate + 1
                    while (candidateEnd < lineEnd && text[candidateEnd] == '`') candidateEnd++
                    if (candidateEnd - candidate == openRunLength) {
                        closeRunEnd = candidateEnd
                        break
                    }
                    candidate = candidateEnd
                }
                if (closeRunEnd >= 0) {
                    regions += CodeRegion(i, closeRunEnd)
                    i = closeRunEnd
                } else {
                    i = openRunEnd
                }
            }
            lineStart = nextLineStart
        }
        return regions
    }

    /** 行首缩进只认空格/制表；返回连续围栏字符及其长度，不足 3 个不是围栏。 */
    private fun fenceMarker(text: String, lineStart: Int, lineEnd: Int): Pair<Char, Int>? {
        var i = skipLineIndent(text, lineStart, lineEnd)
        if (i >= lineEnd) return null
        val marker = text[i]
        if (marker != '`' && marker != '~') return null
        val runStart = i
        while (i < lineEnd && text[i] == marker) i++
        val length = i - runStart
        return if (length >= 3) marker to length else null
    }

    private fun skipLineIndent(text: String, lineStart: Int, lineEnd: Int): Int {
        var i = lineStart
        while (i < lineEnd && (text[i] == ' ' || text[i] == '\t')) i++
        return i
    }

    /** 属性值读取：`=` 两侧允许空白，大小写不敏感，空值视为缺失。 */
    private fun attribute(attrs: String, name: String): String? =
        Regex("""\b${Regex.escape(name)}\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
            .find(attrs)
            ?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    /**
     * 解析文本中的 Artifact 结构。
     *
     * @param text 输入文本（可能是流式增量文本，也可能是完整文本）
     * @param isStreaming 是否处于流式生成状态
     */
    fun parse(text: String, isStreaming: Boolean = false): ArtifactParseResult {
        if (text.isBlank()) {
            return ArtifactParseResult(preamble = text, artifact = null)
        }

        val codeRegions = computeCodeRegions(text)
        // 1. <mederi artifact ...> 信封：自描述紧凑标签与流式/闭合正文块两条路径
        // 没有代码区外的开标签时，整段原文做 preamble，不能把示例标签当文档。
        val match = findOpenTag(text, 0, codeRegions)
            ?: return ArtifactParseResult(preamble = text, artifact = null)
        val preamble = text.substring(0, match.start).trimEnd()
        val attrsString = match.attributes

        val titleAttr = attribute(attrsString, "title")
        val typeAttr = attribute(attrsString, "type") ?: "text/markdown"
        val docIdAttr = attribute(attrsString, "docId")
        val projectIdAttr = attribute(attrsString, "projectId")
        val urlAttr = attribute(attrsString, "url")
        val bodyStart = match.endExclusive

        // 自描述紧凑标签：自闭合且带 docId（url 仅旧标签兼容，阅读不需要）。
        // 标签自身即完整引用，无正文、无闭标签，统计直接取属性（解析失败按 0）。
        if (match.selfClosing && docIdAttr != null) {
            val effectiveTitle = titleAttr ?: "Markdown 文档"
            val artifact = ParsedArtifact(
                identifier = docIdAttr ?: "doc_${effectiveTitle.hashCode().toUInt()}",
                title = effectiveTitle,
                type = typeAttr,
                content = "",
                isCompleted = true,
                lineCount = attribute(attrsString, "lines")?.toIntOrNull() ?: 0,
                charCount = attribute(attrsString, "chars")?.toIntOrNull() ?: 0,
                docId = docIdAttr,
                projectId = projectIdAttr,
                url = urlAttr,
                isReference = true,
            )
            return ArtifactParseResult(
                preamble = preamble,
                artifact = artifact,
                postscript = text.substring(bodyStart).trimStart(),
            )
        }

        val idAttr = docIdAttr ?: attribute(attrsString, "identifier") ?: attribute(attrsString, "id")
        val closeIdx = text.indexOf(ARTIFACT_CLOSE_TAG, startIndex = bodyStart, ignoreCase = true)

        val (rawBody, isCompleted, postscript) = if (closeIdx != -1) {
            val body = text.substring(bodyStart, closeIdx)
            val post = text.substring(closeIdx + ARTIFACT_CLOSE_TAG.length).trimStart()
            Triple(body, true, post)
        } else {
            val body = text.substring(bodyStart)
            Triple(body, !isStreaming, "")
        }

        val cleanContent = rawBody.trimIndent().trim('\r', '\n')
        val effectiveTitle = titleAttr
            ?: extractFirstHeading(cleanContent)
            ?: "Markdown 文档"

        val lineCount = if (cleanContent.isBlank()) 0 else cleanContent.lines().size
        val charCount = cleanContent.length

        val artifact = ParsedArtifact(
            identifier = idAttr ?: "doc_${effectiveTitle.hashCode().toUInt()}",
            title = effectiveTitle,
            type = typeAttr,
            content = cleanContent,
            isCompleted = isCompleted,
            lineCount = lineCount,
            charCount = charCount,
            docId = docIdAttr,
            url = urlAttr,
        )

        return ArtifactParseResult(
            preamble = preamble,
            artifact = artifact,
            postscript = postscript,
        )
    }

    private fun extractFirstHeading(content: String): String? {
        for (line in content.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("# ") && !trimmed.startsWith("##")) {
                return trimmed.removePrefix("#").trim().takeIf { it.isNotBlank() }
            }
        }
        return null
    }
}
