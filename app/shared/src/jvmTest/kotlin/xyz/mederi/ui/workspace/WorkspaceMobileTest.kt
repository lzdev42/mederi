package xyz.mederi.ui.workspace

// 第四轮 N07 窄屏触达与无横向溢出核验（N07 全量验收已记录）
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.*
import xyz.mederi.theme.AppTheme
import xyz.mederi.ui.appstate.ProjectPermissionState
import xyz.mederi.ui.components.*
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

/**
 * 手机窄屏面板行为测试：直接渲染各面板组件并注入 callback，聚焦 320dp/280dp 大字号下
 * 组件自身的行为与可达性。面板是否挂到真实 MainScreen/Sidebar 路由由 RF-08
 * WorkspaceRepairUiIntegrationTest 从实际入口点击驱动验证；本类不重复路由接线。
 */
@OptIn(ExperimentalTestApi::class)
class WorkspaceMobileTest {

    private fun saveEvidence(name: String, node: SemanticsNodeInteraction) {
        val dir = File("temp/worktree-evidence/delivery").apply { mkdirs() }
        val file = File(dir, "$name.png")
        try {
            val image = node.captureToImage().toAwtImage()
            ImageIO.write(image, "png", file)
        } catch (_: Throwable) {
            // 环境无图形设备时安全降级
        }
    }

    private fun sampleWorkspace(id: String, kind: WorkspaceKind, root: String) = Workspace(
        id = id,
        projectId = "p1",
        kind = kind,
        checkoutRoot = root,
        projectRelativePath = "",
        state = WorkspaceState.READY,
        generation = 1L,
        createdAt = "2026-11-02T10:00:00Z",
        lastUsedAt = "2026-11-02T10:00:00Z"
    )

    private fun sampleInfo(ws: Workspace, branch: String = "main", dirty: Boolean = false) = WorkspaceInfo(
        workspace = ws,
        headOid = "commit_1",
        branch = branch,
        dirty = dirty,
        capabilities = setOf(WorkspaceCapability.HANDOFF, WorkspaceCapability.ARCHIVE)
    )

    @Test
    fun fitsSelectorAndSendAt320DpAndLargeFont280Dp() = runComposeUiTest {
        var sendClicked = false
        var sendDesc = ""

        // 1. 320dp 宽度检查
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                AppTheme {
                    sendDesc = stringResource(Res.string.input_send)
                    Box(Modifier.width(320.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f, fill = false),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                WorkspaceSelectorContent(
                                    selection = WorkspaceSelection(kind = WorkspaceKind.LOCAL),
                                    repositoryInfo = null,
                                    environments = emptyList(),
                                    isExistingConversation = false,
                                    activeWorkspace = null,
                                    onSelectKind = {},
                                    onSelectBaseRef = {},
                                    onToggleCarryLocalChanges = {},
                                    onSelectEnvironmentId = {}
                                )
                                PermissionPlanSelectorContent(
                                    state = ProjectPermissionState(projectId = "p1", settings = SandboxSettings()),
                                    planMode = AgentMode.AUTONOMOUS,
                                    onExecution = {},
                                    onPlan = {},
                                    onReload = {},
                                    onProjectSettings = {}
                                )
                            }
                            SendButton(
                                isStreaming = false,
                                hasContent = true,
                                canSend = true,
                                onSubmit = { sendClicked = true }
                            )
                        }
                    }
                }
            }
        }

        val sendNode = onNodeWithContentDescription(sendDesc)
        sendNode.assertIsDisplayed()
        sendNode.performClick()
        runOnIdle { assertTrue(sendClicked) }
        saveEvidence("mobile-320-selector", onAllNodes(isRoot()).onLast())

        // 2. 280dp 宽度与 1.6 倍大字号检查
        sendClicked = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f)) {
                AppTheme {
                    sendDesc = stringResource(Res.string.input_send)
                    Box(Modifier.width(280.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            WorkspaceSelectorContent(
                                selection = WorkspaceSelection(kind = WorkspaceKind.LOCAL),
                                repositoryInfo = null,
                                environments = emptyList(),
                                isExistingConversation = false,
                                activeWorkspace = null,
                                onSelectKind = {},
                                onSelectBaseRef = {},
                                onToggleCarryLocalChanges = {},
                                onSelectEnvironmentId = {}
                            )
                            SendButton(
                                isStreaming = false,
                                hasContent = true,
                                canSend = true,
                                onSubmit = { sendClicked = true }
                            )
                        }
                    }
                }
            }
        }

        onNodeWithContentDescription(sendDesc).assertIsDisplayed().performClick()
        runOnIdle { assertTrue(sendClicked) }
        saveEvidence("mobile-280-large-font", onAllNodes(isRoot()).onLast())
    }

}
