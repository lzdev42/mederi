package xyz.mederi.artifact

/**
 * 文本扫描后的片段：普通文本、一条完整的 `<mederi artifact>` 块，或一条自描述紧凑标签。
 *
 * [ArtifactSegment.Artifact.body] 只做缩进/首尾换行规范化，Markdown 原样保留；
 * [ArtifactSegment.Artifact.rawStart]/[ArtifactSegment.Artifact.rawEnd] 是原文中的块边界，
 * 供后续物化时替换消息正文使用。[ArtifactSegment.Reference] 的边界只覆盖紧凑标签自身。
 */
sealed interface ArtifactSegment {

    data class Text(val text: String) : ArtifactSegment

    data class Artifact(
        val index: Int,
        val title: String,
        val type: String,
        val identifier: String?,
        val body: String,
        val rawStart: Int,
        val rawEnd: Int,
    ) : ArtifactSegment

    /** `<mederi artifact ... url="..."/>`：已自描述的文档引用，不需要正文与闭标签。 */
    data class Reference(
        val title: String,
        val docId: String?,
        val projectId: String?,
        val url: String?,
        val lines: Int?,
        val chars: Int?,
        val rawStart: Int,
        val rawEnd: Int,
    ) : ArtifactSegment
}

/**
 * 从一段消息文本中按顺序扫描全部 artifact 块。
 *
 * 规则：忽略标签大小写；`<mederi artifact ... url="..."/>` 产出 [ArtifactSegment.Reference]，
 * rawEnd 只到标签自身；其它标签取之后最近的 `</mederi artifact>` 作为闭合（自描述但无 url 的
 * 标签按无属性开标记处理）；正文内出现的 `<mederi artifact` 视为普通正文（不解析嵌套）；
 * 未闭合时从当前位置到结尾整段按 [ArtifactSegment.Text] 保留，不产生半截 artifact。
 */
object ArtifactScanner {

    private const val CLOSE_TAG = "</mederi artifact>"
    private val ATTRIBUTE = Regex(
        """\b(title|identifier|id|type|docId|projectId|url|lines|chars)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
        RegexOption.IGNORE_CASE,
    )
    private const val DEFAULT_TYPE = "text/markdown"
    private const val DEFAULT_TITLE = "Markdown 文档"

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

    fun scan(text: String): List<ArtifactSegment> {
        val segments = mutableListOf<ArtifactSegment>()
        var cursor = 0
        var index = 0

        while (cursor < text.length) {
            val open = findOpenTag(text, cursor) ?: break
            val rawEnd = open.endExclusive
            val attributes = open.attributes

            // 自描述标签：自闭合且带 docId 才是可独立成段的文档引用（url 仅旧标签兼容、阅读不需要）；
            // 否则按无属性开标记处理。
            if (open.selfClosing) {
                val docId = attribute(attributes, "docId")?.takeIf { it.isNotBlank() }
                if (docId != null) {
                    if (open.start > cursor) {
                        segments += ArtifactSegment.Text(text.substring(cursor, open.start))
                    }
                    segments += ArtifactSegment.Reference(
                        title = attribute(attributes, "title")?.takeIf { it.isNotBlank() } ?: DEFAULT_TITLE,
                        docId = docId,
                        projectId = attribute(attributes, "projectId")?.takeIf { it.isNotBlank() },
                        url = attribute(attributes, "url")?.takeIf { it.isNotBlank() },
                        lines = attribute(attributes, "lines")?.toIntOrNull(),
                        chars = attribute(attributes, "chars")?.toIntOrNull(),
                        rawStart = open.start,
                        rawEnd = rawEnd,
                    )
                    cursor = rawEnd
                    continue
                }
            }

            val closeIndex = text.indexOf(CLOSE_TAG, startIndex = rawEnd, ignoreCase = true)

            // 未闭合：从 cursor 起原样保留（含开标签与前面的文本），不产出 Artifact。
            if (closeIndex < 0) {
                segments += ArtifactSegment.Text(text.substring(cursor))
                return segments
            }

            if (open.start > cursor) {
                segments += ArtifactSegment.Text(text.substring(cursor, open.start))
            }

            val effectiveAttributes = if (open.selfClosing) "" else attributes
            val body = text.substring(rawEnd, closeIndex).trimIndent().trim('\r', '\n')
            segments += ArtifactSegment.Artifact(
                index = index++,
                title = attribute(effectiveAttributes, "title")?.takeIf { it.isNotBlank() }
                    ?: firstHeading(body)
                    ?: DEFAULT_TITLE,
                type = attribute(effectiveAttributes, "type")?.takeIf { it.isNotBlank() } ?: DEFAULT_TYPE,
                identifier = (attribute(effectiveAttributes, "identifier") ?: attribute(effectiveAttributes, "id"))
                    ?.takeIf { it.isNotBlank() },
                body = body,
                rawStart = open.start,
                rawEnd = closeIndex + CLOSE_TAG.length,
            )
            cursor = closeIndex + CLOSE_TAG.length
        }

        if (cursor < text.length) {
            segments += ArtifactSegment.Text(text.substring(cursor))
        }
        return segments
    }

    /** 带引号与裸值均接受；`=` 两侧允许空白；`identifier` 优先，兼容旧 `id`。 */
    private fun attribute(attributes: String, name: String): String? {
        for (match in ATTRIBUTE.findAll(attributes)) {
            if (match.groupValues[1].equals(name, ignoreCase = true)) {
                return (match.groupValues[2] + match.groupValues[3] + match.groupValues[4]).trim()
            }
        }
        return null
    }

    private fun firstHeading(body: String): String? {
        for (line in body.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("# ")) {
                return trimmed.removePrefix("# ").trim().takeIf { it.isNotBlank() }
            }
        }
        return null
    }
}
