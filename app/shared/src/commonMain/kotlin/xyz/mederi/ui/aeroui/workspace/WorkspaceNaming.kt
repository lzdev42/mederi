package xyz.mederi.ui.aeroui.workspace

/**
 * 桌面端「新建工作区」的默认命名规则（纯函数，无平台依赖）：
 *
 * 默认名 = 所选目录的末级目录名；若与已有工作区名称重名，依次尝试 `目录名 (1)`、`目录名 (2)` … 直到不重名
 * （括号前带一个空格，与用户确认的格式一致）。
 *
 * @param directory 用户经原生目录选择框选中的目录路径。
 * @param existingNames 当前已有工作区名称集合（判断重名的唯一依据）。
 */
internal fun defaultWorkspaceName(directory: String, existingNames: Collection<String>): String {
    val base = directoryBasename(directory)
    val taken = existingNames.map { it.trim() }.toSet()
    if (base !in taken) return base
    var seq = 1
    while ("$base ($seq)" in taken) seq++
    return "$base ($seq)"
}

/**
 * 取路径末级目录名：兼容 `/` 与 `\` 分隔、忽略末尾分隔符；
 * 纯根路径（如 `/`）去分隔符后为空，回落为去空白后的原串，保证返回值非空。
 */
internal fun directoryBasename(directory: String): String {
    val trimmed = directory.trim().trimEnd('/', '\\')
    if (trimmed.isEmpty()) return directory.trim()
    val cut = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
    return trimmed.substring(cut + 1)
}
