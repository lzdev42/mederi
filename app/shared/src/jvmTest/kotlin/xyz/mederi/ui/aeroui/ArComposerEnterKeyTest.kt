package xyz.mederi.ui.aeroui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArChatComposer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST2 回车行为验收（ArChatComposer 单独渲染，真实 Compose 键盘事件）。
 *
 * 修复点：`onPreviewKeyEvent`（捕获阶段）在 BasicTextField 消费回车之前统一拦截——
 * 裸回车发送且不插入换行；Shift+Enter 在当前光标处精准插入换行；回滚态纯回车提交。
 *
 * 用例名是采集器的匹配键：
 * - ac-k1-enter-sends：普通态裸 Enter → onSend 触发一次、文本零换行；
 * - ac-k2-shift-enter-newline：普通态 Shift+Enter → 零发送、光标处插入换行、后续输入落在新行；
 * - ac-k3-rollback-enter-sends：回滚编辑态裸 Enter → 提交一次、未触发取消。
 */
@OptIn(ExperimentalTestApi::class)
class ArComposerEnterKeyTest {

    private fun fakeWorkspace() =
        ArWorkspaceItem(id = "w1", name = "Demo", path = "/tmp/demo")

    /** ac-k1：普通输入态裸回车发送，且 BasicTextField 不插入换行。 */
    @Test
    fun enterKeySendsWithoutInsertingNewline() {
        runDesktopComposeUiTest(width = 900, height = 500) {
            val textState = mutableStateOf("hello")
            var sendCount = 0
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArChatComposer(
                        workspace = fakeWorkspace(),
                        currentBranch = "main",
                        currentSandbox = "full",
                        currentPlanApproval = "auto",
                        currentModel = "nex-n2.6",
                        currentReasoning = "HIGH",
                        value = textState.value,
                        onValueChange = { textState.value = it },
                        onSend = { sendCount++ },
                        onWorkspaceChipClick = {},
                        onSelectBranch = {},
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onSelectModel = {},
                        onSelectReasoning = {},
                    )
                }
            }
            val composer = onNode(hasSetTextAction())
            composer.performClick()
            composer.performKeyInput { pressKey(Key.Enter) }
            runOnIdle {
                assertEquals(1, sendCount, "裸回车应触发一次 onSend")
                assertEquals(0, textState.value.count { it == '\n' }, "回车不应插入换行")
            }
            val newlines = textState.value.count { it == '\n' }
            println("ACCEPTANCE_JSON:{\"ac-k1-enter-sends\":\"sent=$sendCount|newlines=$newlines\"}")
        }
    }

    /** ac-k2：普通输入态 Shift+Enter 在当前光标处插入换行（不发送），后续输入落在新行。 */
    @Test
    fun shiftEnterInsertsNewlineWithoutSending() {
        runDesktopComposeUiTest(width = 900, height = 500) {
            val textState = mutableStateOf("line1")
            var sendCount = 0
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArChatComposer(
                        workspace = fakeWorkspace(),
                        currentBranch = "main",
                        currentSandbox = "full",
                        currentPlanApproval = "auto",
                        currentModel = "nex-n2.6",
                        currentReasoning = "HIGH",
                        value = textState.value,
                        onValueChange = { textState.value = it },
                        onSend = { sendCount++ },
                        onWorkspaceChipClick = {},
                        onSelectBranch = {},
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onSelectModel = {},
                        onSelectReasoning = {},
                    )
                }
            }
            val composer = onNode(hasSetTextAction())
            composer.performClick()
            composer.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            composer.performTextInput("line2")
            runOnIdle {
                assertEquals(0, sendCount, "Shift+Enter 不应触发 onSend")
                assertTrue(textState.value.contains('\n'), "Shift+Enter 应插入换行")
                assertTrue(textState.value.contains("line1"))
                assertTrue(textState.value.contains("line2"))
            }
            val hasNewline = textState.value.contains('\n')
            println("ACCEPTANCE_JSON:{\"ac-k2-shift-enter-newline\":\"sent=$sendCount|hasNewline=$hasNewline\"}")
        }
    }

    /** ac-k3：回滚编辑态纯回车直接提交（旧实现仅响应 Ctrl/Meta+Enter）。 */
    @Test
    fun rollbackModeEnterSubmits() {
        runDesktopComposeUiTest(width = 900, height = 500) {
            val textState = mutableStateOf("edited")
            var sendCount = 0
            var cancelCount = 0
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArChatComposer(
                        workspace = fakeWorkspace(),
                        currentBranch = "main",
                        currentSandbox = "full",
                        currentPlanApproval = "auto",
                        currentModel = "nex-n2.6",
                        currentReasoning = "HIGH",
                        value = textState.value,
                        onValueChange = { textState.value = it },
                        onSend = { sendCount++ },
                        onWorkspaceChipClick = {},
                        onSelectBranch = {},
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onSelectModel = {},
                        onSelectReasoning = {},
                        rollbackDraft = ArRollbackDraft(targetMessageId = "m1", text = "edited"),
                        onCancelRollback = { cancelCount++ },
                    )
                }
            }
            val composer = onNode(hasSetTextAction())
            composer.performClick()
            composer.performKeyInput { pressKey(Key.Enter) }
            runOnIdle {
                assertEquals(1, sendCount, "回滚态纯回车应提交一次")
                assertEquals(0, cancelCount, "回滚态纯回车不应触发取消")
            }
            println("ACCEPTANCE_JSON:{\"ac-k3-rollback-enter-sends\":\"sent=$sendCount|cancelled=$cancelCount\"}")
        }
    }
}
