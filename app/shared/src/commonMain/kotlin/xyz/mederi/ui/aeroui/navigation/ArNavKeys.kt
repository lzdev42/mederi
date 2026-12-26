package xyz.mederi.ui.aeroui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * Aero UI 的 Navigation 3 键体系（全项目唯一）。
 *
 * - sealed 层级：后续批次可继续追加覆盖层 Key（需求详情等），并保持穷尽匹配；
 * - 全部 [@Serializable]：保持与 Navigation 3 的 NavKey 契约一致，后续批次覆盖层 key 可继续追加；
 * - batch 1：三个主屏 key 分别注册为 NavDisplay entry；backStack 由 VM 持有，栈尾投影为
 *   UiState.activeRoute（WELCOME 无写入方，归入 HOME entry）。
 * - batch 2：追加覆盖层 key 系。覆盖层不 entry 化（渲染仍在 ArMainScreen 根部按 UiState 叠加），
 *   这些 key 只进 VM 的 backStack 承载开闭顺序 [主屏key, 覆盖层key...]，不参与路由投影/场景选择。
 */
@Serializable
sealed interface ArNavKey : NavKey

/** 首页主屏 key（WELCOME 状态亦投影到此 entry）。 */
@Serializable
data object ArHomeKey : ArNavKey

/** 工作台主屏 key。 */
@Serializable
data object ArWorkspaceKey : ArNavKey

/** 看板主屏 key。 */
@Serializable
data object ArBoardKey : ArNavKey

/**
 * 覆盖层 key 系（batch 2）：仅承载栈内开闭顺序，不注册 NavDisplay entry。
 *
 * 参数仍在 UiState 字段中（reader / planDetail / activeDocDrawer / settings / diagnostic），
 * 后续批次若改为 entry 化，再把参数搬进具体 key。
 */
@Serializable
sealed interface ArOverlayKey : ArNavKey

/** 统一阅读外壳（MODAL / DRAWER）覆盖层。 */
@Serializable
data object ArReaderOverlayKey : ArOverlayKey

/** 计划详情覆盖层。 */
@Serializable
data object ArPlanDetailOverlayKey : ArOverlayKey

/** 全局文档抽屉覆盖层。 */
@Serializable
data object ArDocDrawerOverlayKey : ArOverlayKey

/** 设置弹窗覆盖层。 */
@Serializable
data object ArSettingsOverlayKey : ArOverlayKey

/** 会话诊断弹窗覆盖层。 */
@Serializable
data object ArDiagnosticOverlayKey : ArOverlayKey

/** 需求详情整窗页（批次 3）：栈承载开闭，渲染仍在 ArMainScreen 覆盖层。 */
@Serializable
data object ArRequirementDetailOverlayKey : ArOverlayKey
