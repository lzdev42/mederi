package xyz.mederi.artifact

import xyz.mederi.store.db.TestObservations
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArtifactScannerTest {

    private fun sampleText(): String = """
        前言
        <mederi artifact title="第一份" id="doc-a" type="text/markdown">
        # 标题一

        正文一
        </mederi artifact>
        中间
        <Mederi Artifact identifier="doc-b" title='第二份' type="text/plain">
        # 标题二

        正文二
        </MEDERI ARTIFACT>
        后记
    """.trimIndent()

    @Test
    fun multipleArtifactsAreScannedInOrder() {
        val text = sampleText()
        val segments = ArtifactScanner.scan(text)
        val artifacts = segments.filterIsInstance<ArtifactSegment.Artifact>()
        val texts = segments.filterIsInstance<ArtifactSegment.Text>()

        assertEquals(2, artifacts.size)
        assertEquals(listOf(0, 1), artifacts.map { it.index })
        assertEquals(listOf("第一份", "第二份"), artifacts.map { it.title })
        assertEquals(listOf("text/markdown", "text/plain"), artifacts.map { it.type })
        assertEquals(listOf("doc-a", "doc-b"), artifacts.map { it.identifier })
        assertEquals("# 标题一\n\n正文一", artifacts[0].body)
        assertEquals("# 标题二\n\n正文二", artifacts[1].body)
        assertEquals(text.indexOf("<mederi artifact"), artifacts[0].rawStart)
        assertEquals(text.indexOf("</mederi artifact>") + "</mederi artifact>".length, artifacts[0].rawEnd)
        assertEquals(text.indexOf("<Mederi Artifact"), artifacts[1].rawStart)
        assertEquals(text.indexOf("</MEDERI ARTIFACT>") + "</MEDERI ARTIFACT>".length, artifacts[1].rawEnd)
        assertEquals(3, texts.size)
        assertEquals("前言\n", texts.first().text)
        assertEquals("\n中间\n", texts[1].text)
        assertEquals("\n后记", texts.last().text)

        TestObservations.record(
            "S1_scan_multiple",
            "count=${artifacts.size},indexes=${artifacts.map { it.index }.joinToString("|")}",
        )
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test
    fun S1_scan_multiple() = multipleArtifactsAreScannedInOrder()

    @Test
    fun incompleteArtifactStaysRaw() {
        val text = "前置\n<mederi artifact title=\"未完\">\n# 草稿\n没有闭合"
        val segments = ArtifactScanner.scan(text)
        val artifacts = segments.filterIsInstance<ArtifactSegment.Artifact>()

        assertTrue(artifacts.isEmpty())
        assertEquals(listOf(ArtifactSegment.Text(text)), segments)

        TestObservations.record(
            "S1_scan_incomplete",
            "artifacts=${artifacts.size},textSegments=${segments.size}",
        )
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test
    fun S1_scan_incomplete() = incompleteArtifactStaysRaw()

    @Test
    fun titleFallsBackToHeadingThenDefault() {
        val text = listOf(
            "<mederi artifact>",
            "# 标题回退",
            "正文",
            "</mederi artifact>",
            "<mederi artifact type=\"text/plain\">",
            "没有标题",
            "</mederi artifact>",
        ).joinToString("\n")
        val artifacts = ArtifactScanner.scan(text).filterIsInstance<ArtifactSegment.Artifact>()

        assertEquals(2, artifacts.size)
        assertEquals("标题回退", artifacts[0].title)
        assertEquals("Markdown 文档", artifacts[1].title)
        assertEquals("text/markdown", artifacts[0].type)
        assertEquals("text/plain", artifacts[1].type)
        assertNull(artifacts[0].identifier)
    }

    @Test
    fun attributesAllowSpacesAroundEquals() {
        val text = "<mederi artifact title = \"空格属性\" id = 'doc-space'>\n# H\nbody\n</mederi artifact>"
        val artifact = ArtifactScanner.scan(text).filterIsInstance<ArtifactSegment.Artifact>().single()

        assertEquals("空格属性", artifact.title)
        assertEquals("doc-space", artifact.identifier)
    }

    @Test
    fun bareAttributeValuesAreAccepted() {
        val segments = ArtifactScanner.scan("<mederi artifact docId = doc_x url = u/>\n后记")

        val reference = segments.first() as ArtifactSegment.Reference
        assertEquals("u", reference.url)
        assertEquals(ArtifactSegment.Text("\n后记"), segments[1])
    }

    @Test
    fun selfClosingWithoutUrlWaitsForCloseTag() {
        val text = "<mederi artifact title=\"忽略\"/>\n# 回退标题\n正文\n</mederi artifact>"
        val segments = ArtifactScanner.scan(text)

        assertEquals(1, segments.size)
        val artifact = segments.single() as ArtifactSegment.Artifact
        assertEquals("回退标题", artifact.title)
        assertEquals("# 回退标题\n正文", artifact.body)
        assertNull(artifact.identifier)
    }

    @Test
    fun compactReferenceDoesNotSwallowFollowingText() {
        val tag = "<mederi artifact title = \"T\" docId=\"doc_x\" url=\"u\" lines=\"3\" chars=\"9\"/>"
        val text = "$tag\n后记"
        val segments = ArtifactScanner.scan(text)

        assertEquals(2, segments.size)
        val reference = segments[0] as ArtifactSegment.Reference
        assertEquals("T", reference.title)
        assertEquals("doc_x", reference.docId)
        assertEquals("u", reference.url)
        assertEquals(3, reference.lines)
        assertEquals(9, reference.chars)
        assertEquals(0, reference.rawStart)
        assertEquals(tag.length, reference.rawEnd)
        assertEquals(ArtifactSegment.Text("\n后记"), segments[1])
        assertTrue(segments.none { it is ArtifactSegment.Artifact })
    }
}
