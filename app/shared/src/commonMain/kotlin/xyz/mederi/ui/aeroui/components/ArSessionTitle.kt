package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_session_untitled
import org.jetbrains.compose.resources.stringResource

/** core 新建会话的默认标题，也是 `SessionTitleService` 判定「尚未自动命名」的哨兵值。 */
internal const val CORE_DEFAULT_SESSION_TITLE = "New Session"

/**
 * 纯展示映射（[untitledLabel] 由调用方经 `stringResource` 提供）：
 * core 默认标题在 AI 改名完成前显示为本地化占位，其余标题原样展示，不伪造业务数据。
 */
internal fun resolveSessionDisplayTitle(title: String, untitledLabel: String): String =
    if (title == CORE_DEFAULT_SESSION_TITLE) untitledLabel else title

/**
 * 会话标题的统一展示入口：所有会话名展示点共用，避免把 core 内部默认标题暴露给用户。
 * 只影响显示——改名草稿、搜索与仓储写操作仍使用真实 `ArSessionItem.title`。
 */
@Composable
internal fun arSessionDisplayTitle(title: String): String =
    resolveSessionDisplayTitle(title, stringResource(Res.string.ar_session_untitled))
