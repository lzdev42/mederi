# UI 开发与测试工作流

> 本文档从 AGENTS.md 拆出，记录 Compose Hot Reload + MCP UI 测试工作流，以及传统 unit/common test 注意事项。
> 只在做桌面端 UI 开发、UI 测试、或写跨平台测试时读。构建命令与运行方式硬性约束仍在 AGENTS.md §4。

## Compose Hot Reload + MCP（桌面端 UI 开发与测试）

桌面端 UI 开发与测试基于 **Compose Multiplatform Hot Reload 的 MCP server**（CMP 1.12.0+ 内置，配置见仓库根 `opencode.json` 的 `compose-hot-reload` 项）：

1. **启动 server**：通过 idea-mcp 运行 `ApplicationKt` run configuration，启动独立 server（内建 core，监听 8081）。可在环境变量中设 `MEDERI_SERVER_PORT` 指定端口。
2. **启动桌面应用**：通过 bash 运行 `./gradlew :app:desktopApp:hotRun`（必须用 `hotRun` 而非 `run`，否则 MCP 会报 disconnected）。

**MCP UI 测试工具**（AI 自主测试循环：`get_semantic_tree` 理解 UI → `click`/`type_text` 操作 → 验证 → 可配合 `reload`）：

`status` / `get_semantic_tree` / `click` / `long_click` / `type_text` / `scroll` / `scroll_to_index` / `take_screenshot`（需窗口前台，仅桌面）/ `get_logs` / `get_ui_error` / `list_windows` / `reload`

> **注意**：运行前请确认 `app:desktopApp` 的 `build.gradle.kts` 已配置 `compose.desktop.application` 且 `mainClass` 正确。

## 传统 unit / common test 注意事项

- Kotlin/Native 没有 `kotlin.concurrent.Lock`——native 锁用 `kotlin.concurrent.AtomicInt` CAS 或 pthread
- `kotlinx.coroutines.runBlocking` 不可用于 js/wasmJs——此类测试放 `jvm-test/`
- commonTest 里用 Compose UI test（`runComposeUiTest`）需要 `compose.uiTest` 依赖
- 依赖统一走 `gradle/libs.versions.toml`，**只用最新版**，用前查最新官方文档确认 API

## UI 测试断言规则

- **只测三件事**：
  - 交互能不能用：点击/输入/键盘/滚动之后状态有没有变；
  - 逻辑对不对：同一意图重复触发只生效一次、禁用态点不动、运行中发的是停止不是发送；
  - 该出现的组件出没出现、该隐藏的藏没藏住。
- **禁止的断言**：
  - 像素与颜色读数（`toPixelMap` / `getRGB` / 截图落盘）；
  - 精确几何数值（`boundsInRoot` 一类读数、`roundToInt` 换算出的尺寸数字、写死的数字字符串比对）；
  - 用截图当验收；
  - 用户可见文案字面量（`onNodeWithText` 等，中英文任一份都不写）；
  - 按字符串长度/字符数/行数推算布局。
- **允许与鼓励**：语义树结构断言（`assertExists` / `assertCountEquals` / `assertDoesNotExist`）、交互动作后的状态断言，以及纯逻辑测试（投影、状态机、reducer、安全边界）——它们本来就不碰界面。
- **产品数据规则豁免**：截断长度、上限字数（如 40/80 字符截断、preview 长度上限）属于产品规则不是渲染测量，保留在纯逻辑测试里。
- **跨语言一致性**：同一组件在中英文下结论要一致；需要验证换行的场景只比较「切换语言后高度是否变化 / 长文案是否比短文案高」这种相对关系，不写死像素。
- **例外标记**：确实必须读高度的文件（切语言高度自适应用例）在文件第一行写 `// ui-test-policy: allow-height`，策略脚本只对这类文件豁免几何读数，其余三类扫描照常。
- **自动检查命令**：
  `python3 scripts/ui-test-policy.py --scope app/shared/src/jvmTest --scope app/shared/src/commonTest --map v=violations,st=style,t=text,s=structure,i=interactions`
  - `violations` 必须为 0；`structure` / `interactions` 记守卫含义（清理不得把结构断言或交互动作一起删光）。
  - 说明口径：`style` 只在渲染型文件（含 `setContent`）里统计，纯数据测试里的数字字符串断言不算违规。
- **CI 字体**：Linux runner 装了 `fonts-noto-cjk`，中文文本的测量在 CI 上才有效；macos-x64 只打包不跑测试。
