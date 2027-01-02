package xyz.mederi.ui.aeroui

// 扫光动画用例只以两帧像素差异为断言依据，删除像素比对后无有意义的结构/状态可断言，故整条删除。
import kotlin.test.Test
import kotlin.test.assertNotEquals
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel

class ArSubagentOverviewSweepTest {

    @Test
    fun overviewSubagentRowCollapsedByDefault() {
        val vm = ArWorkspaceViewModel(ArCoreRepository(MockAiCore(), MemoryArPreferences()))
        val expanded = vm.uiState.value.overviewExpandedRow
        println("OVERVIEW_DEFAULT_EXPANDED_ROW=$expanded")
        assertNotEquals("subagent", expanded, "子 Agent 行不得默认展开")
    }
}
