package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.models.AddRequirementInput
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.models.CustomModelEntry
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 看板卡片详情页「制定开发计划」轻量按钮契约：
 *
 * - UI：真 [ArRequirementDetailPage] 渲染按钮，点击上抛 (id, 当前标题)；
 * - VM：真 [ArRealHost]（临时目录内 MederiAiCore）建会话 + 首条用户消息全文 = i18n 中文模板。
 *
 * 观察值写 build/arui-plan-button-observations.json（1=通过 / 0=失败），供 checkCommand 取证。
 */
@OptIn(ExperimentalTestApi::class)
class ArPlanButtonTest {

    private companion object {
        val observations = linkedMapOf<String, String>()

        fun recordObservation(key: String, passed: Boolean) {
            observations[key] = if (passed) "1" else "0"
            val file = File("build/arui-plan-button-observations.json").apply { parentFile.mkdirs() }
            file.writeText(
                observations.entries.joinToString(prefix = "{", postfix = "}") { (entryKey, value) ->
                    "\"$entryKey\": \"$value\""
                },
                Charsets.UTF_8,
            )
        }
    }

    /** 真桥轮询：谓词可能需要读真 core（suspend），保持既有非 suspend 谓词调用兼容。 */
    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun detailPagePlanButtonClickEmitsIdAndTitle() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val emitted = mutableListOf<Pair<String, String>>()
        var passed = false
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 1200.dp, height = 760.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-plan-button"),
                        ) {
                            ArRequirementDetailPage(
                                requirement = ArRequirementItem(
                                    id = "req-plan-btn",
                                    projectId = "ws",
                                    title = "计划按钮卡",
                                    status = ArRequirementStatus.BACKLOG,
                                ),
                                onClose = {},
                                onPlanDevelopment = { id, title -> emitted.add(id to title) },
                            )
                        }
                    }
                }
                onNodeWithTag("ar-task-plan-button").performScrollTo().performClick()
                runOnIdle {
                    passed = emitted == listOf("req-plan-btn" to "计划按钮卡")
                    assertEquals(listOf("req-plan-btn" to "计划按钮卡"), emitted)
                }
            }
        } finally {
            recordObservation("plan_button_visible", passed)
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun startRequirementPlanningCreatesSessionAndSendsTemplatedMessage() = runBlocking {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var passed = false
        try {
            withArRealHost { host ->
                val projectId = host.createProject("PlanBtn")
                // 真 core 的发送入口要求已选模型：配一个指向本地关闭端口的供应商（连接必快速失败），
                // 用户消息在 turn 启动前已入库，可据 core.listMessages 校验模板全文；不注入假仓储。
                val provider = host.core.createCustomProvider(
                    CreateCustomProviderInput(
                        name = "PlanBtnLocal",
                        baseUrl = "http://127.0.0.1:1/v1",
                        apiKey = "fixture-key",
                        customModels = listOf(CustomModelEntry(id = "plan-btn-model", name = "PlanBtnModel")),
                    ),
                ).getOrThrow()
                assertTrue(provider.models.any { it.name == "PlanBtnModel" })
                val created = host.core.addRequirement(
                    projectId,
                    AddRequirementInput(
                        type = "REQUIREMENT",
                        title = "计划按钮卡",
                        summary = "",
                        // core 对 REQUIREMENT 卡强制五章 PRD 门禁（BUG 卡豁免），测试夹具按真契约供给。
                        detail = "# 问题定义\n看板卡片缺少制定计划入口。\n# 范围边界\n仅详情页。\n" +
                            "# 需求与场景\n点击按钮新建会话。\n# 规则模型\n标题与 ID 进首条消息。\n" +
                            "# 验收标准\n会话与消息落库。",
                        status = "BACKLOG",
                    ),
                ).getOrThrow()
                val vm = ArWorkspaceViewModel(host.repository())
                val stateJob = launch { vm.uiState.collect {} }
                try {
                    until { vm.uiState.value.workspaces.any { it.id == projectId } }
                    vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                    until { vm.uiState.value.currentWorkspace.id == projectId }
                    // 切工作区会按工作区模型回填 currentModel，故模型选择必须排在切工作区之后。
                    until {
                        vm.uiState.value.settingsData.providers.any { provider ->
                            provider.models.any { it.name == "PlanBtnModel" }
                        }
                    }
                    val modelId = vm.uiState.value.settingsData.providers
                        .flatMap { it.models }.first { it.name == "PlanBtnModel" }.id
                    vm.processIntent(ArWorkspaceIntent.ChangeModel(modelId))
                    until { vm.uiState.value.currentModel == modelId }

                    vm.processIntent(
                        ArWorkspaceIntent.StartRequirementPlanning(created.id, created.title),
                    )
                    until {
                        vm.uiState.value.activeRoute == ArScreenRoute.WORKSPACE &&
                            vm.uiState.value.currentSession != null
                    }
                    val session = checkNotNull(vm.uiState.value.currentSession)
                    assertEquals(projectId, session.projectId)

                    val expected = "制定看板《计划按钮卡》(${created.id}) 的实施计划"
                    until {
                        host.core.listMessages(session.id).getOrThrow().any { message ->
                            message.role == ChatRole.User &&
                                message.blocks.filterIsInstance<ChatBlock.Text>().any { it.text == expected }
                        }
                    }
                    val firstUser = host.core.listMessages(session.id).getOrThrow()
                        .first { it.role == ChatRole.User }
                    val actual = firstUser.blocks.filterIsInstance<ChatBlock.Text>().joinToString("\n") { it.text }
                    assertEquals(expected, actual)
                    assertEquals(ArScreenRoute.WORKSPACE, vm.uiState.value.activeRoute)
                    passed = true
                } finally {
                    stateJob.cancel()
                    vm.viewModelScope.cancel()
                }
            }
        } finally {
            recordObservation("vm_intent_wired", passed)
            Locale.setDefault(previousLocale)
        }
    }
}
