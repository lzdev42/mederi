package xyz.mederi.ui.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventMessageParsingTest {

    @Test
    fun testParseExecutorEventMessage() {
        val xml = """
            <event_message type="subagent_completed" agentId="sub_executor_1" status="COMPLETED">
            Role: EXECUTOR
            Subtask: Subtask 0 (planId: plan_demo, index: 0)
            ReportPath: .mederi/plans/plan_demo/reports/00-executor.md
            Summary:
            [executor report saved to .mederi/plans/plan_demo/reports/00-executor.md]
            All 5 unit tests passed.
            </event_message>
        """.trimIndent()

        val parsed = parseEventMessage(xml)
        assertNotNull(parsed)
        assertEquals("subagent_completed", parsed.eventType)
        assertEquals("sub_executor_1", parsed.agentId)
        assertEquals("COMPLETED", parsed.status)
        assertEquals("EXECUTOR", parsed.role)
        assertEquals("Subtask 0 (planId: plan_demo, index: 0)", parsed.subtaskInfo)
        assertEquals(".mederi/plans/plan_demo/reports/00-executor.md", parsed.reportPath)
        assertTrue(parsed.summary.contains("All 5 unit tests passed."))
    }

    @Test
    fun testParseResearcherEventMessageWithoutPlan() {
        val xml = """
            <event_message type="subagent_completed" agentId="sub_researcher_2" status="COMPLETED">
            Role: RESEARCHER
            Summary:
            Found 3 relevant files for authentication implementation.
            </event_message>
        """.trimIndent()

        val parsed = parseEventMessage(xml)
        assertNotNull(parsed)
        assertEquals("subagent_completed", parsed.eventType)
        assertEquals("sub_researcher_2", parsed.agentId)
        assertEquals("COMPLETED", parsed.status)
        assertEquals("RESEARCHER", parsed.role)
        assertNull(parsed.subtaskInfo)
        assertNull(parsed.reportPath)
        assertEquals("Found 3 relevant files for authentication implementation.", parsed.summary)
    }

    @Test
    fun testParseBackgroundTaskCompletedCommand() {
        val xml = """
            <event_message type="background_task_completed" taskId="bg_2d2bb4e8" taskType="command" status="completed">
            Background command completed: ./gradlew :app:shared:jvmTest 2>&1 | tail -20
            Exit code: 0
            Output:
            BUILD SUCCESSFUL
            </event_message>
        """.trimIndent()

        val parsed = parseEventMessage(xml)
        assertNotNull(parsed)
        assertEquals("background_task_completed", parsed.eventType)
        assertEquals("", parsed.agentId)
        assertEquals("completed", parsed.status)
        assertEquals("command", parsed.taskType)
        assertNull(parsed.reportPath)
        assertNull(parsed.subtaskInfo)
        assertTrue(parsed.summary.contains("Background command completed"))
        assertTrue(parsed.summary.contains("Exit code: 0"))
        assertTrue(parsed.summary.contains("BUILD SUCCESSFUL"))
    }

    @Test
    fun testParseBackgroundTaskTimerFired() {
        val xml = """
            <event_message type="background_task_completed" taskId="tm_abc123" taskType="timer" status="completed">
            ⏰ Timer fired: Reminder to check build
            </event_message>
        """.trimIndent()

        val parsed = parseEventMessage(xml)
        assertNotNull(parsed)
        assertEquals("background_task_completed", parsed.eventType)
        assertEquals("timer", parsed.taskType)
        assertEquals("completed", parsed.status)
        assertTrue(parsed.summary.contains("Timer fired"))
    }

}
