package xyz.mederi.ui.aeroui

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.components.CORE_DEFAULT_SESSION_TITLE
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.components.resolveSessionDisplayTitle
import xyz.mederi.ui.aeroui.data.ArCoreSessionRepository
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 工作会话自动命名链路的 ArUI 侧契约：
 * - 创建时不 rename，保留 core 默认标题供 SessionTitleService 命中；
 * - 默认标题仅在展示层映射为本地化占位，不改业务数据；
 * - 助理旁聊仍把非空标题传给 core（createAssistantConversation 的要求不变）。
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ArSessionAutoTitleTest {

    @Test
    fun `work session creation keeps core default title and never renames`() = runTest {
        val renames = mutableListOf<Pair<String, String>>()
        val mock = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val core = object : AiCore by mock {
            // 模拟真 core 的新建会话标题（MockAiCore 默认是 "Untitled"）
            override suspend fun createConversation(input: CreateConversationInput): Result<Conversation> =
                mock.createConversation(input).map { it.copy(title = CORE_DEFAULT_SESSION_TITLE) }

            override suspend fun renameConversation(conversationId: String, title: String): Result<Unit> {
                renames += conversationId to title
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSessionRepository(core)
        val project = core.createProject(CreateProjectInput(name = "P", directory = "/tmp/p")).getOrThrow()

        // 即便调用方传入标题，WORK 分支也不写死标题
        val item = repository.createSession(project.id, "正文前 18 字", ArSessionType.WORK).getOrThrow()

        assertEquals(emptyList<Pair<String, String>>(), renames)
        assertEquals(CORE_DEFAULT_SESSION_TITLE, item.title)
        assertTrue(core.getSnapshot(item.id).isSuccess)
    }

    @Test
    fun `core default title renders as localized untitled placeholder`() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            // 纯映射：只替换 core 默认标题，真实标题原样保留
            assertEquals("未命名会话", resolveSessionDisplayTitle(CORE_DEFAULT_SESSION_TITLE, "未命名会话"))
            assertEquals("真实标题", resolveSessionDisplayTitle("真实标题", "未命名会话"))

            runDesktopComposeUiTest {
                setContent {
                    Text(
                        text = arSessionDisplayTitle(CORE_DEFAULT_SESSION_TITLE),
                        modifier = Modifier.testTag("ar-session-title-placeholder"),
                    )
                }
                onNodeWithTag("ar-session-title-placeholder").assertExists()
                onAllNodesWithTag("ar-session-title-placeholder").assertCountEquals(1)
                // 断言改为结构：移除截图落盘与默认标题文本比对，直接读占位节点语义文本确认未展示 core 默认标题
                val displayed = onNodeWithTag("ar-session-title-placeholder")
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.Text)
                    ?.joinToString("") { it.text }
                assertTrue(displayed != null && displayed.isNotBlank() && displayed != CORE_DEFAULT_SESSION_TITLE)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `assistant side creation still forwards a non blank title`() = runTest {
        val receivedTitles = mutableListOf<String>()
        val mock = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val core = object : AiCore by mock {
            override suspend fun createAssistantConversation(title: String): Result<Conversation> {
                receivedTitles += title
                return Result.success(
                    Conversation(
                        id = "assistant-side",
                        projectId = "assistant",
                        title = title,
                        status = ConversationStatus.Idle,
                        createdAt = 0L,
                        updatedAt = 0L,
                    )
                )
            }
        }
        val repository = ArCoreSessionRepository(core)

        val created = repository.createAssistantSession("旁聊派生标题").getOrThrow()

        assertEquals(listOf("旁聊派生标题"), receivedTitles)
        assertEquals("旁聊派生标题", created.title)
    }
}
