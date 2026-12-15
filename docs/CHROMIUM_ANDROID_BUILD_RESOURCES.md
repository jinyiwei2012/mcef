# Chromium Android/CEF 源码构建资源与降门槛调研

> 调研范围：Chromium Android 客户端，以及用户指定的固定版 `maceip/cefpack` CEF/Chromium 源码构建路线；目标 ABI 为 `arm64-v8a`。原始调研部分做资料核对，后续本机小型桥接构建结果单独标明；不把第三方项目的单次估算写成 Chromium、Android 或 CEF 官方保证。
>
> 工作区：`C:\Users\Administrator\Desktop\mcef 重构\mcef-upstream`。此前调研快照约有 15.4 GB RAM、C 盘约 68.6 GB 可用空间；当时未发现 `ANDROID_HOME`、NDK、CMake、Ninja、`adb`。这些是历史测量，不能当成当前磁盘余量。以下 Chromium 结论按该快照整理。
>
> 后续先使用已安装的 Visual C++ Build Tools／MSVC 19.51.36257 与 JDK 17.0.20.1，完成小型宿主 C/JNI 的 Windows 验证：54 项合同检查和 11 项脚本回归通过。再按 FCL 固定版本获取官方 Windows NDK `27.0.12077973`，目录大小／SHA-1 校验通过，保存在 AgentVault，未改全局 PATH；原归档为 781,482,169 字节，解压文件合计 2,361,008,804 字节。
>
> 先用这套 NDK 将生产桥接单 C 源编译为 12,112 字节的 Android ARM64 共享库，ELF／16 KiB／三个 JNI 导出检查通过，校验器回归 13 项通过。随后又复用 VS 自带 CMake 4.3.1／Ninja 1.13.2，以项目固定 ByteHook 1.0.10 的真实 AAR 配置原生产 CMake，仅构建完整 `fcl` 目标：得到 84,112 字节 libfcl，三份实际源码、11 个 JNI 相关函数和全局 fcl 符号已核；新检查器回归 9 项通过。这个目标用并行度 2 在本机成功构建，未测峰值 RAM，不可推算 Chromium 全量内存需求。
>
> libfcl 自身三个 LOAD 为 16 KiB 对齐；ByteHook 的 Prefab 与 jni ARM64 两份库仍是 4 KiB，因此不宣称完整闭包／APK 的 16 KiB 兼容。未执行 Android `.so`，未构建 APK、其余原生目标或 Chromium。普通 NDK／CMake 目标可在 Windows 交叉编译，不代表下述 Chromium Android 官方整套构建路线可在 Windows 运行。协议、命令和证据边界见 [FCL 宿主合同](../../.fcl-android-mcef-work/docs/MCEF_ANDROID_HOST_CONTRACT.md)。

## 结论摘要

1. **当前 Windows 主机不能直接执行 Chromium Android 官方构建路线。** Chromium 官方 Android 指南要求运行 Linux 的 x86-64 主机，并明确写明 Windows/macOS 构建 Android client“不支持且不能工作”。同一指南给出的资源基线是至少 8 GB RAM、强烈建议超过 16 GB RAM、至少 100 GB 可用磁盘。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
2. **该次快照的资源低于稳妥的磁盘余量。** 当时 68.6 GB 可用空间低于 Chromium 官方的 100 GB 基线；15.4 GB RAM 高于官方最低 8 GB，但略低于“超过 16 GB”的推荐线。按同一标称单位粗算，至少还差约 31.4 GB 磁盘，且 RAM 余量不足以把它当成推荐配置。官方数字是 Chromium Android 客户端的通用基线，不是 Android CEF 全量构建的精确峰值。
3. **`arm64-v8a` 的 Chromium GN 目标是 `target_os = "android"`、`target_cpu = "arm64"`。** Android NDK 将该 ABI 定义为 AArch64；ABI 名称和 GN CPU 名称不同，不能把 `arm64-v8a` 直接写成 `target_cpu`（值应为 `arm64`）。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[Android NDK ABIs](https://developer.android.com/ndk/guides/abis)。
4. **`cefpack` 的 150 GB 磁盘/32 GB 内存是该仓库在固定版本中的自估，不是官方保证。** 固定提交 `d83bfca2de46a38252f85254e90c5f1a68696135` 的 README 写“roughly 150 GB of free disk、32 GB memory”，但同一固定提交的 `docs/the-port.md` 明确记载其构建只到 GN 配置，尚未进入编译；因此它适合做保守的第三方计划值，不适合宣称为 Chromium/CEF Android 的实测硬门槛。来源：[cefpack README（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/README.md)、[cefpack the-port（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-port.md)。
5. **降低并行度主要降低峰值 RAM 和 CPU 压力，不会删除 Chromium 源码、依赖、生成文件或最终产物。** Chromium 官方 Siso 文档提供 `--local_jobs=N`；`N=1` 或 `N=2` 可以作为低内存实验起点，但官方没有承诺某个固定 N 一定不 OOM。来源：[Chromium Siso Tips](https://chromium.googlesource.com/chromium/src/+/main/docs/siso_tips.md)。
6. **最可靠的低资源组合是 Linux x86-64 + 单 ABI + Release/低符号 + 显式本地并行上限 + 明确输出目录清理。** 这只能降低风险和部分中间产物，不能据此把当时 Windows、68.6 GB 可用磁盘的快照视为满足官方基线的构建机。

## 1. 资源数字的适用范围

| 来源与目标 | 磁盘/内存数字 | 能否作为本目标的硬门槛 | 说明 |
| --- | --- | --- | --- |
| Chromium 官方 Android client | 至少 8 GB RAM；强烈建议 >16 GB；至少 100 GB 可用磁盘 | **可作为 Chromium Android client 的官方基线** | 不是 CEF Android 全量构建的精确总量；主机须为 Linux x86-64。来源：[Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md) |
| Chromium 官方 Linux 通用构建 | 至少 8 GB RAM；强烈建议 >16 GB；SSD 上 8 GB RAM 建议 >=32 GB swap、16 GB RAM 建议 >=16 GB swap；至少 100 GB 磁盘；HDD 可分配约 50–80 GB 做 build | **只能作为通用 Chromium 参考** | 不是 Android CEF 专属数字。来源：[Linux build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md) |
| CEF 官方 Linux Debug quick start | 至少 16 GB RAM，推荐 32 GB+；Debug 构建 120 GB 可用磁盘 | **不能当作 Android CEF 官方要求** | 该页的流程和平台范围是 CEF 的 Linux 源码构建；官方 CEF 构建页面列出的常规平台为 Windows/macOS/Linux，未给出 Android CEF 构建流程。来源：[CEF Master Build Quick Start](https://chromiumembedded.github.io/cef/master_build_quick_start)、[CEF Branches And Building](https://chromiumembedded.github.io/cef/branches_and_building) |
| `maceip/cefpack` 固定提交 | README 自称约 150 GB 磁盘、32 GB 内存、构建需数小时 | **只能作为第三方保守估算** | 固定提交为 `d83bfca2de46a38252f85254e90c5f1a68696135`；其 `the-port.md` 报告没有编译完成，故不是端到端实测保证。来源：[README](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/README.md)、[the-build.md](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-build.md)、[the-port.md](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-port.md) |
| AOSP 完整 Android OS | 400 GB 磁盘，其中 250 GB checkout + 150 GB build；至少 64 GB RAM | **不适用** | 这是完整 AOSP 系统源码构建，不是 Chromium Android client 或 CEF Android。不要把它套成本目标要求。来源：[AOSP hardware requirements](https://source.android.com/docs/setup/start/requirements) |

### 对当前主机的判断

- **平台不满足**：当前是 Windows；Chromium Android 官方页面明确不支持在 Windows/macOS 上构建 Android client。来源：[Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
- **磁盘不满足官方基线**：68.6 GB < 100 GB；这还没有为工具链、临时文件、失败重试、打包和安全余量预留空间。即使采用浅历史，也没有官方依据能保证 68.6 GB 足够。来源：[Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[Linux build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md)。
- **内存只能算最低线附近**：15.4 GB 高于 Android 文档的 8 GB 最低值，但低于“超过 16 GB”的推荐值；CEF Linux Debug 文档还推荐 32 GB+，而 `cefpack` 版本的第三方计划值为 32 GB。来源：[Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[CEF quick start](https://chromiumembedded.github.io/cef/master_build_quick_start)、[cefpack README（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/README.md)。
- **工具链不完整**：Chromium Android 需要 `depot_tools`、GN/Siso/Ninja 及 Android 依赖；Android NDK/CMake 页面说明 NDK、CMake 是 Android native 工具链组件，且应固定 NDK 版本以保证可复现。当前 `ANDROID_HOME`、NDK、CMake、Ninja、`adb` 缺失，不能进行构建或设备验收。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[Install and configure NDK and CMake](https://developer.android.com/studio/projects/install-ndk)、[Android NDK CMake](https://developer.android.com/ndk/guides/cmake)。

## 2. 目标、工具链与构建范围

### 2.1 `arm64-v8a` 映射

Chromium Android 官方配置示例使用：

```gn
target_os = "android"
target_cpu = "arm64"
```

官方映射表把设备 ABI `arm64-v8a` 映射到 GN `arm64`。Android NDK 进一步定义 `arm64-v8a` 为 AArch64、Armv8.0 ABI，并规定 Android native ELF 库在 APK 中按 `/lib/<abi>/lib<name>.so` 放置。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[Android NDK ABIs](https://developer.android.com/ndk/guides/abis)。

### 2.2 缺失工具的影响

- `ANDROID_HOME`/SDK：需要 Android SDK 平台与工具；官方 `sdkmanager` 支持安装指定版本的 NDK、CMake、platform-tools，脚本场景应选择固定版本。来源：[sdkmanager](https://developer.android.com/tools/sdkmanager)。
- NDK：需要与构建版本匹配的 Android NDK。NDK 的 CMake 文档建议使用 NDK 自带的 `android.toolchain.cmake`，并通过 `ANDROID_ABI=` 等参数指定 ABI。来源：[Android NDK CMake](https://developer.android.com/ndk/guides/cmake)。
- GN/Siso/Ninja：Chromium 当前 Android 文档以 GN 生成构建文件、Siso/Ninja 执行构建；`autoninja` 是官方推荐入口。Ninja 的 `-jN` 是直接限制并行任务数的通用机制，但使用 Siso 时应优先使用其 `--local_jobs`。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[Siso Tips](https://chromium.googlesource.com/chromium/src/+/main/docs/siso_tips.md)、[Ninja manual](https://ninja-build.org/manual.html)。
- `adb`：不是源码编译的必要条件，但安装、启动、logcat 和实机验收需要它。Chromium 官方 Android 文档使用 SDK 内的 `adb devices` 和 APK 安装/启动命令。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
- CMake：Chromium 主构建编排是 GN + Siso/Ninja，不应误以为安装 CMake 就能替代 Chromium 构建链；但 Android native 工程、宿主桥接或后续 APK 集成可能需要 CMake。是否必需应由实际宿主工程决定。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[Android NDK CMake](https://developer.android.com/ndk/guides/cmake)。

## 3. 哪些优化安全、能省什么

下表的“安全”指**不改变源码语义、只使用官方构建接口或固定项目已有的配置**；仍需在目标构建完成后做 ABI、资源和运行时验证。

| 做法 | 资源影响 | 磁盘是否下降 | 安全边界与来源 |
| --- | --- | --- | --- |
| 只构建 `arm64-v8a`：`target_os="android"`、`target_cpu="arm64"` | 避免其它 ABI 的编译/打包；降低构建范围 | **会减少多 ABI 产物和 APK 大小**，但不等于按比例减少 Chromium checkout | 官方 Android 构建映射与 NDK ABI 规则；只适用于目标设备确实为 ARM64。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[NDK ABIs](https://developer.android.com/ndk/guides/abis) |
| 初次 checkout 使用 `fetch --no-history` | 减少 Git 历史获取时间和部分对象 | **可能减少 `.git` 占用**，不删除工作树、依赖和构建输出 | 官方只说可节省大量时间，没有承诺固定 GB 数；必须保留所需依赖和 hooks。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md) |
| 使用共享 `--git-cache` | 加速多个 checkout | **不是净省盘**：官方说明共享 mirror 约 30 GB；它把对象集中到缓存，仍需为 checkout/out 留空间 | 适合多 checkout 或专用构建机，不适合 C 盘已经不足的单 checkout。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md) |
| `is_debug=false` | Release 配置通常降低调试构建开销 | 通常会减少调试相关产物，但不能据此推导总盘需求 | Chromium 官方 GN 配置；Release 与 Debug 的功能、调试能力不同，必须用目标产物验收。来源：[GN build configuration](https://www.chromium.org/developers/gn-build-configuration/)、[Linux linker OOM guidance](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md#linker-crashes) |
| `symbol_level=0`；不调试 Blink/V8 时再设 `blink_symbol_level=0`、`v8_symbol_level=0` | **主要降低链接阶段 RAM、链接时间和调试信息处理量** | 调试信息较少通常也会减少对象/二进制体积，但不会删除源代码、依赖或所有生成文件 | 官方说明 level 0 几乎无法调试；属于发布/快速迭代取舍，不是 OOM 保证。来源：[Android Faster Builds](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md#faster-builds)、[GN build configuration](https://www.chromium.org/developers/gn-build-configuration/) |
| 显式限制本地并行：Siso `--local_jobs=1/2`；直接 Ninja 时用 `-j1/-j2` | **降低峰值 RAM/CPU，延长墙钟时间** | **不减少源码、依赖或已有 out 目录** | Siso 文档定义 `--local_jobs`；Ninja 手册定义 `-jN`。`2`只是保守起点，不是官方保证。来源：[Siso Tips](https://chromium.googlesource.com/chromium/src/+/main/docs/siso_tips.md)、[Ninja manual](https://ninja-build.org/manual.html) |
| `is_component_build=true` 仅用于开发诊断 | 可减少单次大链接压力 | 可能增加共享库数量和运行时复杂度，未必省盘 | Chromium 官方明确警告只适合开发，可能更慢或功能异常；不应作为发布构建的默认低资源方案。来源：[Linux build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md#linker-crashes)、[GN build configuration](https://www.chromium.org/developers/gn-build-configuration/) |
| 关闭或延后非必要静态分析 | 减少检查步骤的 CPU/RAM/时间 | 通常不改变 Chromium checkout；可能少一些分析中间产物 | Android 文档允许 `android_static_analysis="off"`；cefpack 固定 manifest 也采用该值，但它是该项目的构建选择，关闭后需补做独立检查。来源：[Chromium Android Faster Builds](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md#faster-builds)、[cefpack manifest（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/manifest/cef-android.toml) |
| `treat_warnings_as_errors=false` | 减少因警告中止的概率，不是资源优化 | 基本不减少构建盘占用 | 官方 Android Faster Builds 参数；不能替代修复错误，也不能降低链接峰值。来源：[Chromium Android Faster Builds](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md#faster-builds) |

### 3.1 只降低 RAM、基本不降低磁盘的做法

以下做法应明确归类为**内存/并行度优化**，不能拿来证明 68.6 GB 磁盘足够：

- Siso `--local_jobs=N`、Ninja `-jN`：减少同时运行的编译/链接动作，源码、依赖和输出仍然存在。来源：[Siso Tips](https://chromium.googlesource.com/chromium/src/+/main/docs/siso_tips.md)、[Ninja manual](https://ninja-build.org/manual.html)。
- 限制链接器 worker：固定版 cefpack 的构建代码通过 `CHROMIUM_LLD_WORKERS` 传入由其自身逻辑计算的上限；这是 cefpack 的实现细节，不是 Chromium 官方通用开关，适合只作为该固定项目的实验参数。来源：[cefpack build.rs（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/src/build.rs)、[cefpack plan.rs（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/src/plan.rs)。
- 关闭静态分析或将其异步化：主要改变检查阶段的时间/资源，不会让 Chromium checkout 消失。来源：[Chromium Android Faster Builds](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md#faster-builds)。
- 远程执行：可将编译动作的 CPU/RAM 转移到远端，但本地仍可能需要源码 checkout、GN 状态、缓存和输出；还需要可用 REAPI/RBE 后端。来源：[Chromium Linux remote execution](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md#use-remote-execution)、[Chromium Siso Tips](https://chromium.googlesource.com/chromium/src/+/main/docs/siso_tips.md)。

### 3.2 能降低部分磁盘但不能改变构建性质的做法

- `--no-history`：减少 Git 历史对象，不等于只下载一个小型 Chromium 源码包；Chromium 依赖和构建输出仍是主要空间来源。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
- 单 ABI：减少其它架构的对象、库和 APK 内容；如果构建图本来就只配置一个 Android ABI，则节省有限。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[NDK ABIs](https://developer.android.com/ndk/guides/abis)。
- Release/低符号：减少调试信息和部分输出，但不应据此把官方 100 GB 基线按某个比例下调。来源：[GN build configuration](https://www.chromium.org/developers/gn-build-configuration/)、[Chromium Linux](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md)。
- 将 checkout、out、SDK/NDK、Git cache 和临时目录放到不同卷：只改变空间分配位置，不减少总需求。Chromium 官方允许可用磁盘不在同一驱动器，并建议为 build 单独分配空间；来源：[Linux build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md)。

## 4. Linux、Docker、远端构建与设备验收

### 必须使用 Linux/远端的部分

- **完整 Chromium Android client 源码构建**：官方要求 Linux x86-64；Windows/macOS 直接构建不支持。应使用实体 Linux、Linux 虚拟机、或由 Linux 主机承载的 Docker。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
- **Docker**：Chromium Linux 官方说明编译“应可”在 Docker 中进行，但提示容器有额外问题；Android 文档将 Docker 流程指向 Linux 文档并提醒仍需安装 Android dependencies。Docker 不会自动减少宿主磁盘或 cgroup 的 RAM 限制，bind mount 的卷必须满足同一资源基线。来源：[Chromium Linux Docker](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md#docker)、[Chromium Android Docker](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md#Building-with-Docker)。
- **远程执行/RBE**：需要 REAPI 兼容后端、配置和凭据；其主要作用是把编译动作放到远端，不是把本地 checkout 和所有产物空间变成零。来源：[Chromium Linux remote execution](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md#use-remote-execution)、[Siso Tips](https://chromium.googlesource.com/chromium/src/+/main/docs/siso_tips.md)。
- **cefpack 的 Limrun 路线**：固定提交自带 `limrun-build.sh`，把构建放进外部 sandbox，并涉及账户 credit/API key。它是第三方项目的远端方案，不是 Chromium/CEF 官方服务；使用前还需确认源码、凭据、许可证和产物传输边界。来源：[cefpack limrun script（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/scripts/limrun-build.sh)、[cefpack the-build（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-build.md)。

### 不应混淆的主机与目标

Android NDK 的 `aarch64-linux-android` 是**目标编译 triple**，不表示需要在 ARM64 Android 设备上原生编译 Chromium。NDK 官方说明 Linux host tag 为 `linux-x86_64`，并给出 `clang++ --target=aarch64-linux-android21` 示例。来源：[NDK other build systems](https://developer.android.com/ndk/guides/other_build_systems)。

### `adb` 缺失的边界

没有 `adb` 可以做部分源码配置/编译，但不能完成官方文档中的设备安装、启动、logcat 和目标 ABI 实机验证。最终交付前仍需 Android 设备或等价模拟器，以及明确的 APK/native library 装载证据。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[NDK ABIs](https://developer.android.com/ndk/guides/abis)。

## 5. 清理规则、保留物与风险

### 5.1 相对安全的清理边界

1. **只清理明确的 out 目录**：GN 官方提供 `gn clean <out_dir>`，含义是清理该输出目录；GN 还提供 `clean_stale`。先确认输出目录是目标构建的绝对路径、没有活跃构建，再执行。来源：[GN Reference](https://gn.googlesource.com/gn/+/main/docs/reference.md#clean)。
2. **使用 Ninja 的目标清理**：`ninja -C <out_dir> -t clean` 清理已构建文件，默认保留 generator 生成文件；`-g` 会连 generator outputs 一并清理；`cleandead` 只清理不再出现在当前 build file 的旧产物。来源：[Ninja manual](https://ninja-build.org/manual.html)。
3. **成功打包和审计后再处理中间物**：保留已审计的 `arm64-v8a` bundle、资源、许可证、版本/提交记录和校验值；确认可重建或接受全量重编译代价后，才考虑删除 out、staging 或临时打包目录。固定版 cefpack 的流程明确将 `audit` 作为 bundle verdict，并把资源、库、headers 和 provenance 一起打包。来源：[cefpack README（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/README.md)、[cefpack the-build（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-build.md)。
4. **删除已校验的临时下载压缩包**：NDK/SDK 压缩包可在校验、解压、工具链版本检查完成且不需要离线重装后删除；这只省安装缓存，不省已安装的 NDK/SDK。固定版 cefpack 的安装脚本就是校验/解压后删除临时压缩包，但这是该脚本行为，不是 Android 官方清理保证。来源：[cefpack install-toolchain.sh（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/scripts/install-toolchain.sh)。
5. **将缓存移出 C 盘而不是随意删除**：Git cache、SDK/NDK、depot_tools 和 out 可放到专用构建盘；总空间需求不会因此下降。Chromium 官方允许 build space 与其它可用空间不在同一驱动器。来源：[Linux build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/linux/build_instructions.md)。

### 5.2 不应作为“清理”的操作

- 不要对 Chromium/CEF checkout 运行未经核对的 `git clean -fdx`、通配符删除或删除 `third_party`；依赖、hooks、生成的工具和补丁状态可能被破坏，之后会触发重新同步或完全重建。Chromium 官方流程要求 `gclient sync` 和 hooks 维护依赖，固定版 cefpack 也明确把 checkout、patch、GN 配置和输出分成阶段。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[cefpack the-build（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-build.md)。
- 不要把共享 Git cache 当成可随意删除的临时目录；删除会影响其它 checkout，并可能迫使重新下载约 30 GB 级别的对象。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
- 不要在构建进程仍运行时清理 out 或缓存；这可能造成 Ninja/Siso 状态与实际文件不一致，产生难以诊断的增量构建错误。GN/Ninja 的清理命令应针对明确的输出目录使用。来源：[GN Reference](https://gn.googlesource.com/gn/+/main/docs/reference.md#clean)、[Ninja manual](https://ninja-build.org/manual.html)。
- 不要用清理中间产物来掩盖资源不足：如果 checkout + toolchain + out + 临时文件无法同时放入空间，清理只会把失败推迟到下一阶段或下一次重编译。

## 6. 固定版 cefpack 的可复用信息与局限

用户指定的固定参考为提交 `d83bfca2de46a38252f85254e90c5f1a68696135`，对应 tag `v0.2.1`。以下是可以引用的**项目实现事实**，不是 Chromium/CEF 官方承诺：

**CEF Android 有独立于资源的构建阻断。** 该固定提交的 `docs/the-port.md` 记载：强制开启 CEF 所需的 `toolkit_views` 后，GN 配置进入桌面 Chrome UI 分支，并在 `//chrome/browser/ui/BUILD.gn` 因 Android 分支没有定义 `sources` 而失败；关闭 Views 又无法构建 CEF 所需浏览器层。报告明确称编译阶段尚未到达。因此，即使提供更多 RAM/磁盘或降低并行度，也不能解决这个配置/平台兼容性问题；需要改变目标（例如 Chromium Android Content + 自维护兼容层）或实际移植缺失的 UI/Views/Aura 支持，并重新通过 GN、编译与运行时门禁。来源：[cefpack the-port.md（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-port.md)。这是固定 tag 的实验报告，不是对所有未来 CEF/Chromium 版本的普遍结论。

- manifest 固定 `target.os = "android"`、`target.cpu = "arm64"`、`target.abi = "arm64-v8a"`、`min_sdk = 29`，并固定 NDK `27.2.12479018`/`r27c`。来源：[cef-android.toml](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/manifest/cef-android.toml)。
- manifest 使用 `include_tests=false`、`is_debug=false`、`symbol_level=0`、`android_static_analysis="off"` 等参数；这些是该项目为其目标构建选择的参数，不代表任意 Chromium/CEF Android 目标都能安全照搬。来源：[cef-android.toml](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/manifest/cef-android.toml)。
- `build.rs` 在执行 GN 后使用 `-j{jobs}`，并通过 `CHROMIUM_LLD_WORKERS` 限制链接读取 worker；`plan.rs` 的 jobs 计算是该项目按 cgroup 内存的自定义启发式。它们说明“低并行/低 linker worker”是可实现的工程策略，但不是上游 Chromium 对所有目标的固定规则。来源：[build.rs](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/src/build.rs)、[plan.rs](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/src/plan.rs)。
- `docs/the-build.md` 记录该项目采用浅历史、`--no-hooks`、分阶段安装工具链，并将源码 checkout 与工具链安装错开以控制 cgroup 内存；这些是项目自身的流程经验，不能改写 Chromium 官方的 100 GB/8 GB/>16 GB 基线。来源：[the-build.md](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-build.md)、[build-android.sh](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/scripts/build-android.sh)。
- `docs/the-port.md` 的报告停在 Chromium/CEF GN 配置阶段，明确写“compilation not reached”；这正是不能把 150 GB/32 GB当成已完成全量构建实测保证的原因。来源：[the-port.md](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-port.md)。
- CEF 官方 GitHub issue #1991 仍是公开的 Android support enhancement，正文说明 Android 支持需要显著 Java 代码且依赖其它工作；这支持“CEF 官方没有成熟 Android 构建交付物”的谨慎判断，但不证明第三方移植绝对不可能。来源：[CEF issue #1991](https://github.com/chromiumembedded/cef/issues/1991)。

## 7. 建议的资源门禁顺序（只读计划，不在本次执行）

1. **先换构建环境**：Linux x86-64 或有足够资源的远端 Linux；不要在当前 Windows 主机上尝试 Chromium Android 官方构建。来源：[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
2. **单独准备磁盘**：按 Chromium 官方至少 100 GB 可用空间做下限，CEF/cefpack 路线按 120–150 GB 作为更保守的规划值，并额外预留失败重试和缓存；120–150 GB 是不同来源的参考区间，不是统一官方数字。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[CEF quick start](https://chromiumembedded.github.io/cef/master_build_quick_start)、[cefpack README（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/README.md)。
3. **固定工具链**：固定 NDK、SDK platform、depot_tools/Siso/Ninja、Chromium/CEF commit；使用 `target_cpu="arm64"` 对应 `arm64-v8a`。来源：[Chromium Android](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)、[NDK CMake](https://developer.android.com/ndk/guides/cmake)、[cefpack manifest（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/crates/cefpack/manifest/cef-android.toml)。
4. **先做低资源配置**：Release、`symbol_level=0`（需要调试时退到 1）、单 ABI、关闭非必要静态分析、Siso `--local_jobs=1/2`；观察实际峰值、失败阶段和 out 目录大小，再决定是否增并行。来源：[Chromium Android Faster Builds](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md#faster-builds)、[Siso Tips](https://chromium.googlesource.com/chromium/src/+/main/docs/siso_tips.md)。
5. **构建后做证据门禁**：检查 APK/native 库是否位于 `arm64-v8a` 路径、ELF machine/依赖、资源与许可证；再用 `adb` 在目标 Android 设备启动和验收。来源：[NDK ABIs](https://developer.android.com/ndk/guides/abis)、[Chromium Android build instructions](https://chromium.googlesource.com/chromium/src/+/main/docs/android_build_instructions.md)。
6. **只在产物可复现或已归档后清理**：按第 5 节规则清理明确 out 目录和临时压缩包；保留提交、GN args、工具链版本、校验值和最终 bundle。来源：[GN Reference](https://gn.googlesource.com/gn/+/main/docs/reference.md#clean)、[Ninja manual](https://ninja-build.org/manual.html)、[cefpack the-build（固定提交）](https://github.com/maceip/cefpack/blob/d83bfca2de46a38252f85254e90c5f1a68696135/docs/the-build.md)。

## 8. 本次未执行事项

原始资料调研阶段没有执行构建、安装、工具链下载、`adb` 操作、清理、源码删除或代码修改；后续先使用现有 MSVC／JDK 完成 Windows C/JNI 合同验证，再按固定版本校验获取 NDK 并生成小型 Android ARM64 桥接 `.so`；随后又用原 CMake 目标编译链接了完整 libfcl；未构建 APK、其他原生目标或 Chromium，也未执行 Android `.so`。没有确认任何 Android CEF 全量构建的固定峰值，也没有确认 `--local_jobs=2` 在本目标上的不 OOM 保证。上述数字和参数应在具备 Linux 构建机后，用固定提交、固定 GN args 和磁盘/RAM 监控重新实测。
