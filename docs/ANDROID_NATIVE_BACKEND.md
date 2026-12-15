# Android 原生浏览器后端路线

> 本文记录 FCL + Forge 1.20.1 + Android 15 ARM64/MobileGlues 的适配边界。当前仓库的 Android 行为仍是**识别后快速失败**，不是运行支持声明。

## 已完成的安全阶段

FCL 启动的 JVM 会报告：

```text
os.name=Linux
os.version=Android-15
os.arch=arm64
```

`MCEFPlatform` 会先识别 `os.version` 中的 Android，再选择 `ANDROID_ARM64`，不会把它当成桌面 `LINUX_ARM64`。在 Android 原生后端尚未具备前：

- 库路径配置在创建目录或启动下载线程前拒绝 Android；
- 下载器在解析目录、锁和网络源之前拒绝 Android；
- CEF 初始化在调用桌面 JCEF 前拒绝 Android；
- 路径配置失败会标记现有 `MCEFLifecycle` 为失败并记录错误，不启动下载线程；是否在所有入口显示初始化错误页仍需单独验证；
- 桌面 Linux、Windows、macOS 的平台选择保持不变。

这样修复的是 FCL 日志中已确认的错误加载链，不是 Android 浏览器适配本身。

## 未修改的桌面兼容合同

电脑端实现使用 JCEF OSR：CEF 产生 BGRA 帧，MCEF 上传到 Minecraft OpenGL 纹理，游戏输入再转成 CEF 事件。WebDisplays 2.0.2 的实际字节码进一步约束了 Android 后端：

- `WDClientBrowser` 必须仍是 `MCEFBrowser` 的子类；
- 世界屏幕和 MinePad 直接取得 `MCEFRenderer.getTextureID()`，作为 Minecraft 的纹理绘制；
- 键盘调用 `sendKeyPress`、`sendKeyRelease`、`sendKeyTyped`；
- 鼠标调用 `sendMouseMove`、`sendMousePress`、`sendMouseRelease`、`sendMouseWheel`；
- 还使用光标、焦点、`resize`、`executeJavaScript`、`CefMessageRouter`、`mod://`/WebDisplays scheme handler 等 JCEF 能力。

因此，Android `View` 覆盖层或偶发 `Bitmap` 截图不能满足未修改 WebDisplays 的游戏内屏幕合同。

## FCL 1.3.2.7 宿主源码核验

只读源码固定在 `.slim/clonedeps/repos/FCL-Team__FoldCraftLauncher/`，tag 对应 commit `f426cb92ce713d030e7be98dec3b960e49b066bc`：

- 游戏启动路径由 `LauncherHelper` 调用 `FCLGameLauncher.launch()`，将返回的 `FCLBridge` 交给 `JVMActivity` 并启动 Activity；`JVMActivity` 持有游戏 `TextureView`。
- `JVMActivity.onSurfaceTextureAvailable()` 设置 SurfaceTexture 尺寸，执行 `FCLBridge.execute(new Surface(surfaceTexture), callback)`，再通过 `CallbackBridge.setupBridgeWindow()` 把 Surface 交给原生 EGL/GLFW 桥；尺寸变化、暂停/恢复、焦点和输入也由该宿主路径管理。
- `FCLBridge` 在 Android 侧装载 `fcl`/`pojavexec_awt`，而 Minecraft 代码运行在嵌入 OpenJDK 线程中；这意味着 Android UI/Activity API 与模组 JVM 间还需跨运行时桥接，不能假定模组线程直接持有 Android View。
- Manifest 中的 `ProcessService` 位于 `:jvm` 进程，源码用于 API installer；游戏启动链本身经 `LauncherHelper` → `JVMActivity`，不能把它误当作已有的 Chromium renderer/GPU 服务。
- 目前 FCL 桥只开放 Surface 窗口和标准键鼠/窗口事件，没有浏览器输出纹理或共享 EGL texture 的公开接口。FCL 的游戏 Surface 是 GLFW 的呈现目标，不代表 MCEF 可直接在同一 GL context 绑定额外纹理。

**影响**：把 Android native 浏览器 `.so`、Java embedding、resources 和任何子进程 service 集成进 FCL APK 是一项跨仓库改动；仅发 MCEF Forge JAR 无法新增 APK Manifest service 或将 native engine 放进 FCL 安装包。达到原版 MCEF/WebDisplays 1:1 行为，需要 FCL 宿主配合或一个由宿主显式加载的同等插件/桥接包。

## 生命周期元数据桥（Android ARM64 编译已验证，双 VM 未验证）

FCL 独立工作树已增加 `MCEFHostState` / `MCEFHostBridge` 与 C11 native 快照实现，并接入 GAME Activity 的创建、暂停、恢复和销毁。MCEF 侧新增显式 [FCLHostBridge 客户端](../common/src/main/java/com/cinemamod/mcef/android/FCLHostBridge.java)，未在启动流程自动调用。

- 原生快照为 `[协议版本, 能力位, 窗口代次, 窗口状态]`；全零表示未发布，当前发布器固定返回版本 1、能力 1（生命周期元数据）。
- browser bit=2、BGRA frames bit=4 均未打开。读到生命周期信息不等于浏览器引擎存在，也不等于 Surface/GL context 就绪。
- 窗口代次递增，销毁保留代次并置 NONE；旧窗口不能暂停、恢复或销毁新窗口。mod JVM 只获得自己 VM 中新建的数值数组，不跨 VM 保存 Java 对象或 JNIEnv，不附加线程。
- Java 宿主合同检查 PASS；两侧 `javac -h` 三个 native 声明与 C 源码导出相符；MCEF 最近一次完整公共测试 87 项通过，其中 13 项检查新协议。没有使用 Android framework stub 来假装编译 Activity。
- [原生验证脚本](../../.fcl-android-mcef-work/tools/verify_mcef_native.py) 现已用 MSVC 19.51.36257／JDK 17.0.20.1，直接编译生产 C 源为 Windows x64 DLL，并由真实单 JVM 调用两个 production Java 侧的三个 native 入口，输出 `MCEFNativeBridgeContract: PASS checks=54`。有限并发检查了 epoch／状态配对和精确终态，不是形式化竞态证明。
- [验证脚本回归](../../.fcl-android-mcef-work/tools/test_verify_mcef_native.py) 11 项通过；子进程选项过滤、工具链失败传播、独立 run 目录与完整 PASS 标记一起避免受环境干扰或误用旧产物。它们与 54 项 JNI 检查、87 项公共测试分属不同层级，不合并计数。
- 第二份 DLL 在独立类加载器中仍是全零，父映像保持发布状态；这只证明两个 Windows 独立映像不共享静态 POD。FCL 的 `FCL_ENVIRON` 共享对象不包含该静态快照，不能靠相同库路径或该对象地址推断两个运行时共享快照。
- [Android 目标校验器](../../.fcl-android-mcef-work/tools/verify_mcef_android.py) 已用 FCL 固定的 NDK `27.0.12077973`／API26 直接编译同一生产 C 源。实际 `libmcef_host_contract.so` 为 12,112 字节的 ELF64／小端／ET_DYN／AArch64；四个 PT_LOAD 对齐均为 16384，三个 JNI 入口均为已定义函数，依赖仅 `libc.so`、`libdl.so`。独立复核确认 Android IDENT 为 API26／r27／12077973，源码和产物摘要与报告一致；[校验器回归](../../.fcl-android-mcef-work/tools/test_verify_mcef_android.py) 13 项通过。
- [完整目标检查器](../../.fcl-android-mcef-work/tools/verify_fcl_android.py) 又用真实 ByteHook 1.0.10 AAR／Prefab 头与库，配置生产 CMake 并仅构建 `fcl`。实际 `libfcl.so` 为 84,112 字节，包含原加载器／`JNI_OnLoad` 与新增桥接共三份 C 源；三个 LOAD 均 16 KiB，11 个 JNI 相关函数及全局 `fcl` 符号保留，链接启用 `--no-undefined`。完整目标的 [9 项回归](../../.fcl-android-mcef-work/tools/test_verify_fcl_android.py) 通过，独立初审无阻断；输入和原生产实现保持一致。
- 所用 Prefab ByteHook 为 329,080 字节，AAR 中打包用 ARM64 库为 63,520 字节；两者都只有 4 KiB LOAD 对齐且不满足 16 KiB 同余条件。新 libfcl 的对齐不能外推为闭包或 APK 对齐通过，报告显式保持完整包验证为 false。
- [完整原生集合检查器](../../.fcl-android-mcef-work/tools/verify_fcl_native_set.py) 进一步在全新目录构建生产六个目标、23 份 C 编译单元，[正式报告](../../.fcl-android-mcef-work/FCLauncher/build/fcl-native-set-contract/run-97bea86945674f8baa403843473cb163/report.json) 为 PASS。六库全部 LOAD 16384，逐库 JNI 命名入口为 11／0／0／34／11／29；包含无 JNIEXPORT 的定义、JavaCritical 和九个宏回调，`linkerhook` 的实际 GLOBAL 标志及四个公开函数也已检查。14 节点／33 边的 DT_NEEDED 图连接本次六库、真实 ByteHook 与七个实际 NDK API26 stub；stub 只证明链接期 API 可用，未证明手机系统库或动态 dlopen／dlsym 路径。55 项输入摘要保持一致，[新工具回归](../../.fcl-android-mcef-work/tools/test_verify_fcl_native_set.py) 12 项，四个校验器的 Python 回归共 45 项通过（0.384 秒）。
- [真实 Android Java 构建记录](../../.fcl-android-mcef-work/docs/MCEF_ANDROID_BUILD.md) 补上了 Activity 所在应用与桥接所在库的真实 Android 编译：FCLauncher／FCL 两个 Fordebug javac 任务均 EXECUTED，75 个 actionable task 全部执行，5 分 55 秒构建成功，24 项记录输入摘要不变。四个实际 Gradle 输出类（HostState／HostBridge／FCLBridge／JVMActivity）均为 major61；SDK35／Build Tools35.0.0／CMake3.22.1 使用独立官方包，Gradle8.13 和原项目 pin 保留。中文 ROOT 的 AGP 路径门闩使用单次、报告可见的例外；这不是所有工具／APK 路径兼容的证明。此结果不是 APK 或 Android 运行证据。
- [首个 ARM64 调试 APK](../../.fcl-android-mcef-work/FCL/build/outputs/apk/fordebug/FCL-fordebug-1.3.2.7-arm64-v8a.apk) 已从原 assembleFordebug 实际生成（178,184,801 字节）；[静态报告](../../.fcl-android-mcef-work/FCLauncher/build/fcl-apk-contract/run-ddbab631ae0c49ebb4aaafa107a16b91/report.json) 为 PASS_STATIC_APK，非作者独立初审也已通过，另复核二进制 manifest／DEX／ELF 与声明输入及包内成员摘要。最终 manifest 为 debug appId／min26／target34／ARM64，签名 verify 通过；34 个 DEX 中有四个宿主类真实定义，30 个根库均 AArch64，实际宿主保留三个新增 MCEF JNI 入口。86 份启动资产匹配实际源／AAR，四版 JRE 和两版 LWJGL 的 ARM64 输入均在；152 项声明构建输入保持一致。本次只是本地调试产物，未安装或运行。
- 默认 APK 的宿主 fcl 和 ByteHook 均为 LOAD4096；根库最小对齐分布为 23×4096、6×16384、1×65536，不能挪用此前 standalone 六库的 16 KiB 结果。完整 native 依赖闭包、嵌套运行时库及设备页大小仍未验证，package／runtime16KiB 和 browser-support 标记保持 false。原生构建实际编了四 ABI（92 个 C 单元），应用输出才选择 ARM64；尚未修改 abiFilters 或声称测得内存节省。
- 首次完整构建实际暴露并修复了 `nsbypass` 的固定 PAGE_SIZE 使用：改为正的运行时 sysconf 页大小、实际页对齐、RX mprotect 错误返回，并删除无代码写入需求的旧未对齐 RWX 请求。没有恢复 4096 常量或关闭 flexible pages。既有无界 BL 扫描／分支解码和 Android 私有 linker 兼容性仍未验证；AWT 两库仍是上游已有的占位／fake 实现。
- 独立初审无实质问题，已对六库实际 ELF／符号／SONAME／依赖、六条真实链接命令和 55 项输入摘要另行核验；六个 Android IDENT 均确认为 API26／r27／12077973。工具的 IDENT 自动检查仍只识别文本，本次独立结构解码不等于未来自动门禁；命名 JNI inventory 也不是任意未来描述符／动态注册的完整扫描。所有 Android `.so` 都未执行；APK 安装／JVMActivity 实际运行、ART 与 OpenJDK 双 VM 的实际装载和共享状态、16 KiB 运行时、Surface／GL、浏览器和帧输出仍未验证。完整包的 16 KiB 标记继续为 false。

具体协议、接线和已知发布故障边界见 [FCL 宿主合同](../../.fcl-android-mcef-work/docs/MCEF_ANDROID_HOST_CONTRACT.md)。Android 仍保持 fail-fast；该切片不是浏览器或纹理桥。

## 原生后端必须提供的模块

### 1. Android Chromium/CEF 进程层

需要为 `arm64-v8a` 提供可重复构建且可被 Android linker 加载的原生库，并处理：

- 主进程初始化和 Android `Application`/Activity 生命周期；
- renderer、GPU、utility 等子进程的 Android 启动方式；
- APK/资源包内 `.pak`、ICU、locales 等资源的加载；
- Android linker namespace、16 KiB ELF 对齐和 `System.loadLibrary` 顺序；
- 不依赖桌面 `jcef_helper`、`libjawt`、X11 或桌面窗口。

### 2. JCEF 兼容层

不能直接复用当前 vendored JCEF 的桌面实现：它依赖 AWT、Swing、桌面 helper 和三桌面系统的 `System.load` 分支。Android 适配需要保持 WebDisplays 依赖到的最小 `org.cef`/`com.cinemamod.mcef` 合同，同时把实现接到 Android native/content 层。

兼容层至少需要覆盖：

- `CefApp`/`CefClient`/browser 生命周期；
- `CefBrowser`/`CefFrame` 导航与脚本执行；
- message router、scheme/resource handler、display/cursor handler；
- 键盘、触摸/鼠标、滚轮、焦点、IME；
- 连续帧输出和尺寸变化，而不是一次性截图。

### 3. Minecraft 纹理接缝

桌面 `MCEFRenderer` 目前公开整数纹理 ID，WebDisplays 直接绑定它。因此 Android 后端的首选接缝是：

1. Android/Chromium 在可控的 Android 图形上下文中输出连续帧；
2. 通过 EGL/GLES 共享纹理、`AHardwareBuffer`/外部纹理或明确的受控拷贝把帧送到 FCL 的 Minecraft GL 上下文；
3. 在 Minecraft render thread 上更新 `MCEFRenderer` 暴露的可绑定纹理；
4. 对 dirty rect、透明度、弹出菜单和上下翻转保持与桌面一致。

`PixelCopy`/Canvas 截图只能作为诊断或低保真 fallback，不能作为 WebDisplays 世界屏幕的最终渲染合同，除非实机性能与同步证据证明它满足目标帧率和交互。

### 候选原型：VirtualDisplay → SurfaceTexture → Minecraft 2D 纹理

Android 官方 `DisplayManager.createVirtualDisplay(...)` 把虚拟显示器内容画到调用者提供的 `Surface`；`SurfaceTexture` 可 attach 到当前 GLES context，但 `updateTexImage()` 必须在持有该 texture 的 context 线程执行，帧回调本身可能在任意线程：

- [DisplayManager.createVirtualDisplay](https://developer.android.com/reference/android/hardware/display/DisplayManager#createVirtualDisplay(java.lang.String,int,int,int,android.view.Surface,int))
- [SurfaceTexture.attachToGLContext / updateTexImage](https://developer.android.com/reference/android/graphics/SurfaceTexture)

可检验的原型步骤：

1. FCL Android host 为 Chromium `ContentView` 创建单独的 `Presentation`/虚拟显示，不盖住游戏 Activity 的 Minecraft `TextureView`。
2. 虚拟显示输出到由 FCL Android host 持有的 `SurfaceTexture`；ART↔embedded OpenJDK 的 JNI 桥只传稳定的 browser handle/事件，不跨 VM 直接传 Java 对象。
3. Minecraft render thread 持有当前 MobileGlues EGL/GLES context 时，借 FCL native bridge 让 ART 侧 `SurfaceTexture` attach/update 到专用 `GL_TEXTURE_EXTERNAL_OES`。
4. 在同一 Minecraft GL context 中用小型 shader 将 OES 纹理 blit 到 MCEF 原有 `GL_TEXTURE_2D`，保留 `MCEFRenderer.getTextureID()` 和 WebDisplays 现有渲染调用。

这是比 Bitmap 读回更符合“游戏内纹理”合同的候选，不是已证明可工作的方案。真实风险包括 FCL 的双 VM JNI re-entry、VirtualDisplay/Presentation 内 Chromium 子视图合成、MCEF 对 game render thread 的控制、MobileGlues OES 支持、external texture 的 frame fence/sync、每浏览器单独 display 的资源限制，以及 popup/alpha/dirty-rect 复制语义。必须先在目标手机验证单浏览器 POC；失败则重新评估 `AHardwareBuffer/EGLImage` 或 SurfaceControl 合成，不能假定 SurfaceTexture 可直接满足。

### 跨线程帧交接（已实现，待接入）

CEF 的 paint 缓冲只在回调期间有效，而 Android 上回调线程不能碰 Minecraft 的 GL context。为此新增了 `MCEFFrameQueue`（`common/src/main/java/com/cinemamod/mcef/MCEFFrameQueue.java`）：

- `offer(...)` 从传入缓冲索引 0 复制完整 BGRA 快照，不改变调用者的 position/limit/mark；不接收以 dirty rect 为起点的局部缓冲；
- 每个出队帧均要求**全帧刷新**：只保留当前 paint 的 dirty rect 会遗漏被丢弃中间帧中的变动；首帧、resize 和空 dirty rect 同样按完整快照处理；
- 队列中的**待处理帧数**（默认 2）和**待处理字节数**（默认 64 MiB）有上限。该上限不包括消费者已取出的帧、并发复制和等待 GC/Cleaner 的直接缓冲，**不是整个进程的原生内存硬上限**；当前每次接受帧仍会分配直接缓冲，尚无可复用缓冲池；
- 溢出丢弃最早入队的待处理帧。`droppedFrames` 统计溢出淘汰，`rejectedFrames` 统计合法但超单帧预算的拒绝；`close()` 清除引用、不计作溢出，不显式释放直接内存；
- 消费者在持有游戏 GL context 的线程上调用 `poll()` 并上传。队列保证入队提交顺序；多个生产者必须自行保证捕获时间顺序。

当前它**尚未接入** `MCEFBrowser.onPaint` 或 FCL 宿主，不能称为已实现 Android 图形桥。未来的消费者还需负责纹理尺寸变化、全帧上传、GL 状态复原、popup/alpha 和 context 丢失处理。`MCEFFrameQueueTest` 当前 22 项，包含 A/B/C 跨帧丢弃后的像素重建、首帧/resize、只读缓冲、溢出、关闭及并发线程回收。

### 4. 输入与生命周期

必须把 Android 触摸、实体键盘、软键盘/IME、焦点、DPI 和屏幕旋转映射到现有浏览器事件，并处理：

- Activity/Surface pause、resume、重建；
- Minecraft GL context 丢失或重新创建；
- browser close/reopen、CEF 子进程退出；
- CEF 消息泵线程与 Minecraft render thread 的顺序；
- shutdown 超时、重复 dispose、资源泄漏和后台线程回收。

## 分阶段门禁

1. **原生构建门禁**：固定 Chromium/CEF/content 源码提交、NDK、GN 参数和补丁；生成 `arm64-v8a` 产物；检查 ELF、依赖、资源和许可证。
2. **最小装载门禁**：在 Android 15 ARM64/FCL 或等价宿主中实际加载主库、启动 child process、读取资源并保持进程存活。
3. **帧输出门禁**：真实 Minecraft GL 上下文中连续显示网页帧，覆盖 resize、透明、dirty rect、popup。
4. **输入门禁**：键盘、触摸、鼠标、滚轮、IME、焦点、脚本和导航全部通过。
5. **兼容门禁**：不修改 WebDisplays 2.0.2，在世界屏幕和 MinePad 中显示并交互。
6. **生命周期门禁**：暂停/恢复、旋转或尺寸变化、关闭/重开和干净退出均通过。

在第 1、2 项没有证据前，不应添加 Android 下载归档或移除当前 fail-fast；在第 5、6 项没有真实设备证据前，不应把版本说明写成“支持 Android”。

## 当前构建和设备边界

早期检查未发现 Android SDK／NDK、CMake、Ninja 或 adb；后来复用现有 MSVC 完成 Windows JNI 验证。固定 NDK r27 已校验保存在 AgentVault，现有 VS 安装中的 CMake 4.3.1／Ninja 1.13.2 也已发现并复用，未改全局 PATH。除单桥接 C 外，原 CMake 的完整六个原生目标现已交叉编译／链接并通过静态产物检查。独立 SDK35／Build Tools35.0.0／CMake3.22.1 已校验准备，FCLauncher 与 FCL 的两个真实 Android Java 编译任务也已通过。首个 ARM64 调试 APK 已实际 assemble 并通过包内静态检查；APK 安装、目标设备与双运行时证据仍未补齐。默认包内包括宿主 fcl、ByteHook 在内的 23 个根库仍是 4 KiB 对齐，完整 16 KiB 兼容性不能宣告通过。

不要把第三方路线的 150 GB／32 GB 估算当成硬门槛：已记录的 Chromium Android 官方基线是 Linux x86-64、至少 8 GB RAM（强烈建议超过 16 GB）及至少 100 GB 可用磁盘。磁盘数字是历史快照，低并行和低符号可作为实验方向，但不保证本目标内存峰值。详见 [构建资源调研](CHROMIUM_ANDROID_BUILD_RESOURCES.md)。
