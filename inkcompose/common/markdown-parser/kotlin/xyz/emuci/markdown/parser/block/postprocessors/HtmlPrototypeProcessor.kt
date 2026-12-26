package xyz.emuci.markdown.parser.block.postprocessors

import xyz.emuci.markdown.parser.ast.*

/**
 * 后处理：将 info string 为 `html` 的 FencedCodeBlock 转换为 HtmlPrototypeBlock。
 * 两种形态：文件引用（literal 为单行 .html 路径，sourceFile 携带路径、literal 置空）
 * 与内联（自包含 HTML 页面源码，literal 携带源码）。
 */
class HtmlPrototypeProcessor : PostProcessor {
    override val priority: Int = 315

    override fun process(document: Document) {
        processRecursive(document)
    }

    private fun processRecursive(node: Node) {
        if (node is ContainerNode) {
            val children = node.children.toList()
            for (child in children) {
                if (child is FencedCodeBlock && child.language.lowercase() == "html" && isHtmlPrototype(child.literal, child.info)) {
                    // 标准属性块 {height=640} 由 AttributeParser 解析；
                    // 裸 info token（如 html height=640）不在属性块内，直接从 info 补取。
                    val height = child.attributes.pairs["height"]
                        ?: child.attributes.pairs["h"]
                        ?: parseInfoHeight(child.info)
                    val prototype = HtmlPrototypeBlock(
                        literal = child.literal,
                        sourceFile = parseSourceFile(child.literal),
                        height = height,
                        attributes = child.attributes,
                    )
                    prototype.lineRange = child.lineRange
                    prototype.sourceRange = child.sourceRange
                    prototype.contentHash = child.contentHash
                    node.replaceChild(child, prototype)
                } else {
                    processRecursive(child)
                }
            }
        }
    }

    private fun isHtmlPrototype(literal: String, info: String): Boolean {
        // 文件引用形态：字面量是单行 .html 路径（file:// URL / 绝对路径 / ~ 开头）
        val trimmed = literal.trimStart()
        if (parseSourceFile(trimmed) != null) return true
        if (trimmed.isEmpty()) return false
        val head = trimmed.take(9).lowercase()
        if (head.startsWith("<html") || head.startsWith("<!doctype")) return true

        val firstNonBlankLine = trimmed.lineSequence().firstOrNull { it.isNotBlank() }
            ?.trimStart()
            ?.lowercase() ?: return false
        return HTML_ROOT_PREFIXES.any { firstNonBlankLine.startsWith(it) }
    }

    private fun parseInfoHeight(info: String): String? {
        val match = INFO_HEIGHT_REGEX.find(info) ?: return null
        return match.groupValues[1].ifEmpty { match.groupValues[2] }.ifEmpty { match.groupValues[3] }
            .takeIf { it.isNotEmpty() }
    }

    /**
     * 文件引用形态识别：literal 为单行路径（file:// URL、绝对路径、~ 开头）且以 .html/.htm 结尾
     * 时视为原型文件引用。返回 null = 非文件形态。
     */
    private fun parseSourceFile(literal: String): String? {
        val line = literal.trim().lines().singleOrNull()?.trim() ?: return null
        if (line.isEmpty()) return null
        val isPath =
            line.startsWith("file://") || line.startsWith("/") || line.startsWith("~")
        val isHtmlFile = line.lowercase().endsWith(".html") || line.lowercase().endsWith(".htm")
        return if (isPath && isHtmlFile) line else null
    }

    companion object {
        private val HTML_ROOT_PREFIXES = listOf("<div", "<script", "<style", "<head", "<body")
        private val INFO_HEIGHT_REGEX = Regex(
            """(?:^|[\s{])(?:height|h)\s*=\s*(?:"([^"]*)"|'([^']*)'|([\w.-]+))""",
        )
    }
}
