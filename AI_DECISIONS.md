# AI 决策记录

## 2026-11-18 MCEF 定制版下载源顺序

**待定问题**：定制版 MCEF 的 java-cef native 包默认从哪个源下载？原设计是「镜像优先，R2 最终兜底」，但实测镜像的 Cloudflare 橙云链路在用户当前网络下对大文件几乎不可用。

**背景约束**：
- 目标：Forge 1.20.1，Windows/Linux/macOS 全平台，兼容 WebDisplays 2.0.2 / 3.0.1。
- 镜像：`https://mcef.luotianyi.xin`（hk-163-2 + Cloudflare 橙云）。
- R2：桶 `mcef`，自定义域 `https://mcef-r2.luotianyi.xin`。
- 官方源：`https://mcef-download.cinemamod.com`。
- 实测（2026-11-18，本机北京联通）：
  - 镜像经 CF：124MB 整包 60 秒 0 字节；50MB 只下 143KB。
  - R2：124MB / 41.2 秒 ≈ 3.02 MB/s。
  - 源站直连 hk：124MB / 86.7 秒 ≈ 1.43 MB/s。
  - 海外 VPS：US LAX 23.0 MB/s（HIT）、JP NRT 22.2 MB/s、HK HKG 13.4 MB/s、KR ICN 3.1 MB/s。
  - 结论：CF 边缘已全球传播，问题在用户本机 → LAX 的国际链路，不是 DNS/缓存/源站。

**调研参考**：Cloudflare 官方文档（2026-09-14）：可缓存文件上限 512MB；`.tar.gz` 的 `GZ` 扩展名默认缓存；「Max upload size 100MB」只限制请求体上传，不限制下载；CF 支持 Range 请求。实测与文档一致，排除大小限制与缓存规则问题。

**候选方案**
1. **R2 优先，镜像次选**：默认先走 R2（3MB/s），镜像作为次选，官方默认关闭。代价：其他网络下镜像的 CDN 优势用不上；适用条件：当前网络镜像不可用。
2. **镜像优先 + 10 秒探测**：先拉 1MB range，10 秒内失败/太慢就切 R2。代价：首次多等 10 秒；适用条件：希望保留原设计、兼顾镜像健康的网络。
3. **镜像改 DNS-only + Let's Encrypt 直连**：绕开 CF，约 1.4MB/s。代价：失去 CDN、需要证书维护；适用条件：愿意牺牲速度换“镜像优先”。

**选择**：方案 1（R2 优先，镜像次选），并保留配置项 `download-mirror` / `fallback-mirror` / `allow-official-fallback`，用户可随时改回镜像优先。

**选择理由**：当前网络下 R2 是唯一稳定可用的源；R2 不经过 hk 回源，直接由 Cloudflare 存储出，实测 3MB/s。镜像仍保留为次选，其他网络可受益。

**未选原因**
- 方案 2：首次下载固定多等 10 秒，且镜像整包仍可能中途 stall，体验不如直接 R2。
- 方案 3：直连只有 1.4MB/s，且需要额外证书维护，收益低于 R2。

**验证方式**：R2 自定义域整包下载 124,309,309 字节 / 41.2 秒，SHA-256 与官方一致；镜像整包 60 秒 0 字节。下载器单测覆盖源顺序、探测失败回退、内置哈希本地安装。

**风险与回滚**：R2 依赖 Cloudflare 账号与桶 `mcef`；若 R2 不可用，把 `download-mirror` 设为镜像、`fallback-mirror` 留空即可回滚到镜像优先。

## 2026-11-19 FCL Android 平台识别与 JCEF 防误加载

**待定问题**：在 Android 原生浏览器后端和 Android ABI 原生包尚未实现前，MCEF 如何处理 FCL 将 Android JVM 报告为 Linux ARM64 的情况。

**背景约束**：用户确认目标为 FCL + Forge 1.20.1 + Android 15 ARM64，最终需保留游戏内浏览器显示与交互，兼容未修改的 WebDisplays 2.0.2。桌面 `linux_arm64` 是 Linux 桌面 CEF/JCEF，不可仅按 CPU 架构当作 Android 原生库；现阶段不得尝试下载或加载该包，也不得把 Android 检测/Java 编译称为 Android 运行支持。

**调研参考**：用户提供的 FCL 日志含 `os.name=Linux`、`os.version=Android-15`、`os.arch=arm64`，并在加载 `linux_arm64/libcef.so` 时失败。CEF Android 支持议题仍开放（https://github.com/chromiumembedded/cef/issues/1991）；公开的 cefpack content embedder 仍不是 JCEF/OSR 兼容引擎，且其 `CefpackSession` 暴露 Android View/Bitmap 截图接口而非已验证的游戏纹理输出。对本地 WebDisplays 2.0.2 JAR 的 `javap` 检查确认它继承 `MCEFBrowser`、强转该类型、读取 `MCEFRenderer.getTextureID()`，并直接使用 `org.cef` API。

**候选方案**
1. **继续将 Android 映射成 Linux ARM64**：改动少，但会继续将桌面 ELF/native helper 交给 Android linker，重现已知加载失败。
2. **将 Android 平台名直接传给现有桌面下载器**：能避免错用 Linux 名称，但当前没有经过构建、校验并打包的 Android 原生归档，无法产生可运行后端。
3. **独立识别 Android 并在选择桌面归档/装载前 fail-fast**：增加平台分类和公共桌面-JCEF能力门闩；等待 Android 原生引擎完成后再替换门闩。

**选择**：方案 3，作为 Android 引擎实现前的临时安全阶段，不视作最终 Android 支持。

**选择理由**：它阻断了已知错误下载/加载路径，不影响桌面平台和 WebDisplays 的二进制接口，也为后续按后端分流留下单一可测试的能力门闩。

**未选原因**
- 方案 1：与 FCL 的实际启动日志及 Android ELF/linker 环境不符，会再次尝试错误平台包。
- 方案 2：平台名不是原生构建、ABI 产物、资源打包或 JNI 初始化；当前没有对应且已验证的安装包。

**验证方式**：用 FCL 属性组合测试 `Linux` / `Android-15` / `arm64` 识别为 `ANDROID_ARM64`；验证桌面 Linux ARM64、Windows AMD64 和 macOS ARM64 未变；验证 `requireDesktopJcef()` 对 Android 拒绝、对桌面放行；测试下载器拒绝 Android 时文件系统目录尚未创建。JDK 隔离冒烟 7 项通过；Gradle 公共模块全套 41 项通过（Downloader 22、Platform 7、Lifecycle 5、DragContext 4、MIME 3，0 failures/errors/skips）。

**风险与回滚**：该门闩会让 Android 当前仍无法使用 MCEF，但会避免错误原生库导致的启动失败；新 Android 后端通过 ABI、装载、纹理/输入与生命周期验证后，移除门闩并启用 Android adapter。桌面 JCEF 路径保留不变。

## 2026-11-20 Android 后端路线：Chromium Content 兼容适配层

**待定问题**：如何在 FCL Android 15 ARM64 上自建浏览器后端，尽可能保留桌面 MCEF 对未修改 WebDisplays 2.0.2 的行为和 API，并把网页连续帧作为 Minecraft GL 纹理呈现。

**背景约束**：
- 用户要求尽量 1:1 复刻桌面 MCEF，目标是 Fold Craft Launcher + Minecraft 1.20.1 Forge 47.4.0 + Android 15 ARM64/MobileGlues，FCL 源码与独立宿主改动已获授权。
- WebDisplays 2.0.2 字节码显示 `WDClientBrowser extends MCEFBrowser`；渲染器直接绑定 `MCEFRenderer.getTextureID()`；输入转调 MCEFBrowser 的键鼠/滚轮方法；另需脚本、焦点、光标、CefMessageRouter 及自定义 scheme。
- FCL 的 JVMActivity 拥有 TextureView/SurfaceTexture；FCLBridge 经 EGL/ANativeWindow 把 Surface 交给 Minecraft GLFW。未见现成的 MCEF 纹理共享 API。MCEF mod JAR 不能自行添加 APK Manifest、Android native libraries 或 Chromium child process service。
- FCL 源码工作树当前固定在 `C:\Users\Administrator\Desktop\mcef 重构\.fcl-android-mcef-work` 分支 `mcef/android-mcef-host`，仅为已授权的隔离宿主工作区；尚无源码改动、提交、推送或打包。
- 本机无 Android SDK/NDK/CMake/Ninja/adb，C: 剩余空间约 60 GB；公开 Chromium/cefpack 源构建估算约需 150 GB 盘和 32 GB 内存。当前主机无法执行完整 Chromium 原生构建或 Android 设备验收。

**调研参考**：
- CEF 官方 Android 支持议题仍开放：<https://github.com/chromiumembedded/cef/issues/1991>；当前 vendored JCEF 的 AWT/Swing、桌面 CEF helper 和 native loader 不能直接运行成 Android 后端。
- 新发布 `maceip/cefpack` v0.2.1 是 Android Chromium Content 嵌入的源码参考，而不是已验证的 CEF/JCEF/OSR 替换件；其公开 session 用 Android View/PixelCopy Bitmap，不暴露 Minecraft 可绑定的连续纹理接口，且默认禁用 JavaScript/WebGL。未将其二进制或依赖纳入工程。
- Chromium Android content embedding 和 FCL Surface/双 VM 桥接可作为设计参考；帧共享与 EGL context 合同仍需实机原型证明。

**候选方案**
1. **完整移植 CEF/Alloy 到 Android**：尽量保持 CEF/JCEF API，需移植 Chromium 桌面 Views/Aura/windowing 和 helper/service 生命周期；代价最大且上游没有 Android 发行/嵌入层。
2. **自建 Chromium Android Content 后端 + MCEF/JCEF 兼容适配**：在 FCL APK 中加入 Android content engine/子进程宿主，通过自维护 `org.cef`/MCEF 兼容层保留 WebDisplays 所用调用面，并用 EGLImage/AHardwareBuffer 或经过门禁的像素上传接入 Minecraft GL 纹理；不等待 CEF 上游 Android 支持。实现成本仍极高，且必须通过纹理/同步与行为门禁。
3. **Android WebView/PixelCopy 覆盖或截图回传**：可快速做演示，但不是自建引擎；位图读回不等价于 OSR 连续纹理，不能满足用户的 1:1 目标和 WebDisplays 世界屏幕性能合同。

**选择**：方案 2，作为实现方向；仍以可工作的连续 Minecraft GL 纹理、WebDisplays 二进制兼容和目标设备实测作为是否继续扩展的硬门禁，不把源码编译等同完成。

**选择理由**：它使用 Chromium 的 Android-native content 运行模型，绕开 CEF 当前缺失的 Android embedding，同时可在 MCEF 里保留 WebDisplays 所依赖的类名/调用面；比维护完整桌面 CEF Views/Aura 移植更可验证，也比 WebView 位图路线更符合自建和游戏内纹理目标。

**未选原因**
- 方案 1：CEF 上游无官方 Android embedder/构件，桌面 Views/Aura 依赖缺少 Android 实现，当前主机也不足以完成所需 Chromium 构建；并非理论上绝不可能，故作为以后可重新评估的高成本候选。
- 方案 3：不满足自建 native engine、持续纹理、JavaScript/WebGL 与 world-screen 交互目标；cefpack 当前公开 API 的 PixelCopy 证据不能证明与 JCEF OSR 等价。

**验证方式**：先建可复现的 Chromium Android arm64-v8a 构建/打包/ELF audit；再在 FCL 宿主中实测 lib load、Chromium child services、资源、FCL ART/OpenJDK bridge；随后验证纹理连续更新、dirty rect、透明/popup、JavaScript/router、按键/触摸/IME/光标/滚轮、resize/DPI、pause-resume 和干净关闭；最终不修改 WebDisplays 2.0.2 完成 in-world screen 与 MinePad 实机用例。任一阶段未实机通过，不宣称 Android 运行支持。

**风险与回滚**：所有 FCL 改动仅在独立分支/工作树；Android JCEF 兼容层与桌面 JCEF 源文件隔离。新后端未经构建、打包和实机门禁前，保留当前 `requireDesktopJcef()` fail-fast。若纹理跨 GL context/Surface 方案无法证明或 Chromium build 资源不可提供，保留 Android fail-fast 和桌面行为，不回滚用户已有的下载器/设置改动。

## 2026-11-20 Android 与桌面 MCEF 交付物隔离

**待定问题**：在尽量保持原版 WebDisplays 2.0.2 二进制/API 行为的前提下，Android 端应与桌面 MCEF 共用一个 mod JAR 运行时分支，还是单独提供 FCL/Android 专用 MCEF 变体。

**背景约束**：
- WebDisplays 2.0.2 的 `WDClientBrowser` 直接继承 `MCEFBrowser`，并将 MCEF browser / renderer / CEF app/client 类写入其二进制调用点。
- 当前 `MCEFBrowser` 继承桌面 JCEF `CefBrowserOsr`；OSR 构造会转入 JCEF native browser 调用。FCL Android 的 OpenJDK 运行时报告 Linux/ARM64，但没有桌面 CEF 及 `jcef_helper`。
- 为最大限度保留桌面既有二进制和 native 行为，避免为 Android 共用实现而重写桌面类层次。
- 已获准在固定 FCL tag 的独立 worktree 改宿主源码；尚未写 Android host/backend 生产代码。

**调研参考**：WebDisplays 2.0.2 JAR 的 `jdeps`/`javap` 证明其对上述类型的硬链接；MCEF `MCEF.java`/`MCEFApp.java`/`MCEFClient.java` 暴露的 CefApp/CefClient 类型描述符也被外部模组使用。FCL tag `1.3.2.7` 源码固定在 commit `f426cb92ce713d030e7be98dec3b960e49b066bc`。

**候选方案**
1. **单一 mod JAR + 运行时策略对象**：把 MCEFBrowser 改为 backend composition/common façade，桌面实现和 Android 实现按平台选择。优点是用户只装一个 mod；代价是改变公开继承链和大量 JCEF 暴露类型，可能破坏现有模组的二进制兼容。
2. **桌面与 FCL Android 分发变体**：桌面保持现有 JCEF/OSR 类层次和二进制不动；Android Forge 变体在相同公开包名/方法描述符下提供 Android 兼容实现，并要求配套 FCL APK host/native bundle。优点是把桌面风险与 Android JCEF shim 隔开，适合未经修改 WebDisplays；代价是维护两套构建/分发工件，并要求用户安装匹配的 FCL host。
3. **共用 JCEF API 源并全平台重写 native 实现**：尽可能统一 Java API；代价是需要完整维护桌面和 Android 的 native/CEF API兼容，触及范围和回归面最大。

**选择**：方案 2，先保持桌面 mod/JCEF 实现原样，将 Android runtime façade、Android browser adapter、FCL host/native bundle 作为显式匹配的 Android 交付变体。

**选择理由**：目前的高优先级是原版 WebDisplays 不改可工作，而其字节码直接链接 `MCEFBrowser`/JCEF 类型；把 Android 运行时与桌面 `CefBrowserOsr` 继承链隔离，降低桌面行为回归和无意二进制破坏风险。

**未选原因**
- 方案 1：`MCEFBrowser` 继承链属于外部二进制链接面，无法假设变更仍与 2.0.2 兼容；需以 Android 变体提供兼容 descriptor，而不是先破坏唯一现有类。
- 方案 3：同时改动桌面 JCEF native bindings 会把 Android 未验证代码的风险扩散到所有现有桌面用户，且当前无 Android NDK 构建条件。

**验证方式**：Android variant 发布前对 `WDClientBrowser` 构造、`MCEFBrowser` casts、`MCEFRenderer.getTextureID()`、`CefApp`/`CefClient` 返回类型做 descriptor 与调用类型对照；桌面完整 suite/build regression；Android variant 在 FCL 目标 APK 中按具体 ABI 加载后，运行未经修改 WebDisplays 实机验收。`MCEFPublicApiContractTest.java` 当前 8 项，检查选定公开成员的返回/参数类型、实例或静态调用、非抽象实现和 `CefBrowser` 可赋值性，并用反例 fixture 确认错误调用类型确实被拒绝。接受合法继承的公开方法，不要求所有方法必须在当前类中声明；这不是完整的第三方链接扫描或行为等价证明。2026-11-21 整套公共测试 74 项通过；仍需 Android variant 和真机验证。

**风险与回滚**：双工件会造成 Forge 版本、FCL host APK、native engine bundle 必须成套匹配；用独立工件名/版本兼容声明明确绑定。新 variant 或 FCL 变更失败时，仅撤回 Android 工件，桌面版本与现有下载器变更保持原样。

## 2026-11-20 跨线程帧队列的溢出策略

**待定问题**：Android 上 CEF 的 paint 回调线程不能触碰 Minecraft 的 GL context，帧必须复制后交给渲染线程；当生产者快于消费者时，队列溢出应该丢最旧帧还是拒绝最新帧。

**背景约束**：
- CEF 的 paint 缓冲只在回调期间有效，必须复制出队。
- 浏览器画面是"最新状态优先"：旧帧被新帧完全取代，重放旧帧只会增加可见延迟。
- 渲染线程每帧只能上传有限数据，不能让上传阻塞游戏主循环。
- 桌面路径不经过该队列：桌面 CEF 消息循环本就在 `GameRenderer.render` 内泵，直接上传既正确又最快。

**调研参考**：无成熟先例可直接照搬（Chromium/CEF 的 OSR 消费者由 embedder 自行实现）；参照游戏与视频管线通用的"最新帧优先、有界丢弃"做法，以及本项目 `MCEFBrowser` 现有 dirty-rect/popup 语义。

**候选方案**
1. **丢最旧（有界队列 + 覆盖）**：队列满时移除队首，保留最新帧。代价：丢帧不可见地发生，需要指标；适用条件：实时画面。
2. **拒绝最新（背压）**：队列满时 `offer` 返回 false，由生产者等待或丢帧。代价：把压力反推给 CEF 回调线程，可能拖慢浏览器或造成卡顿。
3. **无界队列**：永不丢帧。代价：内存随卡顿无限增长，最终 OOM；不适用于移动设备。

**选择**：方案 1，双限界（默认 2 帧 / 64 MiB），溢出丢最旧并累计 `droppedFrames`。

**选择理由**：完整画面快照可取最新状态；淘汰旧的待处理帧可限制排队延迟和待处理字节。此限制不是原生内存总上限：当前复制中的缓冲、消费者持有的帧和等待 GC/Cleaner 的缓冲均在队列预算之外，缓冲池和最终 native 资源生命周期还未实现。

**未选原因**
- 方案 2：CEF 回调线程被阻塞会连锁影响渲染与输入响应，且 embedder 无法可靠地"稍后重试"一次 paint 回调。
- 方案 3：移动设备上不可接受，卡顿一次就可能吃掉数百 MB。

**验证方式**：`MCEFFrameQueueTest` 当前 22 项：完整像素复制隔离、丢掉中间 paint 后画面重建、首帧/resize/null/空区域、缓冲状态与只读保护、确定性溢出、混合尺寸预算、超大尺寸乘法检查、关闭计数，以及并发双方异常与线程清理。2026-11-21 完整 `:common:test` 74 项通过，0 failures/errors/skips。

**风险与回滚**：丢帧会造成画面跳变，需在 Android 实机上观测 `droppedFrames` 并调节限界；若某设备持续丢帧，应先测量生产/消费吞吐再调整分辨率或预算，增加排队本身不能解决持续过载。该队列当前未接入桌面热路径。

## 2026-11-21 丢帧后的完整快照刷新

**待定问题**：帧队列会淘汰中间 paint，但最新 paint 的 dirty rect 只描述相邻生产帧的变化，不能直接作为消费者最后一次上传后的全部变化。

**背景约束**：队列当前已经复制每个完整 BGRA 缓冲；首帧和 resize 同样需要初始化全部纹理。该队列尚未接入 FCL 或 Android 引擎。

**调研参考**：本仓 `MCEFBrowser.paintView`、`MCEFFrameQueue` 和新增 `returnedRegionsReconstructLatestSnapshotAfterDroppingAnIntermediatePaint` 用例。以三个像素的 A/B/C 快照验证：B 改第二个像素后被淘汰，C 只报告第三个像素的 dirty rect；旧策略会漏掉第二个像素的更新。子任务隔离 JVM 复现先失败于 byte[4]，修复后通过；主任务随后执行完整 Gradle 测试。

**候选方案**
1. **全帧刷新**：每个返回的快照都给出整帧区域，天然兼容丢帧、首帧和尺寸变化；代价是增加 GPU 上传带宽。
2. **合并区域与消费者版本**：追踪自消费者最后确认后的所有脏区、尺寸及弹出层代次；可优化上传，但引入确认和代次管理。
3. **沿用当前 paint 的 dirty rect**：实现最少，却已被画面重建用例证伪。

**选择**：方案 1，作为正确性优先的队列合同。

**选择理由**：已有完整像素快照，不需再维护跨帧依赖；明确牺牲带宽以避免静默残影。

**未选原因**：方案 2 留待真实 Android adapter 和性能测量后设计；方案 3 会漏更新，不能继续使用。

**验证方式**：使用仅按队列返回区域拷贝的消费者重建最终像素，验证 A/B/C、首帧、resize、空区域及淘汰下与最新快照逐字节一致；该结果不等于真实 GL 或 Android 性能验证。

**风险与回滚**：全帧上传可能降低帧率；先保留该安全合同，未来优化必须继续通过像素重建用例。不得只回退到旧的局部 dirty rect 策略。

## 2026-11-21 FCL 生命周期先以原生数值快照交接

**待定问题**：在没有 Android 引擎或 NDK 构建证据前，先建立哪一段真实 FCL/模组宿主接口，且不把诊断状态冒充浏览器能力。

**背景约束**：FCL 有 ART 与嵌入 OpenJDK；单独的 mod JAR 无法添加 Activity/服务或让另一 VM 的 Java 对象引用变得可用。用户已授权独立 FCL 工作树源码修改。此阶段不调用或修改桌面 CEF，不移除 Android fail-fast，不引新依赖/后台线程。

**调研参考**：FCL 固定 tag 的 `FCLBridge`、`JVMActivity`、原生 `fcl_bridge.c`；Android 官方 [JNI tips](https://developer.android.com/ndk/guides/jni-tips) 的线程局部 JNIEnv 和引用生命周期约束。源码中的同路径并不足以证明不同加载器共享同一份 native 全局变量，必须留给双 VM 真机门禁。

**候选方案**
1. **从模组线程直接回调 ART 对象**：可表达完整命令，却需要正确管理另一 VM 的线程、对象引用和 UI 调度，当前无法运行验证。
2. **立即创建请求线程/命令队列**：可隔离 JNI 调度，但增加线程、超时、取消和资源所有权；还没有引擎消费者。
3. **先发布 POD 生命周期快照**：ART 生命周期更新四个数，原生短锁保护，模组 JVM 拷贝读取并校验窗口代次；不提供浏览器/帧能力。

**选择**：方案 3，仅实现元数据桥。

**选择理由**：能接入 FCL 已有 Activity 入口，避免跨 VM 对象/线程假设，并让旧窗口的迟到事件不会改写新 owner。不是完整浏览器命令通道。

**未选原因**：方案 1 与 2 留待引擎及真实加载条件具备后，不把未经验证的跨 VM 回调和线程生命周期扩散到普通游戏启动。

**验证方式**：`tools/verify_mcef_host.py` 用真实 JDK 17 编译 host/state/合同并输出 PASS；两侧 `javac -h` 声明与三个 C 导出名／参数匹配；MCEF 最近一次完整公共测试 87 项通过，其中 13 项检查快照协议。后续用 `tools/verify_mcef_native.py` 直接编译同一生产 C 源为 Windows x64 DLL（MSVC 19.51.36257，C11 原子支持，JDK 17.0.20.1 头），真实单 JVM 调两侧实际 native 入口，输出 `PASS checks=54`。覆盖目标 JNI 异常、旧 owner、复制隔离和有限并发，后者校验 epoch／状态配对与精确终态 `{1,1,3299,ACTIVE}`。验证脚本的 Python 回归 11 项通过：清洗子进程 JVM／CL／LINK 选项且不改父环境，工具链失败立即退出，每轮独立输出目录，并要求完整 PASS 标记。两份 DLL 的反例证实这两个 Windows 独立映像不共享静态快照；它不能替代 Android 双 VM 实测。独立复审 attempt 2/3 未发现当前受控切片的阻断；上述三组测试计数分开，不合并成 Android 通过率。

**Android 构建补证**：[Android 校验器](../.fcl-android-mcef-work/tools/verify_mcef_android.py) 用 FCL 固定 NDK `27.0.12077973`／API26，直接编译同一生产 C 源为 12,112 字节的 `libmcef_host_contract.so`。NDK Windows 归档的官方目录大小／SHA-1 已实核，本机另存 SHA-256 和来源记录，工具链保存在 AgentVault。实际文件为 ELF64／小端／ET_DYN／AArch64，四个 PT_LOAD 的对齐都是 16384，三个 JNI 入口为已定义函数；DT_NEEDED 仅 libc.so／libdl.so。Android IDENT 由独立复核确认为 API26／r27／12077973，源码和产物摘要与报告一致。新校验器的 13 项回归通过，独立 gate attempt 1/3 无阻断；不与此前 87／54／11 项相加。该步骤不执行 Android `.so`。

**完整目标补证**：[完整 fcl 检查器](../.fcl-android-mcef-work/tools/verify_fcl_android.py) 通过真实固定 ByteHook 1.0.10 AAR 的等价 Prefab imported target，配置原生产 CMake 并仅构建 fcl。CMake／Ninja／NDK 均复用已核验工具；没有手工替代源表、fake header、stub 或生产 C 修复。三份原目标 C 源实际编译链接，libfcl 为 84,112 字节，SHA-256 `3092fba585a9754ab2dfebc7c54105fec762671d35fcf086dc6b7054bd9e96ef`；11 个 JNI 相关函数及 fcl 全局符号保留，三个 LOAD 均 16384。44 项输入在构建前后保持一致，原两份加载器 C 和公共头与只读基线逐字节相同；9 项新回归及独立初审通过。对 ByteHook 单独验得 Prefab／jni ARM64 库均 4096 对齐，报告完整闭包／APK 标记保持 false；AAR／POM／provenance 已进 AgentVault 并登记。这里是已核单一 Prefab 模块的构建适配，不宣称通用 Prefab／AGP 已验。

**风险与回滚**：Android 构建证据现覆盖桥接单编译单元和完整 fcl CMake 目标；其他原生目标、JVMActivity／APK、Chromium 引擎未构建／运行，ART 与 OpenJDK 是否共享同一 ELF 映像／POD、16 KiB 系统运行及网页帧输出仍未实测。ByteHook 的 4 KiB 段使本次依赖闭包不能算 16 KiB 通过；保持版本不变并记录限制，没有改段头冒充对齐或无依据升级。自动 notes 检查当前仅匹配 Android 文本，IDENT 的结构／值由本轮独立解码确认，后续可补自动化；依赖黑名单也不证明任意未知依赖可用。native 发布中断时，Java 停用不保证清空原生缓存；代次检查不是未来渲染的原子授权。能力位仍固定 1，browser bit 2／frame bit 4 和 Android 保护均未放开。新增构建检查只写独立 ignored run 目录；可移除检查脚本或 optional 接线，桌面实现保持隔离。

## 2026-11-21 FCL 链接器辅助代码使用运行时页大小

**待定问题**：完整六目标实编在 `driver_helper/nsbypass.c` 的三处 `PAGE_SIZE` 使用处失败，如何兼容 NDK r27 的 flexible-page-size 构建而不恢复固定 4096 假设。

**背景约束**：仍使用生产 CMake、NDK 27.0.12077973、API26、真实 ByteHook 1.0.10 与 `--no-undefined`；只改独立 FCL 工作树中实际报错的代码，不修改只读克隆、NDK 或项目最低 API。本轮没有 Android 执行证据。

**调研参考**：已核验安装的官方 NDK r27 源码 `build/cmake/android-legacy.toolchain.cmake:460–461` 和 `flags.cmake:33–34` 均在启用 `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES` 时定义 `__BIONIC_NO_PAGE_SIZE_MACRO`。这是本轮实际编译命令中宏缺失的来源。Android 官方页大小指南为 <https://developer.android.com/guide/practices/page-sizes>；本轮在线重新获取失败，因此修复依据是本地已核验工具链、实际编译错误和 Bionic 运行时页大小查询接口，没有把网络失败当作新文档证据。

**候选方案**
1. **重定义 PAGE_SIZE=4096 或关闭 flexible pages**：最少源码改动，却把设备页大小假设重新写回去，并绕过本轮明确要验证的条件。
2. **读取运行时页大小并保持只读执行保护**：用 `sysconf(_SC_PAGESIZE)`，仅接受正数；按该大小向下对齐地址，检查 RX `mprotect` 失败并走既有 false 返回路径。
3. **同时重写私有 linker 指令扫描与 namespace 旁路**：可能改善旧实现，但需要真实设备和多 Android linker 版本证据，超出已证实的宏兼容问题。

**选择**：方案 2。删除原 `mprotect(loader_dlopen, PAGE_SIZE, RWX)`：该地址未经页对齐、返回值未检查，且后续没有修改代码的操作；不能在解决对齐时反而使无用的可写可执行权限请求生效。

**选择理由**：只修实际编译边界与对应失败处理；同时适用于运行时不同页大小，不增加新依赖、假实现或写代码页行为。

**未选原因**：方案 1 会掩盖固定页大小缺陷；方案 3 改变更多既有驱动加载语义，当前没有设备证据支撑。

**验证方式**：保留首次失败的完整原 CMake 构建报告；修复后同配置增量实编已使全部六目标链接通过。随后[全新目录正式报告](../.fcl-android-mcef-work/FCLauncher/build/fcl-native-set-contract/run-97bea86945674f8baa403843473cb163/report.json) 为 PASS：六个原目标／23 份 C 源、全库 LOAD16384、逐库 JNI／SONAME／实际声明依赖和 linkerhook GLOBAL 均核对；55 项输入摘要未变。声明依赖图为 14 节点／33 边，七个系统节点的证据是实际 NDK API26 链接 stub，不能当手机系统库实证。四份校验器的 Python 回归共 45 项通过，其中新增集合检查器为 12 项；本地 AWT 产物上下文例外与原始 CRLF 源解析的误判均已有回归，原 desktop 禁令未放宽。独立复审 attempt 1/3 通过，无实质问题；审查者独立解码当前六库 ELF、JNI 与 Android IDENT、GLOBAL、真实六条 `--no-undefined` 链接命令及 14 节点图，并复核 55 项输入哈希，未重复编译或重复执行测试。结果记录在宿主合同和 deepwork 状态，不把静态检查当设备运行。

**风险与回滚**：旧 BL 无界扫描、分支解码和 Android 私有 linker 结构依赖仍在；本修复不宣称 namespace 旁路或 16 KiB 真机可用。可独立回退这份 C 的局部差异，但会恢复本轮 flexible-page-size 编译失败。ByteHook 的 4 KiB 对齐限制仍保留，MCEF Android fail-fast 和 browser/frame 能力位不变。

## 2026-11-21 在现有中文工作目录执行 Android Java 构建

**待定问题**：补齐真实源码模块和固定 Gradle 后，Android Gradle Plugin 在应用配置阶段拒绝当前中文路径，尚未进入 Java 编译，如何继续取得源码构建证据。

**背景约束**：现有独立 FCL 工作树及授权改动位于用户指定工作区下；不能移动、重置或覆盖这些修改。继续使用 Gradle 8.13、AGP 8.13.2、Kotlin 2.3.20、JDK17；不升级依赖或改写生产 Gradle 文件。新获取 SDK 位于独立 AgentVault 路径，仅通过子进程环境传入。

**调研参考**：真实首次两个 Fordebug Java 任务在 `FCL/build.gradle.kts` 的插件应用处失败，错误明确为 Windows 非 ASCII project path，并由 AGP 自身提供 `android.overridePathCheck=true` 选项。前轮同一中文工作区已成功执行原 CMake 的六库构建；这不能保证 AGP 的其余工具也兼容此路径，但说明不能据路径检查直接判源码或 NDK 不可编译。Gradle 官方 toolchain 文档明确提供 `-Dorg.gradle.java.installations.auto-download=false`，构建驱动采用该系统属性形式限制自动获取。

**候选方案**
1. **移动现有工作树到纯 ASCII 路径**：可能避开旧 Windows 工具限制，但会改变用户路径，并影响既有工作树和绝对路径证据。
2. **再建 ASCII 工作树并迁移全部未提交改动**：保留原树，但需要同步跨仓库接线、未跟踪文件和大体积资产，增加双份工作树漂移风险。
3. **仅当前构建调用传入路径检查例外**：当驱动检测实际 ROOT 含非 ASCII 时追加 `-Pandroid.overridePathCheck=true`，在报告中显式记录；继续让真实编译工具暴露任何后续路径错误。

**选择**：方案 3，用于当前受控 Android Java 编译门禁。没有写入项目或用户 `gradle.properties`，没有把检查例外当作所有构建和 APK 路径兼容的证明。

**选择理由**：保持现有源码和用户路径，将例外限制在可回滚的单次调用；保留实际编译任务、完整日志与输入摘要作为验收依据。

**未选原因**：方案 1 会不必要地改动现有工作区位置；方案 2 在尚未证明后续工具确实失败前引入额外同步与磁盘成本。若真实工具出现无法消除的路径错误，再评估 ASCII 构建副本。

**验证方式**：[构建驱动](../.fcl-android-mcef-work/tools/verify_fcl_host_build.py) 固定执行 FCLauncher 与 FCL 的两个真实 Fordebug Java 编译任务，原 2 GiB heap、worker2；报告记录路径例外、命令、JDK版本、任务完成状态、完整日志摘要和输入前后哈希。[正式报告](../.fcl-android-mcef-work/FCLauncher/build/fcl-host-build-contract/run-c12c395b664c4096aac56cebc939cc9a/report.json) 已为 PASS：两个任务均实际 EXECUTED，75 个 actionable task 全部执行，5 分 55 秒构建成功，24 项输入摘要前后一致；四个实际 Gradle intermediates 类文件 major61，另保存摘要。原始 UTF-8／CP936 混合日志保留不变，可读副本逐行严格解码且无替换字符。非作者独立复审 attempt 1/3 已通过，复算 24 项输入／日志／四个实际 class 摘要，并以只读 javap 确认 nativePublish `(JI)V`、安装和 Activity 生命周期调用；没有重复编译。exit0、配置成功或工具版本输出均不能替代源码任务成功。

**风险与回滚**：旧工具对中文路径的潜在问题仍由真实任务检验；该 Java 构建阶段本身不证明 APK、native AGP 打包或设备运行。移除驱动中的单次选项即可恢复 AGP 原路径门闩，其他源码与全局设置不受影响。

## 2026-11-21 通过显式 JAR 载荷准备真实宿主快照观测

**待定问题**：ARM64 调试 APK 已构建并通过静态宿主接线审查后，如何给后续设备测试提供 OpenJDK 消费端，而不把本机或单 JVM 测试冒充 ART／OpenJDK 交接。

**背景约束**：现有 FCL 有 JAR Executor 路径，最终经 JLI_Launch 运行嵌入 OpenJDK；现有模组客户端提供显式 probe。当前尚未取得 Android 运行证据，也不能从同一库路径／文件摘要推断静态 POD 共享。JAR_EXECUTOR 不创建 GAME owner，完整生命周期仍要另测。

**调研参考**：固定源码 JarExecutorHelper 会按主类 major61 自动选 Java17，但 profile 显式 Java 选择优先；JarExecutorLauncher 仍添加 Cacio、renderer 和自动 Xms／Xmx。FCLauncher 设置既有 JAR 日志路径，MCEFPlatform／FCLHostBridge 是纯 JDK 客户端源码，可独立编译而无需桌面 CEF 或 Android framework 替身。

**候选方案**
1. **伪造 ART 或改系统属性跑本机正例**：便于造出成功路径，却不能提供真实跨 VM 证据。
2. **立即增加自动 instrumentation／Activity 入口**：以后能驱动宿主生命周期，但仍需嵌入 JVM 消费端和真实设备，还会新增生产接线与 APK 验证范围。
3. **单独的显式 JAR 观察程序**：编译实际两份客户端与诊断主类，绑定已验 APK 的宿主文件摘要，经现有 JAR Executor 运行；先记录事实，不自动标两 VM／生命周期／浏览器通过。

**选择**：方案 3。只增加工具源码与诊断产物，不修改生产发布器、启动时序、能力位或系统环境。

**选择理由**：复用真实客户端和既有 JLI 路径，让后续测试能取得 VM／PID、文件身份与原始快照，避免引入尚无设备证明的回调／线程接口。

**未选原因**：方案 1 会混淆证据层级；方案 2 留给 GAME 生命周期门禁，当前不能替代消费端观察，也没有必要为 boot 诊断先增加生产入口。

**验证方式**：2026-12-15 以真实 JDK 17.0.20.1 编译／打包通过（56,672 字节，SHA-256 `2d0710dda04c31d61591c857c5127a206f48272b25bdddf50e50e7688c9fdb25`），JAR 只含三份实际源码相关类（8 个类均 major 61）及绑定／源码／许可／构建元数据；实际执行 help 退出 0、默认与 `--samples 1` 在 Windows 退出 2（UNSUPPORTED_PLATFORM）、`--samples 0` 退出 64（INVALID_ARGUMENTS），四次均 `native_probe_attempted=false`，未设置假的 Android 属性。报告：`.fcl-android-mcef-work/FCLauncher/build/fcl-host-probe/run-e57a6e86eea34818905e4a757f7ec08a/report.json`。非作者独立审查 attempt 1/3 通过，无阻塞发现。设备端的发布快照只标为观察结果，并需与匹配 APK、ART 进程／装载证据关联；Android 设备／双 VM 结果仍未验证。

**风险与回滚**：文件摘要相同不是加载映像相同；全零不能唯一归因于不共享，正 epoch 快照与 current 检查也不是原子授权。有限采样不能强停卡在 JNI 的调用；JAR Executor 仍有原 RAM／Cacio／renderer 开销，JVM 堆上限不是总 RAM。移除独立工具／产物即可退回，不影响已验 APK、原生产源码或桌面 MCEF。

## 2026-12-16 MCEF 石山重构：分阶段小步方案与完成记录

**待定问题**：桌面 MCEF 在完成 1.20.1 下载器/生命周期首轮重构后，如何在不破坏 WebDisplays 2.0.2 公共 ABI 与桌面 JCEF/OSR 热路径的前提下清理剩余强耦合代码，并为 Android 后端预留可替换接缝。

**背景约束**：
- 公开 ABI 由 `MCEFPublicApiContractTest` 锁定（`MCEFBrowser` 可继承非 final/abstract、公共构造器与输入/renderer 方法、`MCEF` 静态 API、`MCEFApp/MCEFClient.getHandle` 返回 JCEF 类型）；
- 桌面热路径 `GameRenderer.render` 泵 CEF 消息循环、`onPaint` 在 GL 线程直接上传纹理；
- 不引入新依赖、不改 vendored `org.cef` 公共层、不放宽合同测试；Android fail-fast 与 browser/frame 能力位在真机证据前保持原样；
- 本机无 Minecraft/GL/JNI/CEF/Android 运行条件，只能以 Gradle `:common:test`（含 Loom 映射编译）与独立审查作为证据，且必须标明未验证边界。

**调研参考**：无直接可照搬的成熟先例；采用本项目既有 deepwork 分阶段门禁（每阶段非作者独立审查 attempt 1/3，实质问题定向修复复审）与测试优先的小步重构方式。详细体检与计划见 `docs/REFACTOR_PLAN.md`（F1–F23 清单 + Phase 0–5）。

**候选方案**
1. **一次性大重构**：同时拆 `MCEFBrowser`、初始化、下载器、设置和 Android 变体。收益是步骤少；代价是单次风险面覆盖全部核心路径，缺真实运行时验证时几乎无法证明行为不变。
2. **只修 P0 隐患，不做结构重构**：风险最低，但 `MCEFBrowser` 上帝类、静态全局网和下载器过程式堆积仍在，Android 后端与后续维护继续受阻。
3. **分阶段小步重构 + 每阶段测试与独立门禁**（Phase 0 基线；Phase 1 可靠性/死代码/i18n；Phase 2 输入/弹窗/资源/注册表纯化；Phase 3 启动/生命周期协调器；Phase 4 帧与浏览器后端接缝；Phase 5 下载/HTTP/manifest/settings 整理；Android variant 4c 延期到真机证据）。

**选择**：方案 3。

**选择理由**：每阶段可独立测试、独立提交、独立回滚；先修可靠性隐患再抽纯逻辑，最后才碰高风险接缝，能在无真实游戏运行环境时最大限度保持行为等价，并把无法验证的 Android/真机部分明确延期。

**未选原因**
- 方案 1：一旦引入桌面回归，难以定位是哪个抽象层次导致，且没有真实 GL/CEF 证据兜底。
- 方案 2：虽能消除 P0 明雷，但结构性石山仍在，后续 Android 移植仍需重做同类改动，且违背本轮"按文档完成重构"的目标。

**验证方式**：Phase 0 基线 `:common:cleanTest :common:test` 实跑 87 项通过；各阶段依次 90→93→120→127→133→134→143→149→156→**159 项，0 失败/0 错误/0 跳过**（各阶段日志在 Temp opencode 目录，最终 `mcef-phase5-fix-test.log`）。每阶段独立审查均先暴露真实问题后修复通过：Phase 1 attempt 1 FAIL→2 PASS；Phase 2 FAIL→2 PASS；Phase 3 FAIL→FAIL→3 PASS；Phase 4 FAIL→2 PASS；Phase 5 FAIL→2 PASS。修复的真实缺陷包括 `MCEFBrowser.close(boolean)` 绕过清理、settings 并发保存冲突、`ModScheme` classloader 前导斜杠与 `contentLength=-1`、handler 注册表重入失败、关闭后 popup 缓存可重分配、QuickPlay 错误屏被覆盖或阻断 `ReceivingLevelScreen`、关闭后缓冲池回填、纹理上传辅助缺失、HTTPS 代理 CONNECT 5xx 不再重试等。未验证边界：Minecraft/真实 GL/JNI/CEF/外网/代理生产环境/Android 真机。

**风险与回滚**：所有阶段按原子提交落在 `custom/1.20.1-offline`（可分阶段 revert）；公共 API 合同测试与既有下载/生命周期测试保持通过，未放宽断言。延期项：Phase 4c Android variant（依赖真机双 VM 证据）、`MCEFDownloader` 7 个构造器收敛、handler 异常计数、`RealmsLongRunningMcoTaskScreen` 放行评估、settings 写入合并次数测试、真实游戏运行验证。若任何改动被证明回归，可按阶段回退到对应 commit 而不影响其他阶段。

## 2026-12-16 发版前安全/架构/复杂度审计

**待定问题**：在最终打包发版前，如何处理审计发现的输入边界加固点与多个超阈值的圈复杂度函数。

**背景约束**：不改变公开 API 与既有行为；只做可测试的局部拆分与明确的安全边界拒绝；复杂度门槛取 lizard 默认 15 更严格的口径 CCN≤10。

**调研参考**：`lizard` 在 agent conda env 中可用；对 `common/fabric/neoforge` 62 个 main Java 文件、510 个函数统计，修复前 CCN>15 有 4 个、CCN>10 有 12 个（最高 `MIMEUtil.mimeFromExtension` 66，switch 查表被计入 CCN）。无项目自带 checkstyle/PMD 配置。

**候选方案**
1. 只记录复杂度不修：改动最小，但 4 个函数超过默认 15、12 个超过 10，作为发版门禁不合格。
2. 全部拆分到函数级 CCN≤10，并同时修复审计发现的边界问题。

**选择**：方案 2。`MIMEUtil` 改为不可变 Map 查表；`MCEFArchiveExtractor`/`MCEFInstallManifest`/`MCEFSha256`/`MCEFHttpFetcher`/`MCEFHttpRangeDownload`/`MCEFFrameQueue`/`MCEFDownloader`/`MCEFBrowser` 拆分辅助方法；同时补归档字节上限、Windows 保留设备名拒绝、HTTP 协议/重定向白名单、manifest 快路径 file.count 上限、ModScheme provider RuntimeException 404、cursor listener 判空。

**验证方式**：`lizard` 复测 510 个 main 函数 max CCN=10、max NLOC=47、CCN>10 为 0；`:common:test` 实跑 164 项 0 失败/0 错误/0 跳过（日志 `mcef-audit-fix-test.log`）；新增/扩展测试覆盖保留设备名、归档字节上限、file/redirect 协议拒绝、provider 运行时异常与空 listener。

**风险与回滚**：行为等价拆分依赖现有 164 项测试与公共 ABI 合同；未修复项（manifest 非签名、`validateFast` mtime/size 信任、FCLHostBridge 生产不校验哈希、默认个性化 mirror 域名、游戏内运行未验证）已记录在 `docs/REFACTOR_PLAN.md` §7.2。可独立回退 `3b7361b`/`af3fb61`。

## 2026-12-16 1.20.1 发版构建与 Gradle 版本

**待定问题**：`:neoforge:build` 在 Gradle 8.14.2 下插件下载成功后仍无法应用（`net.neoforged.gradle` 6.0.21 依赖的 artifactural 3.0.17 反射访问 Gradle 内部 `versionParser`，8.14 已移除），如何获得可复现的 Forge/Fabric 产物。

**背景约束**：上游提交 `fdbcb09` 将 wrapper 从 Gradle 8.2 升到 8.14.2，但 1.20.1 分支 neoforge 模块仍使用 `net.neoforged.gradle:6.0.+`（解析到 6.0.21）。不改变 Minecraft/Forge 依赖与插件配置。

**调研参考**：`maven.neoforged.net` 上 `net.neoforged:NeoGradle` 最新 6.0.x 为 6.0.21（2024-01 发布），其依赖 artifactural 3.0.17 通过反射读取 `DefaultMavenLocalArtifactRepository.versionParser`；Gradle 8.2 下插件可应用，8.14.2 下报 `Could not find 'versionParser'`。

**候选方案**
1. 保持 wrapper 8.14.2，临时用外部 Gradle 8.2 构建 neoforge：不改仓库，但 `./gradlew :neoforge:build` 仍不可用，其他人难以复现。
2. 将 wrapper 固定为 8.2：`./gradlew` 全流程可复现，已实测 `:common:test`、`:neoforge:build`、`:fabric:build` 在 8.2 下全部通过。
3. 升级 NeoGradle 到兼容 8.14 的版本：需改插件/配置，7.x 不保证 1.20.1 Forge 支持，风险高。

**选择**：方案 2，`gradle/wrapper/gradle-wrapper.properties` 的 distributionUrl 回到 `gradle-8.2-bin.zip`；构建时通过本机 HTTP 代理 `127.0.0.1:10808` 下载插件与依赖。

**选择理由**：与仓库原有已验证的 Gradle 版本一致，不改动 Forge 插件配置，所有模块实跑通过。

**未选原因**
- 候选 1：仓库默认 `gradlew` 仍无法构建 neoforge，后续维护者会再次踩坑。
- 候选 3：跨大版本插件迁移影响 Forge 1.20.1 的 reobf/运行配置，超出本次发版范围。

**验证方式**：`.\gradlew.bat --version` 显示 Gradle 8.2；`.\gradlew.bat clean :common:test :neoforge:build :fabric:build --no-daemon` 成功（日志 `C:\Users\Administrator\AppData\Local\Temp\opencode\mcef-release-build.log`）；产物 manifest/`mods.toml`/`fabric.mod.json` 版本均为 `2.1.6-custom.2`。

**风险与回滚**：Gradle 8.2 低于上游 wrapper 的 8.14.2，未来若引入需要 8.3+ 的插件需重新评估；回滚只需恢复 `gradle-wrapper.properties` 单文件。`~/.gradle/gradle.properties` 的代理配置仅用于本次构建，不随仓库提交。
