package xyz.mederi.ui.aeroui.settings

/**
 * 工作目录路径警示档位（纯 UI 提示，不改变写入行为）。
 */
enum class WorkdirAdvisory {
    NONE,
    WARN_C_DRIVE,
}

/**
 * 工作目录警示纯函数：仅在 Windows 上，路径（去掉 `~` 家目录简写后）以 `C:\` / `C:/` 开头时告警。
 *
 * 平台判定由调用方注入（commonMain 不碰 java.*），便于 anywhere 运行与单元测试。
 */
fun workingDirectoryAdvisory(path: String, isWindows: Boolean): WorkdirAdvisory {
    if (!isWindows) return WorkdirAdvisory.NONE
    val normalized = path.trim().removePrefix("~")
    return if (WORKING_DIRECTORY_C_DRIVE.containsMatchIn(normalized)) WorkdirAdvisory.WARN_C_DRIVE else WorkdirAdvisory.NONE
}

private val WORKING_DIRECTORY_C_DRIVE = Regex("^[Cc]:[\\\\/]")
