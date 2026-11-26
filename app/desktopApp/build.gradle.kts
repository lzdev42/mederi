import org.gradle.language.jvm.tasks.ProcessResources
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

dependencies {
    implementation(project(":app:shared"))
    implementation(project(":core"))
    implementation(libs.koog.agents)
    implementation(libs.ktor.clientCio)
    implementation(libs.kotlinx.serializationJson)

    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)

    // cloudflared 隧道：pty4j 以真实 pty 挂起子进程，本进程（含 kill -9）退出时内核向
    // pty 前台进程组发 SIGHUP 使 cloudflared 随之退出（"终端关了进程就死"的语义）。
    // JVM-only 库，无 KMP 替代品，desktop 专属，放这里不进 shared。
    implementation(libs.pty4j)

    // 内置 JCEF 浏览器（多 tab = KBPage）：desktop 宿主专属，UI 端浏览器宿主用。
    // 与 inkcompose 的 mermaid JCEF worker 共用同一 KBrowser 运行时（useOsr=true）。
    implementation(libs.kbrowser)

    // 图标库：用于浏览器工具栏后退、前进、刷新等图标
    implementation(libs.composeIcons.feather)

    testImplementation(libs.kotlin.test)
}

// ------------------------------------------------------------------
// 自托管 wasmJs Web UI：
// 1. Hot Reload / 开发跳过 wasmJs 编译，避免拖慢热重载循环。
// 2. 打包时使用优化版 productionExecutable，平时 run 时使用未优化的 developmentExecutable。
// ------------------------------------------------------------------
val skipWasm = providers.gradleProperty("mederi.skipWasm")
    .map { it.toBoolean() }
    .orElse(
        providers.provider {
            gradle.startParameter.taskNames.any { name ->
                listOf("hot", "reload").any { name.contains(it, ignoreCase = true) }
            }
        }
    ).get()

val isPackageBuild = if (skipWasm) false else providers.gradleProperty("mederi.wasm.optimize")
    .map { it.toBoolean() }
    .orElse(
        providers.provider {
            gradle.startParameter.taskNames.any { name ->
                listOf("package", "dist", "assemble", "createDistributable").any {
                    name.contains(it, ignoreCase = true)
                }
            }
        }
    ).get()

val wasmJsTaskName = if (isPackageBuild) "wasmJsBrowserDistribution" else "wasmJsBrowserDevelopmentExecutableDistribution"
val wasmJsDirName = if (isPackageBuild) "productionExecutable" else "developmentExecutable"
logger.lifecycle("DesktopApp wasmJs mode: skipWasm=$skipWasm, isPackageBuild=$isPackageBuild, task=$wasmJsTaskName, dir=$wasmJsDirName")

val wasmJsDistTask = if (skipWasm) null else {
    evaluationDependsOn(":app:webApp")
    project(":app:webApp").tasks.named(wasmJsTaskName)
}

val checkout = rootProject.layout.projectDirectory.asFile
val checkoutRuntimeRevision = if (checkout.resolve(".git").exists()) {
    val revision = providers.exec {
        workingDir(checkout)
        commandLine("git", "rev-parse", "--verify", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText
    val scriptsMatchRevision = providers.exec {
        workingDir(checkout)
        commandLine("git", "diff", "--quiet", "HEAD", "--", "scripts/runtime/install.sh", "scripts/runtime/install.ps1")
        isIgnoreExitValue = true
    }.result
    revision.zip(scriptsMatchRevision) { hash, diff ->
        if (diff.exitValue == 0) hash.trim() else ""
    }
} else providers.provider { "" }

// Only ship the revision. Both the app and the terminal retrieve the public scripts at that revision.
val runtimeScriptRevision = providers.gradleProperty("mederi.runtimeScriptRevision").map { hash ->
    require(hash.matches(Regex("[0-9a-f]{40}"))) { "mederi.runtimeScriptRevision must be a full Git commit SHA." }
    hash
}.orElse(checkoutRuntimeRevision)
val runtimeRevisionFile = layout.buildDirectory.file("generated/runtime-revision/revision.txt")
val generateRuntimeRevision = tasks.register("generateRuntimeRevision") {
    val revision = runtimeScriptRevision
    val output = runtimeRevisionFile
    inputs.property("revision", revision)
    outputs.file(output)
    doLast {
        output.get().asFile.apply {
            parentFile.mkdirs()
            writeText(revision.get())
        }
    }
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(generateRuntimeRevision)
    if (wasmJsDistTask != null) {
        dependsOn(wasmJsDistTask)
        from(project(":app:webApp").layout.buildDirectory.dir("dist/wasmJs/$wasmJsDirName")) {
            into("static")
            exclude("**/*.map")
        }
    }
    from(runtimeRevisionFile) {
        into("runtime")
    }
}

tasks.withType<Tar> {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.withType<Zip> {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

compose.desktop {
    application {
        mainClass = "xyz.mederi.MainKt"
        providers.gradleProperty("mederi.releaseJavaHome").orNull?.let { javaHome = it }
        jvmArgs += listOf(
            "--enable-native-access=jcef",
            "--add-opens=jcef/com.jetbrains.cef.remote.browser=ALL-UNNAMED",
            "--add-opens=jcef/com.jetbrains.cef.remote=ALL-UNNAMED"
        )

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Mederi"
            packageVersion = "1.0.0"
            description = "Mederi"
            copyright = "© 2026 Mederi"
            vendor = "Mederi"

            macOS {
                bundleID = "xyz.mederi"
                dockName = "Mederi"
                iconFile.set(project.file("src/main/resources/icons/icon.icns"))
            }
            windows {
                iconFile.set(project.file("src/main/resources/icons/icon.ico"))
            }
            linux {
                packageName = "mederi"
                iconFile.set(project.file("src/main/resources/icons/icon.png"))
            }

            modules(
                "java.instrument",
                "java.naming",
                "java.security.jgss",
                "java.sql",
                "java.xml.crypto",
                "jdk.httpserver",
                "jcef",
                "jdk.jfr",
                "jdk.management",
                "jdk.security.auth",
                "jdk.unsupported"
            )
        }

        buildTypes.release.proguard {
            isEnabled.set(false)
        }
    }
}
