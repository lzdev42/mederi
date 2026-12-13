# Compose Multiplatform 2026 年最新动态调研

> 调研日期：2026-12-07（Asia/Shanghai）。面向已在用 CMP 的四平台项目（Android / Desktop / iOS / wasmJs），
> 给出版本时间线、平台支持变化、渲染与性能、生态变化，以及可落地的升级建议。
> 每条重要结论标注来源链接，并区分 **[事实]**（官方发布/文档原文）与 **[推断/建议]**（基于事实的判断）。
> 当前项目基线（调研时实读 `gradle/libs.versions.toml`）：CMP `1.13.0`、Kotlin `2.4.21`、
> AGP `9.4.1`、compileSdk `37`、Material3 `1.13.0`、Coil `3.6.3`、Ktor `3.6.2`。

---

## 1. 一句话结论

[事实] 2026 年 CMP 发布节奏明显加快到约每 3–4 个月一个 minor（1.10 → 1.13），
且已连续三代同时推进 iOS 体验、web 滚动与字体、Desktop 启动与窗口 API。
[推断] 对已在用四平台的项目，价值最高的升级路径不是“追最新”，而是：
① 先把 Android 构建门槛（compileSdk 37.1 + AGP 9.1.1+）处理干净；
② 再按 iOS 原生文本输入、web 字体回退、Desktop AOT 三项“有体感”的改进逐项灰度启用。
Web 目标（wasmJs）**仍为 Beta**，但底层 Kotlin/Wasm 已于 2026-12-02 转 Stable，
这意味着 web 的风险重心从“语言目标未稳”转移到“CMP web API 面仍在收敛”。

---

## 2. 关键版本号与发布时间线

### 2.1 Compose Multiplatform（CMP）主线

| 版本 | 发布日期（官方博客/GitHub） | 关键里程碑 |
|---|---|---|
| 1.8.0 | 2025-05-06 | **iOS 转 Stable/production-ready**；并发渲染（opt-in）引入 |
| 1.9.0 | 2025-09-22 | **Web（Wasm）转 Beta**；iOS 帧率可配、文本输入可定制 |
| 1.10.0 | 2026-01-13 | 统一 `@Preview`；**Navigation 3 支持非 Android 目标**；Compose Hot Reload 转 Stable 并默认捆绑 |
| 1.11.0 | 2026-05-13/15 | iOS 实验性原生文本输入；**并发渲染默认开启**；UI 测试 v2；web 触摸/滚动重做 |
| 1.12.0 | 2026-08-25/26 | Hot Reload **MCP server（实验）**；web 自动字体回退；Desktop Window/Dialog API v2（实验） |
| 1.12.1 / 1.12.2 | 2026-09-22 / 2026-10-15 | 补丁；1.12.2 对应文档页仍标“latest”于 2026-10-15 快照 |
| 1.13.0 | 2026-12-01 | SwiftUI/UIKit 内容自适应尺寸；iOS 密码保存/自动填充；**WebGL interop（实验）**；Desktop AppCDS/AOT 启动加速 |

来源：
- 1.8.0 iOS Stable：https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready
- 1.9.0 Web Beta：https://blog.jetbrains.com/kotlin/2025/09/compose-multiplatform-1-9-0-compose-for-web-beta
- 1.10.0：https://blog.jetbrains.com/kotlin/2026/01/compose-multiplatform-1-10-0
- 1.11.0：https://blog.jetbrains.com/kotlin/2026/05/compose-multiplatform-1-11-0
- 1.12.0：https://blog.jetbrains.com/kotlin/2026/08/compose-multiplatform-1-12-0
- 1.13.0：https://blog.jetbrains.com/kotlin/2026/12/compose-multiplatform-1-13-0
- 兼容性总表（CMP↔Jetpack 对照、最低平台版本）：https://www.jetbrains.com/help/kotlin-multiplatform-dev/compose-compatibility-and-versioning.html

[事实] CMP 与 Jetpack Compose 的发布间隔通常为 1–3 个月（官方兼容性页）。
[事实] 1.13 起 Android 侧要求 `compileSdk 37.1`（见 §5）。

### 2.2 Jetpack Compose（Android 侧上游，CMP 跟随）

| 版本 | 日期 | 要点 |
|---|---|---|
| 1.9（BOM 2025.08） | 2025-08-13 | 高级阴影、2D 滚动、列表性能 |
| 1.10 / 1.11（BOM 2026.04.01） | 2026-04-22（1.11.0） | 测试框架 v2 成为默认；trackpad 记为 Mouse；实验性 Styles/MediaQuery/Grid/FlexBox |
| 1.12（BOM 2026.08.00） | 2026-08-12 | Mesh Gradients、Wide Color Gamut；**compileSdk 37 + 最低 AGP 9.1.1**；性能/测试改进 |
| 1.13（BOM 2026.11.01，另有快照标 2026.12 patch 1.13.1） | 2026-11-18 起稳定 | state-based `BasicTextField`；FlexBox/Grid/LazyLayoutCacheWindow 转 Stable（CMP 侧声明）；多项 deprecation |

来源：
- AndroidX 版本总表：https://developer.android.com/jetpack/androidx/versions
- Compose 发布页：https://developer.android.com/jetpack/androidx/releases/compose
- 1.12 发布博客：https://android-developers.googleblog.com/2026/08/jetpack-compose-august-2026-release.html
- 1.13 发布博客：https://developer.android.com/blog/posts/jetpack-compose-november-2026-release

> 注：不同时间点抓取的 AndroidX 总表快照会显示 1.12.1/1.13.0-beta/1.13.1 等中间态，
> 本文以“博客正式发布日期 + CMP 官方对照表”为准，不把 alpha/beta 混入稳定线。

### 2.3 Kotlin 语言/目标（决定 CMP 能用哪些平台能力）

| 版本 | 日期 | 与 CMP 直接相关的点 |
|---|---|---|
| 2.3.0 | 2025-12-16 | Native release 构建据称最高快 40%（第三方汇总其官方说明）；Wasm 二进制最高小 13% |
| 2.4.0 | 2026-06-03 | **Swift Export 转 Alpha、SwiftPM 依赖导入（Alpha/Experimental）、CMS GC 默认开启**；Wasm 增量编译默认开 |
| 2.4.20 | 2026-09-07 | Swift Export 增补 sealed/继承；CMP 1.13 alpha02 起以 Kotlin 2.4.20 为基线（native 最低 2.4.0、js/wasm 最低 2.4.20） |
| 2.5.0 | 2026-12-02 | **Kotlin/Wasm 转 Stable**；Swift Export 转 Beta；编译器需 JDK 17+；`-language-version 2.0/2.1` 不再支持 |

来源：
- Kotlin 2.4.0 What's New：https://kotlinlang.org/docs/whatsnew24.html
- Kotlin 2.5.0 发布博客（Wasm Stable）：https://blog.jetbrains.com/kotlin/2026/12/kotlin-2-5-0-released
- CMP 1.11 What's New（Kotlin 2.3.10 门槛、iOS 14、移除 x86_64）：https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html
- CMP 1.13 What's New（Kotlin 2.4.20 基线）：https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html

[推断] Kotlin 2.5 刚发布（2026-12-02），CMP 官方兼容性页快照（2026-10-15）尚未把 2.5 写为默认基线；
当前官方口径是“CMP 始终兼容最新 Kotlin，Compose Compiler 插件必须与 Kotlin Multiplatform 插件同版本”。
因此升 Kotlin 2.5 应先在分支验证，而不是与 CMP 跨大版本同 PR 混升（见 §7）。

---

## 3. 平台目标支持变化（重点：iOS / wasmJs）

### 3.1 稳定性分级现状（2026 年末口径）

| 平台 | 状态 | 依据 |
|---|---|---|
| Android | Stable | 随 Jetpack Compose；CMP 1.13.0 对应 Jetpack 1.13.0 |
| iOS | **Stable（自 1.8.0，2025-05）** | 官方博客标题即 “Stable and Production-Ready”；产品页 badge Stable |
| Desktop（Windows/macOS/Linux JVM） | Stable（移动+桌面 production-ready） | 官方产品页与 1.8 博客口径；Desktop 长期以 JVM 目标交付 |
| Web（wasmJs，Canvas 渲染） | **Beta（自 1.9.0，2025-09；至 2026-09 仍标 Beta）** | 1.9 博客 “for web is now in Beta”；第三方 2026-09 复核仍见 Beta badge |

来源：见 §2.1 各博客链接；Beta 复核例：https://www.highcircl.com/en/blog/compose-multiplatform

[事实] “Kotlin/Wasm 转 Stable”（2026-12-02）≠“Compose for Web 转 Stable”。
前者是语言目标的兼容性保证；后者（CMP web API 面）官方在 1.9 后仍称 Beta，
且 1.13 才把 `ComposeViewportConfiguration`、`preload*` 等扶正为 Stable（见 §3.3）。
两者叠加理解：web 可认真投入生产，但要预期 CMP web 层仍有 API 收敛与弃用。

### 3.2 iOS：从“能用”到“更像原生”的连续收敛

- [事实] 1.8.0：全部主要 API Stable；官方称启动与原生可比、滚动与 SwiftUI 相当、相对原生 SwiftUI 约 +9 MB
  （官方同时称方法论细节随后公布；第三方 2026 复核指出未见独立官方方法论全文，引用数字时应注明为官方说法）。
  来源：https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready
- [事实] 1.8.0 并发渲染为 opt-in 实验；**1.11.0 起默认开启**（专用 render thread 编码渲染命令）。
  来源：https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html
- [事实] 1.9.0 起可配置帧率、自定义文本输入行为（官方 1.9 博客 iOS 段）。
- [事实] 1.11.0 实验性**原生文本输入**（基于 `UIView`/`UITextInput`）：光标/手势/选区更原生，
  系统菜单含 Autofill/Translate/Search；旧实现仍是 Stable 默认，属 opt-in。
  开关示例：`PlatformImeOptions { usingNativeTextInput(true) }`（需 `@ExperimentalComposeUiApi`）。
  来源：https://blog.jetbrains.com/kotlin/2026/05/compose-multiplatform-1-11-0
- [事实] 1.13.0：① Compose 视图在 SwiftUI/UIKit 中可按内容自适应尺寸（`PreferredSizeReportingStrategy`）；
  ② iOS 密码保存/自动填充提示（需用户名+密码同屏被系统识别为登录表单）。
  来源：https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html
- [事实] 1.11 起**移除 `iosX64`/`macosX64`**，最低 iOS 从 13 → **14**；CMP 1.12.2 文档页最低平台为
  Android API 21、iOS 14、macOS 13 arm64。
  来源：https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html 、
  https://www.jetbrains.com/help/kotlin-multiplatform-dev/compose-compatibility-and-versioning.html

[推断] iOS 的剩余风险不在“API 会不会变”，而在手感细节与无障碍：
原生文本输入仍 Experimental、页面级测试需真机覆盖滚动/输入/VoiceOver；
文档亦把 iOS 与 web 并列为“rapidly evolving support”。已用 CMP 的项目应把
“默认开启并发渲染 + 灰度原生文本输入”当作一次行为变更来测，而不是无感升级。

### 3.3 wasmJs / Web：Beta 内的快速补齐

- [事实] 1.9.0：Wasm 驱动的 Compose for Web 转 Beta，定位 “ready for real-world use by early adopters”；
  含核心 API、HTML 互操作、类型安全导航+深链、基础无障碍、跨浏览器（含旧浏览器 fallback）。
  来源：https://blog.jetbrains.com/kotlin/2025/09/compose-multiplatform-1-9-0-compose-for-web-beta
- [事实] 1.9.0 引入 `WebElementView`，1.11 更名为 `HtmlElementView`（旧名弃用）；
  `CanvasBasedWindow` 在 1.9 起被标 deprecated，推荐 `ComposeViewport` 入口。
  来源：https://github.com/JetBrains/compose-multiplatform/releases/tag/v1.9.0
- [事实] 1.11.0 重做 web 触摸处理，滚动“与原生目标拉齐”（官方说法并给出 KotlinConf Web 演示）。
  来源：https://blog.jetbrains.com/kotlin/2026/05/compose-multiplatform-1-11-0
- [事实] 1.12.0：字体缺字自动下载 Noto 子集回退（日/阿/天城文/emoji），加载瞬间可能短闪 tofu。
  来源：https://blog.jetbrains.com/kotlin/2026/08/compose-multiplatform-1-12-0
- [事实] 1.13.0：**实验性 WebGL interop**（`WebGLRenderTarget`，可与 three.js 等共绘面）；
  Web 系统窗口 insets（`enableBrowserWindowInsets`）；字体回退源可配/可关；
  `ComposeViewportConfiguration` 与 `preload*` 转 Stable。
  来源：https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html
- [事实] 底层浏览器基线仍是硬门槛：Kotlin/Wasm 需要 **WasmGC**
  （业界资料口径 Chrome 119 / Firefox 120 / Safari 18.2 起；低于基线需 JS fallback 双目标，成本显著）。
  来源例：https://www.mpmediasoft.de/articles/blog-cmp-wasmjs-platform-limits/blog-cmp-wasmjs-platform-limits.html
  / 官方最低页以 “Browsers with WasmGC support” 表述（见兼容性页）。

[推断] wasmJs 适合“已有 CMP 代码、想复用同一 UI 到浏览器”的团队；
不适合把 web 当作 SEO/SSR/DOM 语义化页面来做（那是 Compose HTML 的领地，与本次 Canvas 版 CMP web 不同）。
上线前必须按真实用户浏览器分布决定是否要 JS fallback，不要默认全覆盖。

### 3.4 Android / Desktop

- [事实] Android：CMP 在 Android 上直接用 Google 发布的 Jetpack 构件（官方兼容性页），
  因此 Android 侧风险主要是 BOM/compileSdk/AGP 门槛同步，而非 CMP 独有 API。
- [事实] Desktop：1.9 增加“窗口出现前配置”；1.12 实验 Window/Dialog API v2
  （选屏、按内容尺寸、最小/最大尺寸、对话框相对父窗口定位，并区分“请求状态 vs 实际状态”）；
  1.13 支持 AppCDS/AOT 启动缓存、macOS Metal / Windows DirectX 同步 live-resize。
  来源：https://blog.jetbrains.com/kotlin/2025/09/compose-multiplatform-1-9-0-compose-for-web-beta 、
  https://kotlinlang.org/docs/multiplatform/whats-new-compose-112.html 、
  https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html（注：112 页为 1.12.2 文档汇总页）

---

## 4. 渲染与性能改进

### 4.1 渲染栈：Skia/Skiko 连续升级

| CMP | Skia（经 Skiko） | 备注 |
|---|---|---|
| 1.11 | Milestone 138 → **144** | 正确性、GPU、文本、Canvas 性能与跨平台一致性 |
| 1.12 | **144 → 150** | 并修复 iOS 自带 Skia 的 duplicate-symbol 冲突（如 Chromium 类应用共存） |
| 1.13 | 运行时再瘦身 | web `skiko.wasm` 约 8.6 MB → 7.4 MB/份；Desktop 打包剔除非目标二进制与 JRE 字体 |

来源：https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html 、
https://kotlinlang.org/docs/multiplatform/whats-new-compose-112.html 、
https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html

[事实] 1.11 起非 Android 目标的 `Shader` 不再是 Skia 类型的 typealias，而是 Compose 包装类：
Skia shader 需 `SkShader.asComposeShader()` 包装，低层访问用 `Shader.skiaShader`。
这是破坏性变更，直接依赖 Skia Shader 的三方库须同步升级。

### 4.2 iOS 性能：并发渲染默认化 + Lazy 列表优化

- [事实] 并发渲染：1.8 opt-in → **1.11 默认开启**（专用 render thread）。
- [事实] 1.12：Lazy 布局的 item deactivation 移出 drawing phase，drawing 更快、滚动更顺。
- [推断] 对已在线项目，这两项是“升级即受益、回滚需谨慎”的组合：
  默认开启后若出现线程/互操作回归，定位点应先看 UIKit 互操作视图与并发渲染开关，
  而不是先怀疑业务重组。建议保留一键关回的配置开关（见 §7 检查清单）。

### 4.3 Web 性能：滚动与字体

- [事实] 1.11 触摸处理重做 + Coil web 解码改进（官方建议 Coil ≥ 3.4.0）。
- [事实] 1.12 自动字体回退（Noto 按需子集）消除“打包全字体”负担，但有短暂 tofu 窗口；
  1.13 已可自选回退源或关闭（`fontFallbackUrl = null`），适合对隐私/离线有要求的场景。
- [推断] 中日韩/阿拉伯/emoji 内容多的 web 应用，这是从 1.11 → 1.12/1.13 最可感知的升级收益之一。

### 4.4 Desktop 启动：AOT/AppCDS（1.13）

[事实] 官方版本基准（小 demo，进程启动到窗口显示）：
macOS M1 Ultra 冷启 2017 ms → 424 ms（`AotPrebuild`，4.8×），热启 936 → 437 ms（2.1×）；
Windows 冷启 1356 → 650 ms（2.1×）。
官方强调结果依赖应用与环境，推荐 JBR 25。
来源：https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html

[推断] 4.8× 是小 demo 基线，不应外推到大型应用承诺；但对“双击半天才出窗”的 Desktop 工具类应用，
开一次训练运行（training run）验证收益成本很低，值得单独立项试。

### 4.5 构建性能（Kotlin 侧，非 CMP 独有但直接受益）

- [事实] Kotlin 2.4：Wasm 增量编译默认开启；Native CMS GC 默认开启（官方称改善 GC 暂停与响应）。
- [事实] Kotlin 2.3：Native release 构建最高快 40%、Wasm 二进制最高小 13%（官方口径转述，见 §2.3 表）。
- [推断] 构建慢的四平台项目，先升 Kotlin 小版本（2.4.x 内）往往比先追 CMP 大版本更划算，
  因为它同时改善 iOS 链接与 wasmJs 迭代。

---

## 5. 构建与版本门槛（升级前必须先对齐）

[事实] 汇总官方门槛（升级失败多半卡在这里，而非 API 本身）：

| 门槛 | 要求 | 来源 |
|---|---|---|
| Kotlin（CMP 1.8+ 通则） | ≥ 2.1.0；且依赖库须以 Kotlin ≥2.1.0 构建；“rapidly evolving”的 iOS/web 建议 ≥2.2.20（后续版本继续抬升） | 兼容性页 |
| Kotlin（CMP 1.11） | native/web 最新特性需 **2.3.10** | 1.11 What's New |
| Kotlin（CMP 1.13） | 基线 **2.4.20**；native 最低 2.4.0，js/wasm 最低 2.4.20 | 1.13 GitHub notes 经 What's New |
| Compose Compiler 插件 | **必须与 Kotlin Multiplatform 插件同版本** | 兼容性页 |
| AGP / compileSdk（Jetpack 1.12） | compileSdk 37、最低 AGP 9.1.1 | 1.12 发布博客 |
| AGP / compileSdk（Jetpack/CMP 1.13） | **compileSdk 37.1**、Kotlin 编译器 ≥2.2（Android 侧口径） | 1.13 发布博客 |
| AGP 9.0 兼容 | CMP ≥1.9.3 或 1.10.0 起支持 AGP 9.0；官方建议改用专用 Android app 模块结构 | 1.10.3 What's New |
| iOS 最低版本 | **14.0**（1.11 起）；`iosX64`/`macosX64` 已移除 | 1.11 What's New |
| JDK（Desktop 打包） | 运行时 JDK 11+（Skia 绑定）；native 打包需 JDK 17+（jpackage） | 兼容性页 |

来源链接：
- https://www.jetbrains.com/help/kotlin-multiplatform-dev/compose-compatibility-and-versioning.html
- https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html
- https://developer.android.com/blog/posts/jetpack-compose-november-2026-release
- https://android-developers.googleblog.com/2026/08/jetpack-compose-august-2026-release.html

[推断] 依赖的传递性风险：CMP 大版本升级经常不是本仓代码改动，而是“三方 KMP 库还没跟上”
（Shader 包装、SavedState、K2 klib 等）。排查顺序应为：先看三方库是否发布对应 CMP/Kotlin 线的 klib，
再改本仓代码。klibs.io 可查库的平台覆盖（1.9 博客提及官方目录）：https://klibs.io

---

## 6. 生态变化

### 6.1 官方/半官方方向

- [事实] **Navigation 3 全平台**：CMP 1.10 起支持 Android/iOS/Desktop/Web；
  官方文档明确“Nav3 更像新库而非 Nav2 的小版本升级”，从 Nav2 迁 Nav3 更接近重写。
  Web 浏览器历史（前进/后退与 URL 同步）基座库尚在规划，当前有 PoC 库
  `com.github.terrakok:navigation3-browser:1.1.0`。
  来源：https://kotlinlang.org/docs/multiplatform/compose-navigation-3.html
- [事实] **Compose Hot Reload 转 Stable 并默认捆绑**（1.10）；1.12 增加实验 MCP server：
  agent 可触发 reload、截图、读语义树/日志、模拟点击与输入，自证改动效果。
  仅 Desktop 档可用（iOS/web 不是该工具的运行面）。
  来源：https://blog.jetbrains.com/kotlin/2026/01/compose-multiplatform-1-10-0 、
  https://blog.jetbrains.com/kotlin/2026/08/compose-multiplatform-1-12-0
- [事实] **统一 `@Preview`**（1.10）：`commonMain` 用 `androidx.compose.ui.tooling.preview.Preview`，
  旧三套注解弃用，IDE quick-fix 可迁移。1.9 已先扩展 JetBrains Preview 参数
  （name/group/宽高/locale/背景色）。
- [事实] **Kotlin Toolchain**（0.12–0.14，2026 下半年新推）：
  官方对多数新 KMP 项目推荐的脚手架，含 `kotlin new`、SwiftPM 支持、iOS 搭设简化、
  TestFlight 发布与 agentic 工作流支持。
  来源例：https://blog.jetbrains.com/kotlin/2026/10/start-your-next-kmp-app-with-kotlin-toolchain-0-13/
  （经 1.11/1.13 博客 “Discover more” 索引核实标题与要点）

### 6.2 常用三方库的 CMP 适配现状（选型参考）

| 类别 | 2026 主流选择 | 备注（事实/推断已标注） |
|---|---|---|
| DI | Koin（`koin-compose` / `koin-compose-viewmodel`），已有 `koin-compose-navigation3` | [事实] Koin 文档列四平台支持（Web 标 Experimental），Nav3 集成存在但 API 仍标 `@KoinExperimentalAPI`。来源：https://insert-koin.io/docs/reference/koin-compose/navigation3 |
| 网络 | Ktor Client（多引擎：Darwin/CIO 等） | [事实/共识] KMP 网络默认选项；与 CMP 无版本耦合，按 Kotlin 线选版即可。 |
| 图片 | Coil 3（`coil-compose` 等）或 Kamel | [事实] 1.11 官方点名 Coil web 解码改进，建议 ≥3.4.0。来源：1.11 What's New。 |
| 导航（三方） | Voyager / Decompose 仍被生产文章评估 | [推断] 若已在用且稳定，不必仅因 Nav3 发布就迁移；新项目再在 Nav3 与二者间按栈模型选。来源例：https://extensionbooster.net/blog/compose-multiplatform-libraries-production-2026 |
| 数据库/序列化 | SQLDelight / kotlinx.serialization 生态持续跟进 KMP 线 | 版本须与 Kotlin 同步在分支验证（见 §5）。 |

[推断] 2026 生态的主线不是“新库雨后春笋”，而是“AndroidX 常用库逐个获得官方多平台等价物”
（Nav3、Lifecycle、SavedState、WindowManager 等已在 CMP 依赖表中常态化）。
因此已用 CMP 的项目中长期最省心的路线是：逐步把 Android-only 依赖替换为官方多平台线，
三方库只补官方未覆盖的部分。

---

## 7. 对已在用 CMP 项目的升级建议（可落地）

> 原则：先动构建门槛，再开行为开关；每个开关都保留回退路径；四平台逐个灰度，不四线同翻。
> 标注 [事实] 的为官方已发布能力，[推断] 为落地顺序建议。

### 7.1 推荐目标版本（分档）

| 档位 | 目标组合 | 适用情形 |
|---|---|---|
| 保守（推荐大多数已上线项目） | CMP **1.12.2** + Kotlin **2.4.20**（或当前已验证的 2.4.x 最新补丁）+ AGP 与 compileSdk 先对齐到该线要求 | 已在 1.10/1.11，想获得 web 字体回退、iOS Lazy 滚动、MCP 工具链，又不想立刻吃 1.13 的 Android 37.1 门槛与 BasicTextField 迁移 |
| 激进（可控灰度团队） | CMP **1.13.0** + Kotlin 2.4.20（2.5.0 先在分支验证）+ compileSdk **37.1** | Desktop 启动慢、或需要 SwiftUI 内容自适应尺寸/WebGL interop/iOS 密码自动填充；且有真机回归能力 |
| 暂缓 | Kotlin **2.5.0** 直接升生产主线 | 2026-12-02 刚发，CMP 官方基线尚未切换；且需 JDK 17+ 构建环境，先分支试点 Wasm 收益再定 |

[事实] CMP 1.13.0 依赖表要点：Runtime/UI/Foundation/Material 1.13.0（Jetpack 1.13.0）、
Material3 1.5.0、Lifecycle 2.11.0、Navigation 2.10.0、Navigation3 1.2.0
（少数子库如 Material3 Adaptive 仍 alpha 线，升级前逐项核对，勿只改一个版本号）。
来源：https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html

### 7.2 落地顺序（建议按此序开 PR，每步可独立回滚）

1. **[推断] 先对齐构建门槛**：AGP/compileSdk/Kotlin/Compose Compiler 同版本对齐，
   确认三方 KMP 库均有匹配 klib（重点查直接用 Skia `Shader` 的库是否已适配 1.11 包装类变革）。
2. **[事实基线] 升到 1.12 线并跑四平台冒烟**：重点回归 web 缺字字体回退、iOS Lazy 滚动、Desktop 窗口行为；
   若团队用 AI 编程助手接 Hot Reload，可试 1.12 的 MCP server（Desktop 实验功能，勿入生产依赖承诺）。
3. **[推断] iOS 灰度原生文本输入**：仅登录/搜索等关键表单页 opt-in `usingNativeTextInput(true)`，
   真机测 IME 弹出、选区手柄、系统菜单（Autofill/Translate/Search）、旋转后键盘遮挡；
   其余页面保持 Stable 默认输入。1.13 的密码保存/自动填充提示需配合 iOS 侧 Associated Domains 配置，一并联测。
4. **[推断] Desktop 试 AOT**：在 1.13 线用 `aot {}` 建独立分支测训练运行与冷启耗时，
   与本机真实应用体积/首窗时间对比后再决定开启哪种模式（`AotPrebuild` 等），不要按 demo 的 4.8× 立项承诺。
5. **[推断] Web 按需开新能力**：`enableBrowserWindowInsets`、字体回退源策略、WebGL interop 均逐项灰度；
   1.13 起 `ComposeViewportConfiguration`/`preload*` 已 Stable，可去掉对应 opt-in。
   若用户浏览器含较多 Safari <18.2 / 旧设备，必须评估 JS fallback 双目标成本后再承诺覆盖范围。
6. **[推断] 导航按需迁移**：新功能用 Nav3 写，老功能已跑在 Voyager/Decompose/Nav2 上不要大迁移；
   Web 需要浏览器前进/后退与 URL 同步时，评估 `navigation3-browser` PoC 与基座库路线图（CMP-8924）再选型。

### 7.3 升级前检查清单

- [ ] `compileSdk` 是否已到目标线（1.13 需 37.1）；AGP 是否满足对应 Jetpack 最低要求。
- [ ] Kotlin 与 Compose Compiler 插件是否同版本；三方 KMP 库 klib 的 Kotlin 下限是否满足。
- [ ] 是否直接引用 Skia `Shader` 类型（1.11 破坏性变更）、`WebElementView`（已更名 `HtmlElementView`）、
  `Key.Home`（已弃用，改 `Key.MoveHome`/`Key.SystemHome`）、`LocalSystemTheme`（1.12 弃用）等。
- [ ] iOS：最低版本是否可接受 14.0；是否还在用 `iosX64`/`macosX64`（已移除）；并发渲染默认开启后的互操作视图回归。
- [ ] Web：目标用户浏览器是否普遍支持 WasmGC；是否需要 JS fallback；`CanvasBasedWindow` 是否已迁 `ComposeViewport`。
- [ ] Desktop：JDK 是否 ≥17（打包）；老 JDK 11 构建机需先升级，否则 2.5 线会直接卡住。
- [ ] 测试：UI 测试是否还在用已弃用的 `runComposeUiTest` 等旧入口（1.11 起迁 v2，默认调度器变 `StandardTestDispatcher`，
  协程执行序更接近生产，但旧测试的时序假设可能需微调）。

---

## 8. 事实与推断边界汇总

- **可直接引用的事实**：版本号/日期、Stable/Beta 分级、默认开关变化（并发渲染、Hot Reload 默认捆绑）、
  Skia 里程碑、最低版本门槛、各平台新 API 名称与开关方式。均以 JetBrains 博客、kotlinlang.org 文档、
  Android Developers 博客/AndroidX 发布页为第一来源。
- **官方说法但需注明口径的数字**：iOS“+9 MB / 启动与滚动与原生相当”（1.8 博客）、
  Desktop AOT“小 demo 冷启 4.8×”（1.13 文档）、Kotlin 构建“最高快 40% / 小 13%”（转述官方发布说明）。
  这些数字有明确适用对象（demo/特定基准），不应写成普适承诺。
- **本文推断/建议**：分档目标版本、灰度顺序、先门槛后开关、web 不承诺全浏览器覆盖、
  Nav3 不强制大迁移等。推断均基于上列事实，未引入无来源的版本号或功能宣称。

## 9. 主要来源索引

- CMP 官方博客：1.8 https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready
  ；1.9 https://blog.jetbrains.com/kotlin/2025/09/compose-multiplatform-1-9-0-compose-for-web-beta
  ；1.10 https://blog.jetbrains.com/kotlin/2026/01/compose-multiplatform-1-10-0
  ；1.11 https://blog.jetbrains.com/kotlin/2026/05/compose-multiplatform-1-11-0
  ；1.12 https://blog.jetbrains.com/kotlin/2026/08/compose-multiplatform-1-12-0
  ；1.13 https://blog.jetbrains.com/kotlin/2026/12/compose-multiplatform-1-13-0
- CMP 文档：兼容性 https://www.jetbrains.com/help/kotlin-multiplatform-dev/compose-compatibility-and-versioning.html
  ；1.11 https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html
  ；1.12 https://kotlinlang.org/docs/multiplatform/whats-new-compose-112.html
  ；1.13 https://kotlinlang.org/docs/multiplatform/whats-new-compose-113.html
  ；Nav3 https://kotlinlang.org/docs/multiplatform/compose-navigation-3.html
- Jetpack：https://developer.android.com/jetpack/androidx/releases/compose
  ；1.12 博客 https://android-developers.googleblog.com/2026/08/jetpack-compose-august-2026-release.html
  ；1.13 博客 https://developer.android.com/blog/posts/jetpack-compose-november-2026-release
- Kotlin：2.4 What's New https://kotlinlang.org/docs/whatsnew24.html
  ；2.5 发布 https://blog.jetbrains.com/kotlin/2026/12/kotlin-2-5-0-released
- 生态参考：Koin Nav3 https://insert-koin.io/docs/reference/koin-compose/navigation3
  ；klibs.io https://klibs.io
