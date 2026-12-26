package xyz.mederi.requirement

/**
 * 需求卡 PRD 五章校验（纯函数，不碰 IO）。
 *
 * 章节识别 = Markdown 标题行（`^#{1,6}\s+`，1-6 级等价）标题文本 trim 后与章节名
 * **字符串完全相等**；无别名容忍，标题级外的正文不算章节。detail 为 null/空白时五章全缺。
 */
object PrdSectionValidator {

    val REQUIRED_SECTIONS = listOf(
        "问题定义",
        "范围边界",
        "需求与场景",
        "规则模型",
        "验收标准",
    )

    private val HEADING = Regex("^#{1,6}\\s+(.+)$", RegexOption.MULTILINE)

    /** 返回缺失章节名，顺序与 [REQUIRED_SECTIONS] 一致；全部齐备时返回空列表。 */
    fun missingSections(detail: String?): List<String> {
        if (detail.isNullOrBlank()) return REQUIRED_SECTIONS
        val headings = HEADING.findAll(detail).map { it.groupValues[1].trim() }.toSet()
        return REQUIRED_SECTIONS.filterNot(headings::contains)
    }
}
