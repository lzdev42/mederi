package xyz.mederi.ui.aeroui.data

import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 子任务 4 未读接真投影契约：Conversation.lastReadAt（core sessions.last_read_at）
 * 与会话最后更新时间比较派生 ArSessionItem.hasUnread，运行中会话不依赖已读位。
 *
 * 纯函数测试，直接构造契约模型，不经 core / UI。
 */
class SessionUnreadProjectionTest {

    private companion object {
        const val NOW = 1_800_000_000_000L
    }

    private fun conversation(
        status: ConversationStatus = ConversationStatus.Idle,
        updatedAt: Long = NOW,
        lastReadAt: Long = 0L,
    ) = Conversation(
        id = "conv-1",
        projectId = "p1",
        title = "session",
        status = status,
        createdAt = NOW - 86_400_000L,
        updatedAt = updatedAt,
        lastReadAt = lastReadAt,
    )

    @Test
    fun lastReadAtBehindLatestMessageIsUnread() {
        val item = conversation(
            status = ConversationStatus.Idle,
            updatedAt = NOW,
            lastReadAt = NOW - 60_000L,
        ).toArSessionItem(nowMillis = NOW)

        assertTrue(item.hasUnread)
        assertFalse(item.isRunning)
    }

    @Test
    fun lastReadAtCaughtUpIsRead() {
        val item = conversation(
            status = ConversationStatus.Idle,
            updatedAt = NOW - 120_000L,
            lastReadAt = NOW - 60_000L,
        ).toArSessionItem(nowMillis = NOW)

        assertFalse(item.hasUnread)
    }

    @Test
    fun zeroLastReadAtMeansNeverRead() {
        val item = conversation(
            status = ConversationStatus.Error,
            updatedAt = NOW,
            lastReadAt = 0L,
        ).toArSessionItem(nowMillis = NOW)

        assertTrue(item.hasUnread)
    }

    @Test
    fun runningSessionNeverDependsOnReadState() {
        val staleRead = conversation(
            status = ConversationStatus.Working,
            updatedAt = NOW,
            lastReadAt = 0L,
        ).toArSessionItem(nowMillis = NOW)
        val freshRead = conversation(
            status = ConversationStatus.Working,
            updatedAt = NOW - 120_000L,
            lastReadAt = NOW,
        ).toArSessionItem(nowMillis = NOW)

        assertTrue(staleRead.isRunning)
        assertTrue(freshRead.isRunning)
        assertFalse(staleRead.hasUnread)
        assertFalse(freshRead.hasUnread)
    }

    @Test
    fun waitingUserSessionCanBeUnread() {
        val item = conversation(
            status = ConversationStatus.WaitingUser,
            updatedAt = NOW,
            lastReadAt = NOW - 1L,
        ).toArSessionItem(nowMillis = NOW)

        assertFalse(item.isRunning)
        assertTrue(item.hasUnread)
    }
}
