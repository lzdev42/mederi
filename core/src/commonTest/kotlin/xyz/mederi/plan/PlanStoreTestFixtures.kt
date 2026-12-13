package xyz.mederi.plan

import xyz.mederi.config.MederiPaths
import java.io.File

/**
 * 测试夹具：用与生产装配完全相同的路径解析规则，为临时工作根建立项目计划根。
 * 测试里的 `workingRoot` 就是一个隔离的临时软件工作目录，项目仓库另行放置。
 */
internal fun testProjectPlansRoot(workingRoot: File, projectId: String = "test-proj"): File =
    MederiPaths.projectPlansRoot(File(workingRoot, MederiPaths.PROJECTS_DIR_NAME), projectId)

internal fun testPlanStore(workingRoot: File, projectId: String = "test-proj"): PlanStore =
    PlanStore(projectId, testProjectPlansRoot(workingRoot, projectId))
