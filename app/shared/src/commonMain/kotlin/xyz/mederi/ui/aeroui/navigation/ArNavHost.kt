package xyz.mederi.ui.aeroui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.flow.StateFlow

/**
 * 三个主屏 entry 的内容注册表：只持有 Composable 内容，不持有导航状态。
 *
 * 内容由 [xyz.mederi.ui.aeroui.ArMainScreen] 注入（保持 ArNavHost 不依赖 UiState 细节），
 * 导航状态的唯一真理源在 VM 的 [StateFlow] backStack 中。
 */
data class ArNavEntries(
    val home: @Composable () -> Unit,
    val workspace: @Composable () -> Unit,
    val board: @Composable () -> Unit,
)

/**
 * Aero UI 的 **唯一** Navigation 3 装配点。
 *
 * 全项目所有 NavDisplay 只在本文本中构造；后续批次新增的 entry 一律在此注册，
 * 页面侧禁止自建 NavDisplay（避免第二处装配点导致回退栈语义分叉）。
 *
 * batch 1：ArMainScreen 内部 when(activeRoute) 主分发已拆成三个平级 entry；
 * backStack 由 VM 持有并作为 [StateFlow] 注入，这里只订阅渲染，不在组合内改栈。
 * 主屏之间为平级整栈替换（无返回链）；转场全部关闭，与迁移前无动画一致。
 * batch 2：栈尾追加的覆盖层 key 不交给 NavDisplay（见下方过滤注释），系统返回经 onBackPressed
 * 回流 VM 统一出口，仅收口覆盖层，主屏返回为 no-op。
 */
@Composable
fun ArNavHost(
    backStack: StateFlow<List<ArNavKey>>,
    entries: ArNavEntries,
    onBackPressed: () -> Unit,
) {
    val stack by backStack.collectAsStateWithLifecycle()

    // 覆盖层 key 只承载 VM 栈内的开闭顺序，不能参与 NavDisplay 场景选择：
    // 实测 fork 1.2.0 —— entryProvider 对未注册 key 抛 IllegalStateException("Unknown screen ...")，
    // 而默认 SinglePaneSceneStrategy 取 entries.last()。若把覆盖层 key 交给 NavDisplay（即便注册空
    // entry {}），栈顶场景就会变成空内容，主屏被整屏替换 → 渲染形态回归。故在渲染层过滤掉覆盖层
    // key，NavDisplay 永远只看主屏栈底；覆盖层组件仍在 ArMainScreen 根部按 UiState 独立叠加渲染。
    val displayStack = remember(stack) { stack.filter { it !is ArOverlayKey } }
    NavDisplay(
        backStack = displayStack,
        modifier = Modifier.fillMaxSize(),
        onBack = onBackPressed,
        entryProvider = entryProvider<NavKey> {
            entry<ArHomeKey> { entries.home() }
            entry<ArWorkspaceKey> { entries.workspace() }
            entry<ArBoardKey> { entries.board() }
        },
        sizeTransform = null,
        transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        popTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
        predictivePopTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
    )
}
