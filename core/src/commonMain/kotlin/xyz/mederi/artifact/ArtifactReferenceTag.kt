package xyz.mederi.artifact

/**
 * 物化完成后写回消息正文的紧凑文档标签（无闭标签、无正文）。
 *
 * 格式由 [ArtifactScanner] 识别为 [ArtifactSegment.Reference]，因此同一消息重跑物化不会重复建文档；
 * 渲染层据此显示文档卡并按 docId 读取正文。
 */
internal object ArtifactReferenceTag {

    fun format(
        title: String,
        docId: String,
        lines: Int,
        chars: Int,
        projectId: String = "",
    ): String = "<mederi artifact title=\"${escape(title)}\" " +
        "docId=\"${escape(docId)}\" projectId=\"${escape(projectId)}\" " +
        "lines=\"$lines\" chars=\"$chars\"/>"

    /** 最小 XML 转义：属性值由双引号包裹，只需保证引号不提前结束属性。 */
    private fun escape(value: String): String = value.replace("\"", "&quot;")
}
