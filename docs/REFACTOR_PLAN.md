# MCEF 后续重构计划（详细版）

日期：2026-12-15
基线：`mcef-upstream` 分支 `custom/1.20.1-offline`，提交 `21e80e1`（`docs/REFACTOR_PLAN.md` 初版同日创建，本版为体检后的详细版）。
关联：`docs/ANDROID_NATIVE_BACKEND.md`、`.slim/deepwork/android-native-cef-port.md`、根目录 `mcef-1.20.1-refactor-checklist.md`。

## 0. 体检结论：还有没有「屎山代码」？

**结论：已经重构过的部分（下载器安全/校验/限额、生命周期、配置保存、平台识别、提交号解析）结构是干净的；剩下的「屎山」集中在三类宿主强耦合旧代码里：**

1. **`MCEFBrowser`（最大一处）**——535 行的上帝类，同时是 JCEF `CefBrowserOsr` 子类、GL 纹理上传器、popup 像素缓存、GLFW 键鼠翻译器、光标控制器和 Minecraft 调度器。桌面能用，但几乎无法单测、无法替换后端，是 Android 移植的头号阻塞。
2. **`MCEF` / `CefUtil` / `MCEFDownloadListener` + 4 个 Mixin 的静态全局状态网**——初始化、消息泵、关闭、进度、下载器互相静态调用；存在循环依赖、只写不读的重复状态、类加载期抓 `Minecraft.getInstance()`、在 `ClientPackSource.<clinit>` 里起线程。
3. **下载器后半段的过程式堆积**——`MCEFDownloader`（481 行、7 个构造器）、`MCEFHttpFetcher`（439 行）、`MCEFInstallManifest`（372 行）：功能正确且有测试，但重复校验逻辑、异常靠消息字符串判 5xx、死代码与测试专用参数混在正式类里，属于"能跑但难维护"的轻度石山。

另有零散旧代码：`ModScheme` 还在用 classloader 硬查资源并强制小写路径、`MCEFDragContext` 用 JCEF 枚举 `ordinal()` 当 cursor ID、`MCEFSettings` 是 12 个字段的手写样板、界面中文硬编码。

## 1. 目标与不可破坏约束

### 目标

1. 先修掉体检查出的可靠性隐患（资源泄漏、异常隔离、线程/竞态风险），不改变已有公共 API。
2. 把可测试逻辑（快捷键、鼠标映射、popup 缓存、manifest 编解码、设置聚合）从宿主耦合代码中剥离并补单测。
3. 把初始化/生命周期驱动从 Mixin + Screen tick 收拢到一个协调器。
4. 为 Android 后端建立可替换的浏览器/渲染接缝（deepwork Phase 2）；Android 引擎构建与真机双 VM 门禁不在本计划完成声明内。

### 必须保持（红线）

- `MCEFPublicApiContractTest` 锁定的描述符：
  - `MCEFBrowser` 非 final、非 abstract，`public MCEFBrowser(MCEFClient, String, boolean)`；
  - `MCEFBrowser` 的按键/鼠标/滚轮/`resize`/`setCursor`/`setCursorChangeListener`/`useBrowserControls`/`usingBrowserControls`/`startDragging`/`finishDragging`/`cancelDrag`/`close()` 及继承自 `CefBrowser` 的 `loadURL/getURL/executeJavaScript/setFocus...`；
  - `MCEFRenderer.getTextureID(): int`、`isTransparent()`、`initialize()`；
  - `MCEF.createBrowser/getBrowserFromPool/getApp/getClient/scheduleForInit/isInitialized/pumpMessageLoop/shutdown`；
  - `MCEFApp.getHandle(): CefApp`、`MCEFClient.getHandle(): CefClient`。
- 桌面热路径：`GameRenderer.render` 每帧泵 CEF 消息循环；`MCEFBrowser.onPaint` 在 GL 线程直接上传纹理；`MCEFRenderer.getTextureID()` 指向的纹理可直接被 WebDisplays 绑定。
- 已有测试全部保持通过；不放宽合同测试迁就实现。
- 不引入新第三方依赖；不修改 vendored `common/java-cef` 的 `org.cef` 公共层（只读参考）；不自动 commit/push（按用户要求）；Android fail-fast 与 browser/frame 能力位在真机证据前保持原样。
- 不为了"整洁"改配置文件格式/公共方法签名；如必须改（如 `MCEFDownloadListener` 旧成员），先扫描本仓库与本地可得的 WebDisplays 2.0.2 字节码引用，有外部引用就保留 `@Deprecated`。

## 2. 代码体检清单（问题 + 证据 + 处置）

严重度：**P0** = 可靠性隐患/资源泄漏（先修，不算纯重构）；**P1** = 结构性石山（影响维护或 Android 移植）；**P2** = 坏味/遗留清理。

### A. 可靠性隐患（先修）

| 编号 | 严重度 | 位置 | 现象与证据 | 影响 | 处置阶段 |
|---|---|---|---|---|---|
| F1 | P0 | `MCEFBrowser.java:507-511`；`BrowserPoolManager.java:100,105,131,153`；`MCEF.java:215` | `MCEFBrowser` 只重写了无参 `close()`，没有覆盖 JCEF 的 `close(boolean)`（`CefBrowser_N.java:430-439`）。池子与 `releaseBrowserToPool` 全部调用 `browser.close(true)` | 绕过 `renderer.cleanup()` 与 cursor 回调，纹理不释放；无参 `close()` 里 `cursorChangeListener.onCursorChange(0)` 未判空 | Phase 1 |
| F2 | P0 | `MCEFBrowser.java:513-517` | `finalize()` 已弃用，且在 GC 线程执行 `Minecraft.getInstance().submit(renderer::cleanup)` | 游戏关闭后可能 NPE；依赖 GC 释放 native/GL 资源，生命周期不可控 | Phase 1 |
| F3 | P0 | `BrowserPoolManager.java:43-47,108-139` | daemon 定时线程 `mcef-browser-pool-cleanup` 在 `synchronized cleanup()` 中直接 `browser.close(true)` | CEF 关闭是否允许脱离渲染/主线程需确认；清理线程与游戏线程竞争 | Phase 1（先确认 JCEF 线程要求，再决定延迟到主线程或保留） |
| F4 | P0 | `MCEFClient.java:97-111` | `dispatch`/`dispatchCancellable` 不捕获 handler 异常 | 一个 mod 的 handler 抛异常会中断后续 handler，并逃逸回 CEF 回调线程 | Phase 2 |
| F5 | P0 | `MCEF.java:357-363` | `getGLFWCursorHandle` 用普通 `HashMap`，GLFW cursor 句柄只增不删 | 并发访问风险 + 每次普通 cursor 都泄漏一个 GLFW 句柄（仅在进程内缓存） | Phase 1 |
| F6 | P0 | `MCEFSettings.java:261-288` | `save()` 的临时文件名固定为 `mcef.properties.tmp`，且临时文件写入/移动在 `lock` 之外 | 并发直接调用 `save()` 会互相覆盖 `.tmp`；Windows 上 `ATOMIC_MOVE` 可能因占用失败 | Phase 1 |
| F7 | P0 | `MCEFHttpFetcher.java:230-248,369-384` | 5xx 判定从 `IOException` 消息字符串匹配（`contains("HTTP 5")` / `HTTP/1` + ` 5`）；多段下载失败路径先删文件再回退单连接，`cancel(true)` 不能保证卡在 HTTP read 的 worker 立即停止 | 错误格式一变即重试判断失效；回退路径复杂且无直接测试 | Phase 5（可提前到 Phase 1 局部修） |

### B. 结构性石山（重构）

| 编号 | 严重度 | 位置 | 现象与证据 | 影响 | 处置阶段 |
|---|---|---|---|---|---|
| F8 | P1 | `MCEFBrowser.java:50,140-294,296-467,469-534` | 535 行上帝类：`extends CefBrowserOsr` 同时承担 OSR 回调、GL 上传（`selectUnpackRegion`/`resetUnpackRegion`/`paintPopup*`）、弹窗缓存（`popupGraphics`/`popupSize`/`showPopup`/`popupDrawn`）、GLFW 键鼠/快捷/光标、Minecraft 调度（`submit`）、`finalize` | 单测只能靠反射/子类；Android 必须重写整类；任何输入/弹窗改动风险面大 | Phase 2 + Phase 4 |
| F9 | P1 | `MCEFBrowser.java:299-313` vs `320-365`；`406-439`；`442-467`；`388-396` | 快捷键表维护两份（`isBrowserControlKey` 与 `handleBrowserControlKey`）；`sendMousePress/Release` 重复 1↔2 交换与 `btnMask` 运算，还带两处 `TODO`；滚轮缩放与键盘缩放各写一份 `MAX_ZOOM_LEVEL` 夹取，滚轮每事件调 `MCEFPlatform.getPlatform()`；`sendKeyTyped(char)` 把 `char` 当 keyCode 传给 `isBrowserControlKey`，需测试确认是否漏吞快捷键 | 双表曾导致 `Ctrl+R` 双触发；输入行为无法独立测试 | Phase 2 |
| F10 | P1 | `MCEF.java:40-55,109-152,230-304,330-342,357-363` | 336 行静态中心：settings/app/client/browserPool/cursor map/nativeThread/lifecycle 全混在一起；`app/client/browserPool` 非 volatile，读写锁策略不一致（依赖 `MCEFLifecycle` 锁的间接 happens-before）；`initialize()` 与 `CefUtil.init()` 双重 `markInitializationFailed`；`pumpMessageLoop()` 每帧抢 `NATIVE_LOCK`；`awaitCefTermination()` 持锁 `sleep(10)` 忙等；`createBrowser` 两个重载重复 `setCloseAllowed/createImmediately` | 全局状态难测；初始化失败路径重复；锁粒度粗 | Phase 3 |
| F11 | P1 | `CefUtil.java:44-48,75-84,86-140,142-148,171-196` | `CefUtil` 与 `MCEF` 双向依赖（`init()` 调 `MCEF.markInitializationFailed`；`MCEF.initialize()` 调 `CefUtil.init()`）；`CACHE_PATH` 静态字段类加载即调 `MCEFPaths.cacheDirectory()` → `Minecraft.getInstance()`（隐藏初始化时序）；`validateSettings()` 空壳且日志说"using default"；`isInit()` 无调用；`ensureHelpersExecutable` 对 `mcef.libraries.path` 属性无判空 | 类加载顺序脆弱；死代码误导；静态调用不可 mock | Phase 1 + Phase 3 |
| F12 | P1 | `CefDownloadMixin.java:67-100`；`CefInitMixin.java:42-68`；`MCEFDownloaderMenu.java:43-61`；`CefRenderUpdateMixin.java:32-35`；`CefWindowsShutdownMixin.java:32-35` | 初始化编排分散在 4 个 Mixin + Screen tick：`ClientPackSource.<clinit>` 里做路径设置并起下载线程；`setScreen` HEAD 用 mixin 实例字段拦屏；菜单 tick 里调 `MCEF.initialize()`；每帧泵与关闭各一个 Mixin；`CefWindowsShutdownMixin` 名字过时（现在全平台注入 `Minecraft.close`） | 初始化逻辑无单测、跨类追踪困难；`CefInitMixin` 对 `FAILED` 状态直接放行——若失败早于首次菜单（如 `setupLibraryPath` 失败），错误界面可能不显示 | Phase 3 |
| F13 | P1 | `MCEFDownloadListener.java:23-67`；`CefDownloadMixin.java:73,89,93`；`MCEFDownloaderMenu.java:74-75` | `internal` 包里的 public 静态单例，被 ArchiveExtractor/HttpFetcher/Downloader/Menu/Mixin 静态调用；`done`/`failed` 只写不读；`@Unique` 注解在非 Mixin 类上无意义；字段各自 volatile；自带 TODO 说"想藏起来但 mixin 麻烦" | 测试与运行都依赖全局进度状态；重复状态与 `MCEFLifecycle` 冲突 | Phase 1 + Phase 3 |
| F14 | P1 | `MCEFDownloader.java:62-108,114-120,217-235,302-304,359-452` | 7 个重载构造器，测试专用 `allowInsecureChecksumForTests`/`failureInjector`/`downloadLimits` 混在 production 类；`host` 与 `settings` 双源；`sources()` 把可配置的 `fallbackMirror` 写死标签为 "R2"；死代码 `getJavaCefDownloadUrl()/getJavaCefChecksumDownloadUrl()/formatURL()/installVerifiedBuild(Path,String)`；URL 模板常量与 `MCEFDownloadSource` 重复实现；`publishInstallation/rollbackInstallation/recoverInterruptedInstall` 三处共享路径计算与 3 个布尔标志；`installVerifiedBuild` 与 `installFromArchive(deleteAfter=true)` 双重删除 archive | 维护时需要同时理解多个布尔状态；死代码与双源让"当前真实流程"不直观 | Phase 5（死代码可 Phase 1 清） |
| F15 | P1 | `MCEFInstallManifest.java:49-130,137-207,218-268,282-325` | 372 行单体：`validate`、`validateFast`、`matchesFileStamp`、`writeStamp` 各自重复解析/校验 manifest 头与 `file.N.*`；`writeStamp` 遇异常静默 `return` 无日志；调用 `MCEFDownloader.moveReplacing` 形成与 Downloader 的循环类依赖；`hasExactManifestIndices` 自己解析 Properties 键 | 四条路径容易漂移；出问题时无日志 | Phase 5 |
| F16 | P1 | `MCEFHttpFetcher.java:70-138,145-186,192-279,281-321,341-384,391-439` | 439 行混合单连接下载、多段下载、探活、checksum、重试、重定向；4 个 `openConnection` 重载；`deleteQuietly` 静默吞异常；`probe` 用 `currentTimeMillis` 循环自检超时；`isTransientNetworkFailure` 靠消息字符串 | 难测试多段/失败路径；错误分类脆弱 | Phase 5（F7 可先修） |
| F17 | P1 | `MCEFSettings.java:47-106,121-203,251-288,290-360` | 12 个字段全部手写 `synchronized` getter/setter + 各自范围夹取（常量散落 65_536/16_777_216/1_000/60_000 等）；每个 setter 调一次 `saveAsync()` 整文件重写；静态 `SAVE_EXECUTOR` 被 shutdown hook 关闭后再调 `saveAsync()` 会 `RejectedExecutionException`；配置损坏时静默用默认；默认镜像域名硬编码；配置、下载策略、浏览器池策略混在一个类 | 改一个字段要同步改 4 处；批量修改产生多次磁盘写 | Phase 5 |
| F18 | P1 | `ModScheme.java:37-152` | 仍保留 1.19.2 时代旧代码：`ModScheme.class.getClassLoader().getResourceAsStream(...)`（TODO 自述 Forge/Fabric 可能需要按 mod 查）；`loc.toLowerCase(Locale.US)` 隐式改资源路径；请求状态 `contentType/status/is` 用可变实例字段；手写 `removeSlashes`；`catch (Throwable ignored)` | 模组资源可能找不到/大小写敏感；行为不可测 | Phase 2 |
| F19 | P2 | `MCEFDownloaderMenu.java:31-107`；`MCEFInitializationErrorScreen.java:35-114` | 两个界面中文 `Component.literal` 硬编码；布局/背景/`previousScreen` 处理重复；错误详情截 100 字符再限 3 行（可能截断且丢异常类型/堆栈）；`openLogs()` 只打开 logs 目录不打开日志文件 | 不可本地化、错误信息不完整 | Phase 1 |
| F20 | P2 | `MCEFDragContext.java:45-160` | public 类直接暴露 JCEF `CefDragData`；`cursorForOperation` 返回 `CefCursorType.ordinal()` 当 cursor id（JCEF 枚举顺序一变就错）；`getVirtualCursor` 作为 getter 修改 `actualCursor`；字段无线程保护 | 脆弱的枚举下标契约；getter 带副作用 | Phase 2（保留公共方法） |
| F21 | P2 | `MCEF.java:27-28,357-363`；`MCEFApp.java:28-37`；`MCEFClient.java:51-61,113-209` | 核心 `MCEF` 直接 import GLFW 与 JCEF `CefCursorType`；`MCEFApp` 仅包装 getHandle（契约需要，可接受）；`MCEFClient` 4 接口 fan-out 无异常隔离、无单测 | 桌面依赖泄到核心类；Android 接缝受阻 | Phase 2/4 |
| F22 | P2 | `MCEFFrameQueue.java:47-52,135-159`；`FCLHostBridge.java:29-85` | 帧队列每帧 `allocateDirect` 无池化/释放（javadoc 已声明），且未接入生产路径；`FCLHostBridge.libraryLoaded` 为静态布尔，仅一次性加载 | 接入 Android 后直接内存压力不可控；能力位仍只有 lifecycle | Phase 4 |
| F23 | P2 | `MCEFDownloader.java:47-50` vs `MCEFDownloadSource.java:24-39`；`CefUtil.java:142-148`；`MCEFHttpFetcher.java:461` | URL 模板两套实现（旧 `formatURL` + 新 `MCEFDownloadSource`）；`CefUtil.validateSettings` 空壳；注释残留（`-ds58`、"Additional validation could go here"、`ModScheme` TODO 等） | 误导后来者 | Phase 1 |

### 现有测试覆盖地图

| 模块 | 已有测试 | 缺口（本计划补） |
|---|---|---|
| 下载/安装 | `MCEFDownloaderTest`（22 项：校验/归档/限额/离线/重试/锁等）、`MIMEUtilTest`（3） | F7 多段回退、F6 并发 `save()`、F14 源顺序新 helper |
| 生命周期/平台 | `MCEFLifecycleTest`（5）、`MCEFPlatformTest`（7） | 初始化协调器状态驱动、失败早于 UI 的用例 |
| 浏览器/输入 | `MCEFBrowserDragDispatchTest`（2）、`MCEFDragContextTest`（4）、`MCEFPublicApiContractTest`（8） | **无**快捷键/鼠标映射/滚轮/弹窗缓存/`MCEFClient` fan-out/异常隔离/`close(boolean)` 清理测试 |
| 帧/Android 宿主 | `MCEFFrameQueueTest`（22）、`FCLHostBridgeTest`（13） | 缓冲池/租约（Phase 4 后）；`MCEFClient` 无 |
| 配置/工具 | 无 | `MCEFSettingsTest`（缺省/损坏/并发保存/边界夹取） |

> 最近完整 `:common:test` 记录为 87 项通过（2026-11-21）；Phase 0 以实跑为准，不把旧计数当本轮证据。

## 3. 分阶段详细任务

### Phase 0 — 安全网与基线（约 0.5 天）

- 执行 `.\gradlew.bat :common:test --configure-on-demand --no-daemon --console=plain`，记录实际通过数、失败数与报告路径；再跑 `:common:compileJava`。
- 若 Gradle 因缓存/网络再次阻断：按历史做法记录原始日志，用独立 JDK 17 编译/反射 runner 取得同层级证据，并明确标注"非完整 Gradle/Mixin 验证"。
- 记录 `git status`、基线提交 `21e80e1`、Java 版本。
- 产物：基线日志路径写入本文件底部"执行记录"。

### Phase 1 — 可靠性小修与死代码清理（约 1–2 天）

**目标**：不改变行为的前提下，先消掉 P0 中可安全落地的项和死代码。

1. **F1 `close(boolean)` 清理链**
   - `MCEFBrowser` 覆盖 `close(boolean forceClose)`：幂等调用 `renderer.cleanup()`（加已清理标记避免重复）、`cursorChangeListener` 判空、再 `super.close(forceClose)`；无参 `close()` 委托 `close(true)`。
   - 核对 `BrowserPoolManager`/`MCEF` 的 5 处 `close(true)` 调用是否都走到清理。
2. **F2 `finalize()` 移除**
   - 删除 `finalize()`；确保 `close(boolean)`、`BrowserPoolManager.shutdown/cleanup`、`MCEF.cleanupFailedInitialization/shutdown` 覆盖所有释放路径。若担心遗漏，可加 `Cleaner` 仅做兜底且不依赖 Minecraft 实例（待评估）。
3. **F3 池清理线程**
   - 先确认 CEF/JCEF `close` 的线程要求（查 vendored `CefBrowser_N`/上游说明）；若必须主线程，`cleanup` 只标记过期，`close` 通过 Minecraft 调度到主线程执行，并补并发测试。
4. **F5 cursor map / cursor 泄漏**
   - `CEF_TO_GLFW_CURSORS` 改 `ConcurrentHashMap` 或在 `MCEFBrowser` 安全释放；评估在 `close` 时是否需要释放（注意可能被其他浏览器共享），至少在文档/测试中明确。
5. **F6 settings 并发保存**
   - `save()` 临时文件改唯一名（`UUID` 或与 manifest 一致的 `temp-` 模式）并放到锁外安全 `try/finally` 删除；补并发 `save()` 测试。
6. **F13/F14/F23 死代码清理**（先做引用扫描，WebDisplays 2.0.2 字节码 + 全仓库）：
   - `MCEFDownloadListener` 删 `done/failed`/`setDone/setFailed/isDone/isFailed` 与 `CefDownloadMixin` 中的调用；删 `@Unique` 误用。
   - 删 `MCEFDownloader.installVerifiedBuild(Path,String)`；评估 `getJavaCefDownloadUrl/getJavaCefChecksumDownloadUrl/formatURL` 是否保留（无引用则删或 `@Deprecated`）。
   - 删 `CefUtil.isInit()`、`validateSettings()` 空壳；修正误导日志。
   - `CefWindowsShutdownMixin` 重命名（如 `MCEFClientShutdownMixin`）或更新注释说明其跨平台用途——注意 mixin 类名被 `mcef.mixins.json` 引用，需同步修改并确认打包；若担心破坏旧配置，可先只改注释。
7. **F19 界面 i18n**
   - `MCEFDownloaderMenu`、`MCEFInitializationErrorScreen` 文案改 `Component.translatable`，新增语言文件（至少 en_us / zh_cn）；错误屏补完整错误详情/日志路径提示（不改变按钮数量契约，如无契约可加）。
8. **验收**：现有测试 + 新增（`close(boolean)` 清理调用、设置并发保存、`MCEFDownloadListener` 精简后下载测试仍通过）全绿 + `git diff --check` + 独立审查 attempt 1/3；一个聚焦 commit。

### Phase 2 — 输入/弹窗/资源纯化（约 2 天）

**目标**：把 `MCEFBrowser` 里不依赖 GL/Minecraft 的逻辑抽成可单测纯类，并补上 `MCEFClient`/`ModScheme` 的测试。

1. **F9 快捷键与鼠标输入**
   - 新建 `MCEFShortcuts`（或同包 final 类）：一份表描述 `Ctrl+R / Ctrl+= / Ctrl+- / Ctrl+0 / Alt+← / Alt+→` → 动作枚举（RELOAD/ZOOM_IN/ZOOM_OUT/ZOOM_RESET/BACK/FORWARD），提供 `isShortcut(keyCode, modifiers)` 与 `apply(...)` 回调接口；`isBrowserControlKey`/`handleBrowserControlKey` 改为查同一张表。
   - 新建 `MCEFMouseInput`：封装 Minecraft 按钮 1↔2 交换、`btnMask` 位运算（`buttonMaskFor`、`press`/`release` 返回新掩码），`MCEFBrowser.sendMousePress/Release/Move` 只做 CEF 事件组装。
   - 统一缩放夹取为 `clampZoom`（键盘与滚轮共用）；缓存平台判断或把 `isMacOS` 作为字段（测试可注入）。
   - 为 `sendKeyTyped` 的 char/keyCode 语义写测试并修正（若确认是 bug，单独 commit）。
   - 测试：`MCEFShortcutsTest`、`MCEFMouseInputTest`（纯 JUnit，不启动 Minecraft/GLFW；注意 `CefMouseEvent.BUTTON*` 常量可从 JCEF 类读取，不构造对象）。
2. **F8 弹窗缓存**
   - 抽 `MCEFPopupBuffer`（持有 `ByteBuffer`、尺寸/位置、dirty 区域合并？先保持现有语义）：`resize(width,height)` 校验乘法溢出（`Math.multiplyExact` 或 long 检查）并给上限；`copyFrom(...)`/`release()`；`MCEFBrowser` 只保留 `onPopupShow/onPopupSize/paintPopup/paintPopupArea` 的接线。
   - 测试：容量计算/溢出、复制边界、关闭释放后不再绘制、dirty 区域映射。
3. **F4 `MCEFClient` 异常隔离**
   - `dispatch` 每个 handler 用 try/catch 包裹（保留 `VirtualMachineError|ThreadDeath` 重抛语义与 `MCEFLifecycle` 一致），记录带 handler 类型的错误日志并计数；可取消事件：某 handler 抛异常时继续后续 handler。
   - 测试：`MCEFClientTest`（注册顺序、`dispatchCancellable` 短路语义、异常隔离、重复注册/未知类型）。
4. **F18 `ModScheme`**
   - 先验证 Forge/Fabric/插件 classloader 下资源定位：注入 `ModResourceLocator`/`ClassLoader` seam（默认用真实 classloader），`ModScheme` 构造器增加包内测试用重载。
   - 去掉强制小写或改为先按原路径、找不到再回退小写；补路径边界检查。
   - 测试：`ModSchemeTest`（404/200/Content-Type/大写路径/缺资源/读取关闭）。
5. **F20 `MCEFDragContext` 小整理（不改公共签名）**
   - 保留 `CefDrop` 相关公共方法；内部把 cursor id 与 `CefCursorType.ordinal()` 的映射集中成一个显式表/函数并加注释，避免依赖枚举顺序（若可行用 `CefCursorType` 显式映射表）；`getVirtualCursor` 拆分纯计算与状态更新（新增包内方法供 `MCEFBrowser` 使用），保留旧公共方法行为。
   - 测试：现有 `MCEFDragContextTest` 扩展。
6. **验收**：原有 + 新纯逻辑测试全绿；`MCEFBrowser` 行为对照（diff 人工复核）；独立审查 attempt 1/3；一个聚焦 commit。

### Phase 3 — 初始化/生命周期收拢（约 2–3 天，中等风险）

**目标**：把四散的引导逻辑收进一个可测试协调器，Mixin 只保留最小注入。

1. **设计协调器**（如 `MCEFBootstrap`，放 `com.cinemamod.mcef.internal` 或 `com.cinemamod.mcef` 包内）：
   - 负责：路径/平台校验 → 启动安装任务 → 发布 READY → 驱动 `MCEF.initialize()` → 泵消息循环（桌面）→ `shutdown()`。
   - 状态只从 `MCEFLifecycle` 读；进度/任务通过一个可替换的 `ProgressSink` 传给菜单（`MCEFDownloadListener` 可保留为适配器，或改 package-private 由菜单读协调器）。
   - `CefDownloadMixin`：只调用 `MCEFBootstrap.startInstall(...)`（仍在 ClientPackSource clinit 触发，因为这是 MC 1.20.1 启动早期可用钩子）。
   - `CefInitMixin`：只做 UI 守卫——根据协调器/生命周期状态返回菜单或错误屏（修复 F12 失败早于菜单时的显示缺口：FAILED 状态也应切到错误屏或记录明确不显示的约定）。
   - `MCEFDownloaderMenu.tick()`：不再直接调 `MCEF.initialize()`，改为 `MCEFBootstrap.tick()` 或保留一行委托。
   - `CefRenderUpdateMixin`/`CefWindowsShutdownMixin`（改名后）：只转发 `pumpMessageLoop()`/`shutdown()`。
2. **F10/F11 静态中心清理（最小版）**
   - `MCEF`：`app/client/browserPool` 改 volatile 或统一在 `NATIVE_LOCK` 下读写；删重复失败标记路径（约定只有 `MCEF.initialize` 负责 `markInitializationFailed`，`CefUtil.init` 只返回 false）；把 settings 加载、`getGLFWCursorHandle` 等旁支从核心类移走（cursor → desktop backend，settings 加载 → 独立 provider）。
   - `CefUtil`：去掉对 `MCEF.markInitializationFailed` 的直接调用（返回错误对象/由调用方标记）；把 `CACHE_PATH` 改为方法内延迟计算；`CefUtil` 的 CEF settings/switches 构造抽成可测纯函数（`MCEFCefSettingsFactory`，输入 settings+platform → 配置数据/字符串，不调用 CefApp）。
   - 仍保持 `MCEF.initialize` 单飞语义与现有失败清理顺序。
3. **测试**：
   - `MCEFLifecycleTest` 扩展或新增 `MCEFBootstrapTest`（用 fake installer/probe/message pump）：初始安装成功→READY→initialize→INITIALIZED；安装失败→FAILED→错误屏可见；重复 initialize 幂等；shutdown 后 pump 不再触 native。
   - `MCEFClientTest` 可沿用 Phase 2。
   - Mixin 目标签名：人工对照 MC 1.20.1 映射（`ClientPackSource.<clinit>`、`Minecraft.setScreen`、`GameRenderer.render`、`Minecraft.close`），如可用跑完整 Gradle 编译/测试。
4. **风险与回滚**：Mixin 改动风险最高；独立 commit，若完整 Gradle/Mixin 无法验证则明确记录"未验证"并保留原始 mixin 作为回退点。
5. **验收**：`:common:test` 全绿（含新协调器测试），mixin JSON/类名同步无误，`git diff --check`，独立审查 attempt 1/3。

### Phase 4 — Deep browser seam（Android 前置，高风险，约 3–5+ 天，分小步）

**目标**：在不破坏桌面与公共描述符的前提下，建立可替换的渲染/浏览器接缝。

- **4a 渲染接缝**
  1. 定义 `MCEFFrameConsumer`（render-thread 接口：`submit(FrameSnapshot)` / `resize` / `close`）与桌面实现 `MCEFDesktopFrameConsumer`（保持当前 `RenderSystem`/`GL11` 上传路径）。
  2. `MCEFRenderer` 抽出可注入的纹理上传辅助（BGRA 全帧/局部上传、GL 状态保存/恢复），保留 `getTextureID()/isTransparent()/initialize()` 公共签名。
  3. 把 `MCEFFrameQueue` 接入接缝：桌面默认不经过队列（零拷贝保持热路径），Android 适配器可走 `offer`→`poll`→全帧上传；给队列加 `BufferPool`/`lease` 或至少 `Cleaner` 释放直接内存，保持现有像素重建测试全绿。
  4. 测试：`MCEFRenderer` 上传（若可用离屏 GL/Mock，不可用则纯参数验证）；`MCEFFrameQueueTest` 扩展池化/关闭后释放；`MCEFBrowserDragDispatchTest`/公共 API 合同保持通过。
- **4b 浏览器后端接缝**
  1. 提取 `MCEFBrowserBackend` 接口（内部包可见）：导航/执行脚本/回调注册/输入事件/光标/导航状态等；桌面实现 `DesktopJcefBackend` 委托 `CefBrowserOsr`。
  2. `MCEFBrowser` 保留 `extends CefBrowserOsr`（因为公共合同要求可赋值给 `CefBrowser` 且当前桌面实现需要），内部逐步把新逻辑委托给 backend；真正"不继承 CefBrowserOsr"的 Android variant 在 4c 再定。
  3. 把 Phase 2 抽出的输入/弹窗/上传对象接入 backend，验证桌面行为不变。
  4. 测试：公共合同测试 + `MCEFClientTest` + 新增 backend 委托单测。
- **4c Android variant 评估**
  - 依赖真机证据（`FCLHostBootProbe` + 调试 APK 在 Android 15 ARM64 上读数、双 VM 门禁）。在结果出来前只做接口设计，不引入 Android 源集、不激活 browser/frame 能力位、不移除 fail-fast。
- **每小步验收**：桌面单测 + 公共 ABI 合同测试 + 非作者审查 attempt 1/3；无实机则注明运行时未验证。

### Phase 5 — 下载器/设置结构整理（低优先，按需）

1. **F14 下载事务拆分**（保持行为与 22 项下载测试）：
   - `MCEFInstallTransaction`：封装 staging 目录、备份、publish、rollback、recover、删除所有权检查（从 `MCEFDownloader` 搬 `publishInstallation/rollbackInstallation/recoverInterruptedInstall/backupPath/delete*`）。
   - `MCEFInstallLock`：封装 `FileChannel.tryLock` + `OverlappingFileLockException` + 关闭。
   - `MCEFDownloader` 只留编排（源选择/下载/校验/安装）；测试专用构造器合并为包内工厂或 builder。
   - 删除或 `@Deprecated` 旧 URL getter；`sources()` 标签由配置推导（不写死 "R2"）。
2. **F7/F16 HTTP 传输拆分**：
   - 抽 `MCEFHttpRangeDownload`（多段/单段/probe）；`TransientHttpException` 携带 status code 取代字符串匹配；`deleteQuietly` 至少 debug 日志；`openConnection` 重载收敛为参数对象。
   - 加多段失败回退、5xx 分类单测。
3. **F15 manifest 拆分**：
   - 抽 `MCEFManifestCodec`（读/写/索引校验/精确文件集），`validate` 与 `validateFast` 共用头校验；`writeStamp` 失败打日志；`moveReplacing`/原子写工具抽 `MCEFAtomicFiles`，去掉 Downloader↔Manifest 循环依赖。
4. **F17 settings 整理**：
   - 校验范围常量集中；setter 批量/去抖保存（`saveAsync` 合并连续修改）；shutdown hook 后安全拒绝/blob 保存；损坏配置保留并给出明确日志；可选 `MCEFSettingsTest` 覆盖默认/迁移/损坏/边界。
5. **F22 帧队列池化**（若 Phase 4a 未完成则在此做）。
6. 完成后更新本文件、`AI_DECISIONS.md`、根目录 `mcef-1.20.1-refactor-checklist.md`。

## 4. 每阶段验证、审查与提交规则

- 每个 Phase 开始前重跑基线；结束时：
  - `.\gradlew.bat :common:test --configure-on-demand --no-daemon --console=plain`（优先）；如环境阻断，独立 JDK17 证据 + 明确标注；
  - `.\gradlew.bat :common:compileJava`（如可用）；
  - `git diff --check`；`git status --short` 确认只含本 Phase 文件；
- 每个 Phase 一个聚焦 commit（不混装功能、清理和格式化），提交信息写"改了什么/为什么"。
- 每个 Phase 做一次**非作者独立审查 attempt 1/3**；只有实质问题才做一轮定向修复复审（复审不只 3 次硬上限，按风险而定）。
- 停止/回退条件：公共 ABI 合同测试或现有下载/生命周期测试失败且无法在不放宽测试的情况下修复 → 停止并回退该 Phase。
- Android 相关沿用 deepwork 约束：单 JVM/Windows 结果不称为双 VM/Android 支持。

## 5. 未决事项（开工前确认）

1. **开工顺序**：建议 Phase 0 → Phase 1 → Phase 2 → Phase 3 → Phase 4（4a/4b）→ Phase 5；也可先做 Phase 4a/4b。
2. **删除旧公开成员**：`MCEFDownloadListener` 的 done/failed 方法、`MCEFDownloader.getJavaCefDownloadUrl/getJavaCefChecksumDownloadUrl` 是否允许直接删（先做引用扫描；有外部引用就改 `@Deprecated`）。
3. **`CefWindowsShutdownMixin` 改名**是否接受（同步改 `mcef.mixins.json`）。
4. **F3 的选择**：池清理线程是否改为主线程延迟关闭（取决于 CEF/JCEF 线程要求）。
5. 本计划文件是否随下一次提交进入仓库。

## 6. 执行记录

- 2026-12-15：创建初版计划；同日完成第一轮源码体检并扩充为详细版（本文件），尚未修改任何生产代码。
- 2026-12-15 Phase 0（基线）：`:common:cleanTest :common:test` 实跑 **87 项**，0 失败/0 错误/0 跳过（Downloader 22、FrameQueue 22、FCLHostBridge 13、Platform 8、PublicApiContract 8、Lifecycle 5、DragContext 4、MIME 3、BrowserDragDispatch 2）。日志：`C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-phase0-test-rerun.log`。
- 2026-12-15 Phase 1（已收口）：提交 `185f5ad`（计划文档）、`2be287f`（浏览器关闭资源清理/线程调度/cursor 并发缓存 + 新测试）、`a623c78`（settings 并发保存串行化 + 唯一临时文件 + 新测试）、`a4f8d3f`（界面 i18n + 错误屏详情/日志路径）、`818d7f1`（清理 done/failed 重复状态、死重载、空壳方法与过时 getter）、`2b0ab71`（非强制关闭延迟清理、`onBeforeClose`、listener 异常隔离、延迟初始化防重建纹理）、`013479b`（小屏错误页按钮不越界）。
  - 验证：修复后 `:common:test` 实跑 **93 项**，0 失败/0 错误/0 跳过（新增 `MCEFBrowserCloseTest` 5、`MCEFSettingsTest` 1）。日志：`C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-phase1-fix-test.log`；`git diff --check` 通过。
  - 独立审查：attempt 1/3 FAIL（3 项阻塞：非强制关闭提前清理、listener 异常阻断原生关闭、延迟初始化在清理后重建纹理）→ 定向修复 `2b0ab71`/`013479b` → attempt 2/3 **PASS**，无新阻塞项。
  - 已接受非阻塞限制：极低 GUI 高度（<159px）下三枚按钮本身放不下；父类 `CefBrowser_N` 仍带 finalizer；池关闭缺少自动化线程调度测试；测试 JVM 未加载 JNI，属 Java 层验证；下载任务名仍英文硬编码；未知外部调用方若使用已删 public getter 存在二进制兼容风险（已扫描 WebDisplays 2.0.2/3.0.1 无引用）。
- 2026-12-15 Phase 2（已收口）：提交 `2b1014a`（Phase 1 文档回填）、`80165f8`（`MCEFShortcuts`/`MCEFMouseInput`/`MCEFPopupBuffer` + `MCEFBrowser`/`MCEFDragContext` 接线）、`4ccf279`（`MCEFHandlerRegistry` 异常隔离 + `MCEFClient` 委托）、`c057232`（`ModScheme` 可注入 `ResourceProvider` + 路径校验 + 测试）、`6e8d270`（ModScheme classpath 路径修正/流式 `contentLength=-1`/读异常清零 + 真实 classpath 测试资源）、`7b097d1`（handler 注册表 `ConcurrentHashMap`+`CopyOnWriteArrayList` 支持重入/并发注册）、`17cfac8`（关闭时释放 popup 缓存并忽略迟到 popup 回调；popup 测试哨兵值强化）。
  - 验证：修复后 `:common:test` 实跑 **127 项**，0 失败/0 错误/0 跳过（新增 Shortcuts 4、MouseInput 4、PopupBuffer 6、HandlerRegistry 9、ModScheme 8、DragContext +2、BrowserClose +1）。日志：`C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-phase2-fix-test.log`；`git diff --check` 通过。
  - 独立审查：attempt 1/3 FAIL（3 项阻塞：`ModScheme` 前导斜杠资源查找与 `contentLength=0`、handler 注册表重入/并发不安全、关闭后 popup 仍可重分配）→ 定向修复 `6e8d270`/`7b097d1`/`17cfac8` → attempt 2/3 **PASS**，无需第三轮。
  - 已接受非阻塞限制：Windows 大小写不敏感文件系统使测试未必真正走进小写回退分支（逻辑已审阅）；handler 并发安全依据容器契约+源码复核，未做多线程压力测试；计划中的 handler 异常计数未实现（留低优先）；拖拽覆盖光标仍记为 actualCursor（旧问题）；测试 JVM 未加载 JNI/GL/Minecraft。
- 2026-12-16 Phase 3（已收口）：提交 `6a35bdf`（Phase 2 文档回填）、`acd4e6a`（`MCEFBootstrap` 收拢启动/路由/泵/关闭 + Mixin 与菜单委托 + `MCEFBootstrapTest`）、`017428d`（`MCEFCefConfig` + `CefUtil` 单一失败发布/延迟缓存路径 + `MCEFCefConfigTest`）、`b5947fc`（`MCEF` volatile 字段、`MCEFSettingsHolder`、cursor 缓存移回 `MCEFBrowser`）、`d206cbf`（错误屏改为玩家确认才 dismiss，防 QuickPlay 闪切覆盖）、`4fb7c6c`（保留 `CefApp.startup returned false` 原因，缓存目录仅在启用时求值）、`6d1c044`（FAILED 时放行 `ConnectScreen`/`ReceivingLevelScreen` 且不消耗 pending 错误标记）。
  - 验证：修复后 `:common:test` 实跑 **134 项**，0 失败/0 错误/0 跳过（`MCEFBootstrapTest` 4 项、`MCEFCefConfigTest` 3 项）。日志：`C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-phase3-fix2-test.log`；`git diff --check` 通过。
  - 独立审查：attempt 1/3 FAIL（QuickPlay 快速切屏会在错误屏可见前覆盖它）→ 改 dismissed 语义 + 修复 startup 错误信息/缓存求值（attempt 2/3 FAIL：无差别拦截打断 `ReceivingLevelScreen`/`ConnectScreen`，可能触发 30 秒超时）→ 放行连接启动屏且保留 pending（attempt 3/3 **PASS**，无新阻塞）。
  - 已接受非阻塞限制：`RealmsLongRunningMcoTaskScreen` 未纳入放行（若 MCEF 与 Realms 地址获取同时失败，Realms 自有 NPE 风险，待后续评估）；注释未列连接屏例外；`MCEFDownloaderMenu` 仍读全局进度单例 `MCEFDownloadListener.INSTANCE`；`MCEFBootstrapTest` 未模拟完整安装/初始化/泵流程；实际 Mixin 应用、Minecraft 界面、QuickPlay 联机与 JNI 生命周期仍未实测。
- 2026-12-16 Phase 4（已收口）：提交 `287b02a`、`e0d1396`（帧快照消费接缝 + 缓冲池 + `MCEFFrameQueue` 池化/drainTo + `MCEFDesktopFrameConsumer`；`MCEFBrowserBackend`/`DesktopJcefBackend` + `MCEFBrowser` 委托）、`30e85f8`（缓冲池关闭后拒绝归还、`submit` 早退也复位 unpack）、`4fd7eaa`（`MCEFTextureOps`/`MCEFDesktopTextureOps` 可注入纹理操作 + `MCEFRendererTest`）、`4c4214d`（backend 扩展导航/脚本/加载态/焦点/光标 + 桥接 `super`）。
  - 验证：修复后 `:common:test` 实跑 **149 项**，0 失败/0 错误/0 跳过（FrameQueueTest 28、FrameBufferPoolTest 2、RendererTest 2、BrowserBackendTest 5）。日志：`C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-phase4-fix-test.log`；`git diff --check` 通过。
  - 独立审查：attempt 1/3 FAIL（关闭后 `Frame.release()`/并发 offer 回填缓冲池；纹理上传辅助未抽出、backend 范围不足；`submit` 早退跳过 unpack 复位）→ 定向修复 `30e85f8`/`4fd7eaa`/`4c4214d` → attempt 2/3 **PASS**，无第三轮。
  - 已接受非阻塞限制：队列逻辑字节与池容量分别受限，大缓冲复用给小帧时实际容量可能大于帧字节（旧只读视图在 `release()` 后失效，注释可再明确）；`MCEFDesktopTextureOps.createTexture` 配置抛异常时缺显式释放；通用回调注册仍由 `MCEFClient` 承担而非 backend；Minecraft/真实 GL/JNI/CEF 与 Android 真机未验证；4c Android variant 按计划延期（未引入 Android 源集、未启用能力位）。
- 2026-12-16 Phase 5（已收口，整份计划完成）：提交 `e21428a`（`MCEFAtomicFiles` + `MCEFManifestCodec` + manifest/stamp 改用 codec/原子写 + 日志）、`0f2b969`（`MCEFInstallLock`/`MCEFInstallTransaction` + `MCEFHttpStatusException`/`MCEFHttpRangeDownload`/`RequestOptions` + downloader 编排精简）、`16d5c2f`（settings 常量/夹取集中化 + `saveAsync` 合并 + 原子写复用）、`770a211`（严格限定代理隧道 5xx 适配 + loopback 代理与多段回退测试）。
  - 验证：修复后 `:common:test` 实跑 **159 项**，0 失败/0 错误/0 跳过（ManifestCodecTest 3、HttpFetcherTest 4、HttpRangeDownloadTest 2、SettingsTest 2）。日志：`C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-phase5-fix-test.log`；`git diff --check` 通过。
  - 独立审查：attempt 1/3 FAIL（HTTPS 代理 CONNECT 502/503 普通 `IOException` 不再重试；缺多段失败回退测试）→ 定向修复 `770a211` → attempt 2/3 **PASS**，无新阻塞。
  - 已接受非阻塞限制：`MCEFDownloader` 7 个重载构造器保留（公开构造器与包内测试构造器兼容旧测试，收敛延期）；`MCEFSettingsTest` 只验证最终值落盘，未计数写入合并（5 秒轮询有负载偶发风险）；代理测试固定 `127.0.0.1` 与 loopback 绑定地址在 IPv6 优先环境可能不匹配；range 回退测试用 200ms 等待迟到 worker 而非严格完成同步；真实外网/生产代理、Minecraft、GL/JNI/CEF 与 Android 未验证。

### 计划完成状态（2026-12-16）

- Phase 0–5 全部实现并通过各自独立审查门禁；累计新增/调整测试使 `:common:test` 从基线 87 项增至 **159 项，0 失败/0 错误/0 跳过**（`C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-phase5-fix-test.log`）。
- 明确延后/未做：Phase 4c Android variant（依赖真机双 VM 门禁）；`MCEFDownloader` 构造器收敛；handler 异常计数；`RealmsLongRunningMcoTaskScreen` 放行评估；`MCEFSettings` 写入合并计数测试；真实 Minecraft/GL/JNI/CEF 桌面运行验证；Android 真机/引擎构建。

## 7. 发版前安全/架构/复杂度审计（2026-12-16）

审计范围：`common/fabric/neoforge` 全部 main Java 源码（62 文件、510 函数）+ 下载/安装/网络/资源/生命周期攻击面；复杂度工具：`lizard`（agent conda env，Java 解析；CCN 计入 `if/for/while/case/catch/&&/||/?:`）。

### 7.1 发现并已修复

- 归档提取未检查归档文件自身字节上限：`extractTarGz` 现在先校验 `Files.size(archive) <= limits.maxArchiveBytes()`（下载层原有上限，补本地/直接调用防线）。
- Windows 保留设备名（`CON`/`PRN`/`AUX`/`NUL`/`COM1-9`/`LPT1-9`/`CONIN$`/`CONOUT$`，含带扩展名）未拒绝：`validatePortablePath` 现拒绝，且新增对应测试（`console.txt` 等普通名不受影响）。
- HTTP 协议边界：`openConnection` 现只接受 `http/https`，遇到 `file:` 等协议或重定向改为抛 `IOException("Unsupported URL protocol...")`，不再因强制转型产生未受控 `ClassCastException` 并阻断后续源回退；新增直连与 302 重定向测试。
- `MCEFInstallManifest.matchesFileStamp` 快路径补 `file.count` 上限检查，与完整校验一致。
- `ModScheme` 自定义 provider 抛出 `RuntimeException` 时按 404 处理并记录，避免逃逸到 CEF 回调；新增测试。
- `MCEFBrowser.onCursorChange` 对可被设为 `null` 的 listener 判空；新增测试。
- 复杂度：修复前 lizard 默认阈值（CCN>15）有 4 个函数超限：`MIMEUtil.mimeFromExtension` 66、`MCEFArchiveExtractor.extractTarGz` 25、`MCEFInstallManifest.validate` 24、`MCEFArchiveExtractor.validatePortablePath` 16；严格阈值（CCN>10）共 12 个。本轮拆分/表驱动化后：**510 个 main 函数 max CCN=10、max NLOC=47，CCN>10 为 0、CCN>15 为 0**；247 个 test 函数 max CCN=10、>10 为 0。采用门槛：CCN≤10（严于 lizard 默认 15）。

### 7.2 未修复/需知悉的架构与剩余风险

- manifest 不是签名；`validateFast` 依赖目录 mtime 与文件 size/mtime，本地可写攻击者可伪造；威胁模型依赖已下载内容来自 HTTPS checksum/内嵌 bootstrap 哈希（既有已记录边界）。
- `FCLHostBridge` 生产调用只验证 `libfcl.so` 存在并 `System.load`，文件哈希绑定只在诊断 JAR 里做；Android 宿主路径由启动器控制（未改变）。
- `MCEFSettings` 默认 mirror 为个性化域名（`mcef.luotianyi.xin` / `mcef-r2.luotianyi.xin`），公开分发前需确认运营与可访问性预期。
- `MCEFBrowser` 仍继承 `CefBrowserOsr` 且保留约 530 行职责（4c Android variant 延后）；`MCEFDownloader` 仍保留 7 个构造器；`RealmsLongRunningMcoTaskScreen` 未放行；handler 异常计数未实现。
- `ModScheme` 默认资源查找仍使用 `ModScheme.class.getClassLoader()`，真实 Forge/Fabric 多 classloader 资源可见性未在游戏内验证（已留 provider seam）。
- 仅静态/单测验证；真实 Minecraft/GL/JNI/CEF/外网/生产代理/Android 真机未实测。
- 发版构建现状（已解决）：`:neoforge:build` 在 Gradle 8.14.2 下插件解析成功但应用失败（NeoGradle 6.0.21 依赖的 artifactural 3.0.17 反射访问 `DefaultMavenLocalArtifactRepository.versionParser`，8.14 已移除，报 `Could not find 'versionParser'`）；wrapper 已回退到该分支原本的 8.2，经代理下载依赖后 `:neoforge:build`、`:fabric:build`、`:common:test` 均实跑通过（Gradle 8.14.2 下无法应用 NeoGradle，尚未验证 8.14.2 下的 `:common:test`/`:fabric:build`，当前统一用 8.2）。

### 7.3 审计后验证

- `:common:test` 实跑 **164 项，0 失败 / 0 错误 / 0 跳过**（日志 `C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-audit-fix-test.log`）。
- 提交：`3b7361b`（复杂度拆分）、`af3fb61`（安全/输入边界加固 + 测试）。
- 发版构建验证（2026-12-16）：Gradle 8.2 wrapper + 本机 HTTP 代理（`127.0.0.1:10808`），`.\gradlew.bat clean :common:test :neoforge:build :fabric:build --no-daemon` 成功（日志 `C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-release-build.log`）。产物：`neoforge/build/libs/mcef-forge-2.1.6-custom.2.jar`（reobf，含 `mcef.refmap.json`，manifest `Implementation-Version` 与 `META-INF/mods.toml` version 均为 `2.1.6-custom.2`）、`fabric/build/libs/mcef-fabric-2.1.6-custom.2.jar`（`fabric.mod.json` version 为 `2.1.6-custom.2`）；`:common:test` 164 项，0 失败 / 0 错误 / 0 跳过。
