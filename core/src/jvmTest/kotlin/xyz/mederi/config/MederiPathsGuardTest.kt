package xyz.mederi.config

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 守卫测试：core 生产源码（commonMain + jvmMain）禁止散拼注册目录名字面量。
 *
 * 注册目录名的唯一分配点 = [MederiPaths]（双根注册表：工作目录下的 core 自管槽位 +
 * 应用层槽位）。新代码若直接写 `"plan-evidence"` / `"auth"` 等带引号字面量，会绕过
 * 注册表而在其它目录重新拼路径，ST3 的双根收敛与 ST0 的项目级计划根随即失效——本测试钉死这一回归路径。
 *
 * 判定规则 = 行文本出现带引号的完整字面量（如 `"browser"`）；注释中的裸目录名、
 * 标识符名、路径片段（如 "/tmp/workspace-snapshots"）不算散拼。
 * "data" / "skills" 是通用词，误报不可控，不在扫描清单内。
 *
 * 规则与豁免：
 * - 只扫 main sources（commonMain + jvmMain），不扫测试源码——测试里的硬编码路径是
 *   行为断言（真实落盘位置必须逐字节符合注册表），保留合理。
 * - [MederiPaths.kt] 自身豁免：注册表就是字面量的唯一分配点。
 * - 显式豁免清单 [exemptedOccurrences]：仅收"同名的非路径用途"字面量（wire 序列化名、
 *   事件 payload key 等），它们随协议/标识符变化，不指向磁盘目录；随代码标识符改名。
 *   条目不命中（行号漂移/字面量已删除）时测试同样失败，强制同步清单。
 *
 * 无论断言成功或失败，先把实测命中数写入 core/build/paths-guard-observations.json，
 * 供验收命令采集（失败时该文件同样反映真实命中数）。
 */
class MederiPathsGuardTest {

    /** key = "relDir/relFile:行号"（相对各自扫描根），value = 理由；须写明非路径用途。 */
    private val exemptedOccurrences: Map<String, String> = linkedMapOf(
        "commonMain/kotlin/xyz/mederi/tools/ToolName.kt:102" to
            "工具枚举的 @SerialName wire 名（LLM 协议里的 browser 工具名），非磁盘目录",
        "commonMain/kotlin/xyz/mederi/tools/ToolName.kt:103" to
            "与 @SerialName 一一对应的工具枚举 value（LLM 协议名），非磁盘目录",
        "commonMain/kotlin/xyz/mederi/browser/BrowserConstants.kt:48" to
            "事件 payload key 常量 BrowserConstants.EventPayloadKeys.BROWSER，非磁盘目录",
        "commonMain/kotlin/xyz/mederi/browser/BrowserTaskManager.kt:516" to
            "事件 payload 的 map key（与 BrowserConstants.EventPayloadKeys.BROWSER 同值），非磁盘目录",
    )

    /** 注册目录名（不含通用词 data / skills），只认带引号的完整字符串字面量。 */
    private val registeredLiterals = listOf(
        "plan-evidence", "auth", "debug", "projects", "worktrees", "workspace-snapshots", "browser", "mermaid",
        // shadow 已注册为 MederiPaths.SHADOW_DIR_NAME / shadowDir；生产源码除注册表自身外不得散拼。
        // 当前无同名非路径用途字面量，故 exemptedOccurrences 无需新增条目。
        "shadow",
    ).map { "\"$it\"" }

    @Test
    fun productionSourcesMustNotHardcodeRegisteredDirectoryNames() {
        val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "gradlew").exists() }
        val violations = mutableListOf<String>()
        val matchedExemptions = mutableSetOf<String>()
        scanSourceDir(repo, "core/src/commonMain", violations, matchedExemptions)
        scanSourceDir(repo, "core/src/jvmMain", violations, matchedExemptions)

        // 先落档再断言：即使命中数 > 0 导致失败，观测文件也如实反映守卫抓到的散拼数量。
        File(repo, "core/build/paths-guard-observations.json")
            .apply { parentFile?.mkdirs() }
            .writeText("{\"UNREGISTERED_LITERALS\": \"${violations.size}\"}\n", Charsets.UTF_8)

        assertTrue(
            violations.isEmpty(),
            buildString {
                appendLine("core 生产源码存在散拼的注册目录名字面量（命中文件:行与原文如下）。")
                appendLine("目录名的唯一分配点是 xyz.mederi.config.MederiPaths——请改为引用注册表常量或注入的路径值：")
                appendLine("  MederiPaths.DEBUG_DIR_NAME / PROJECTS_DIR_NAME / PLAN_EVIDENCE_DIR_NAME / WORKSPACE_SNAPSHOTS_DIR_NAME 等注册名常量")
                appendLine("  MederiPaths.debugDir / projectsDir / planEvidenceDir / workspaceSnapshotsDir 等实例路径")
                appendLine("确属非路径用途（wire 名、事件 key 等）的同名字面量可加入 exemptedOccurrences 显式豁免（须写明理由）。")
                appendLine()
                violations.forEach { appendLine("  $it") }
            }
        )
        val stale = exemptedOccurrences.keys - matchedExemptions
        assertTrue(
            stale.isEmpty(),
            "守卫测试豁免清单存在失效条目（行号漂移或字面量已不存在），请同步 exemptedOccurrences：\n" +
                stale.joinToString("\n") { "  $it" }
        )
    }

    private fun scanSourceDir(
        repo: File,
        relDir: String,
        violations: MutableList<String>,
        matchedExemptions: MutableSet<String>,
    ) {
        val root = File(repo, relDir)
        if (!root.isDirectory) return
        root.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .filterNot { it.name == "MederiPaths.kt" }
            .forEach { file ->
                // 统一归一化为 '/'：Windows 上 absolutePath 是 '\' 分隔，会导致豁免 key 查不到而误报
                val rel = file.absolutePath.removePrefix(root.absolutePath)
                    .trimStart('/', '\\')
                    .replace('\\', '/')
                file.readLines().forEachIndexed { index, line ->
                    if (registeredLiterals.any { line.contains(it) }) {
                        val key = "${relDir.removePrefix("core/src/")}/$rel:${index + 1}"
                        val reason = exemptedOccurrences[key]
                        if (reason == null) {
                            violations += "$key: $line"
                        } else {
                            matchedExemptions += key
                        }
                    }
                }
            }
    }
}
