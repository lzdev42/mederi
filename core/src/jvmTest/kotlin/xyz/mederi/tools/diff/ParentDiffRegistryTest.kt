package xyz.mederi.tools.diff

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ParentDiffRegistryTest {

    @AfterTest
    fun cleanup() {
        ParentDiffRegistry.resetForTest()
    }

    private fun change(path: String, content: String) =
        FileChange(path = path, status = FileChangeStatus.ADDED, before = null, after = content)

    @Test
    fun activeParentTrackerReceivesSubagentChanges() {
        val tracker = TurnDiffTracker("parent", listOf("/tmp"), workspaceId = "ws-1")
        ParentDiffRegistry.register("parent", tracker)

        ParentDiffRegistry.mergeInto("parent", listOf(change("sub/active.txt", "a")), originWorkspaceId = "ws-1")

        val paths = tracker.buildDiff("m1", "now").changes.map { it.path }
        assertEquals(listOf("sub/active.txt"), paths)
    }

    @Test
    fun inactiveParentQueuesSubagentChangesAndDrainsOnNextRegister() {
        // 父 turn 已收尾注销：子代理此时完成，改动不能丢。
        ParentDiffRegistry.mergeInto("parent", listOf(change("sub/late.txt", "late")), originWorkspaceId = "ws-1")

        val nextTracker = TurnDiffTracker("parent", listOf("/tmp"), workspaceId = "ws-1")
        ParentDiffRegistry.register("parent", nextTracker)

        val paths = nextTracker.buildDiff("m2", "now").changes.map { it.path }
        assertEquals(listOf("sub/late.txt"), paths)
    }

    @Test
    fun queuedChangesRespectWorkspaceBoundaryWhenDrained() {
        ParentDiffRegistry.mergeInto("parent", listOf(change("sub/other-ws.txt", "x")), originWorkspaceId = "ws-other")

        val tracker = TurnDiffTracker("parent", listOf("/tmp"), workspaceId = "ws-1")
        ParentDiffRegistry.register("parent", tracker)

        assertTrue(tracker.buildDiff("m3", "now").changes.isEmpty())
    }
}
