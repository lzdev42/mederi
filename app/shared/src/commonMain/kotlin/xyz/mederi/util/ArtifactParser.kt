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

    private fun findOpenTag(text: String, from: Int): OpenTag? {
        var i = from
        while (true) {
            i = text.indexOf("<mederi", i, ignoreCase = true)
            if (i < 0) return null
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

        // 1. <mederi artifact ...> 信封：自描述紧凑标签与流式/闭合正文块两条路径
        val match = findOpenTag(text, 0) ?: return ArtifactParseResult(preamble = text, artifact = null)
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
