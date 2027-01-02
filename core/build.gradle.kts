plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.kotlinSerialization)
}

group = "xyz.mederi"
version = "1.0.0"

// core 保持 KMP 模块身份，但当前实现是 JVM 侧逻辑（koog / SQLite JDBC / java.io）。
// ios/android/wasm 平台经 app:shared 的 AiCore 契约桥（ServerAiCore REST）访问，不直连 core，
// 故只声明 jvm 目标；后续 core 代码真正 KMP 化时再补其他目标。
kotlin {
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.koog.agents)
            implementation(libs.koog.skills)
            implementation(libs.koog.mcp)
            implementation(libs.koog.google.client)
            implementation(libs.kotlinx.coroutinesCore)
            implementation(libs.kotlinx.serializationJson)
            implementation(libs.sqldelight.sqlite.driver)
            implementation(libs.sqldelight.coroutines)
            implementation(libs.ktor.clientCore)
            implementation(libs.ktor.clientCio)
            implementation(libs.ktor.clientWebsockets)
            implementation(libs.ktor.sse)
            // Office 文档处理（JVM-only，无 KMP 替代品）：docx/xlsx/pptx 读写 + docx→HTML 预览
            implementation(libs.poi.ooxml)
            implementation(libs.mammoth)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.testJunit)
            implementation(libs.kotlinx.coroutinesCore)
            // FakeCdpServer 测试基座（ST2）：Ktor server CIO 引擎 + WS 插件（工件同 catalog ktor 版本、
            // 本地缓存已有）；仅测试类路径，不进入生产依赖树（生产 CDP 通讯是纯客户端）
            implementation(libs.ktor.serverCore)
            implementation("io.ktor:ktor-server-cio:${libs.versions.ktor.get()}")
            implementation("io.ktor:ktor-server-websockets:${libs.versions.ktor.get()}")
        }
    }
}

// 观测文件（TestObservations / WorkdirBootstrapContractTest 写入）声明为 jvmTest 任务输出：
// 验证命令 `rm -f core/build/test-obs.json && gradle ...` 删除该文件后，
// gradle 检测到输出缺失 → 任务失效 → 强制重跑测试 → 文件重建 → 后续 cat/python 成功。
// 正常开发（未删除）保持 up-to-date 优化不受影响。
// 注意：--rerun 是位置性任务选项（只附着紧前任务名），不能依赖它批量强制多个任务。
tasks.named<Test>("jvmTest") {
    outputs.file(layout.buildDirectory.file("test-obs.json"))
    outputs.file(layout.buildDirectory.file("workdir-bootstrap-observations.json"))
    outputs.file(layout.buildDirectory.file("paths-guard-observations.json"))
    outputs.file(layout.buildDirectory.file("project-plans-observations.json"))
    outputs.file(layout.buildDirectory.file("plan-suffix-observations.json"))
    outputs.file(layout.buildDirectory.file("tool-descriptions-observations.json"))
    outputs.file(layout.buildDirectory.file("mcp-project-observations.json"))
    outputs.file(layout.buildDirectory.file("mcp-event-observations.json"))
    outputs.file(layout.buildDirectory.file("mcp-autodisable-observations.json"))
}

sqldelight {
    databases {
        // 配置库：providers / api_keys / projects / mcp_servers —— 极小、低频写、事务一致，
        // 一个文件 = 全部软件配置，可单独备份迁移
        create("MederiConfigDatabase") {
            packageName.set("xyz.mederi.db.config")
            srcDirs("src/commonMain/sqldelight/config")
            dialect(libs.sqldelight.dialect.sqlite338)
        }
        // 数据库：sessions / message_history / diffs —— 高频写、开发期可随时删库重建
        create("MederiDataDatabase") {
            packageName.set("xyz.mederi.db.data")
            srcDirs("src/commonMain/sqldelight/data")
            dialect(libs.sqldelight.dialect.sqlite338)
        }
    }
}
