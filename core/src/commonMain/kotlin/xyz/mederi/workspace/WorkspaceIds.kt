package xyz.mederi.workspace

/**
 * 工作区 ID 生成唯一分配点。
 * LOCAL 工作区由项目下所有本地会话共享，其 ID 必须全项目一致派生（全 projectId，不截断）。
 */
object WorkspaceIds {
    fun localId(projectId: String): String = "ws_local_$projectId"
}
