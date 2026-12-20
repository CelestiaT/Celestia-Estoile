# Celestia-Estoile 移植方案

设计基线为本地 DroidDeck 提交 `effe93d04`。独立应用和构建入口位于工作区根目录，保留 DroidDeck 目录供源码对照。实测结果见文末及 README。

**当前排期（2026-12-20）** [M5 本地安装和系统维护](DISTRIBUTION.md)、 [M4 统一 Linux 系统与软件包管理](M4-Plan.md)、[M3.5 双向文件共享](SHARING.md)、[M3.6 双向文字剪贴板](CLIPBOARD.md)、[M3.7 拼音预装](M4-Plan.md#m37-拼音预装)、[M3.8 全屏桌面](FULLSCREEN.md) 和 [M3.9 会话管理](SESSION.md) 已实施。仅维护 Plasma 6.8。正式版已移除独立测试终端，调试版保留测试入口。下文早期阶段记录供追溯，软件包管理以 M4 方案为准，安装分发以 M5 为准。

## 1. 产品范围

- 仅支持 Snapdragon 888（SM8350 / lahaina）与 Adreno 660、Android arm64-v8a、单屏横向使用。建议允许两个横屏方向。系统版本支持范围等目标机 ROM 确认后确定。
- 普通应用权限启动一个 Debian arm64 KDE Plasma 6.8 Wayland 会话。M4b 后已确认固定 Debian Sid 快照与受控 Plasma 6.8 包。独立 Debian 13 终端仅保留至 M5。以无需 root、无需 PRoot 为发布条件，包含首次安装、终端、APT、恢复与更新。
- 用户打开应用后直接进入桌面。首次启动显示安装进度，后续提供恢复桌面、退出会话、诊断与数据导出。Android 负责 Wi-Fi、蓝牙、设备配对与系统权限。
- 仅处理触屏、外接键鼠和手写笔。保留 Android 软键盘、中文输入、文本剪贴板、声音和用户授权的文件交换。
- 不分发 Steam、游戏商店、手柄、游戏模式、XR、串流、插帧、Wine、Proton、DXVK、VKD3D、FEX、Box64、x86 根文件系统及游戏配置。也不提供相关下载器。用户自行安装的软件不纳入首版兼容承诺。
- 首版以 APT 为软件分发入口，可保留 XWayland 供 X11 客户端使用。Flatpak、Snap、AppImage 集成及 Discover 后端暂缓。

## 2. 基线选择与架构

初始验证基线为 Debian 13 Trixie。官方提供 [plasma-desktop](https://packages.debian.org/trixie/plasma-desktop)、[kwin-wayland](https://packages.debian.org/trixie/kwin-wayland) 6.3.6 和 [glibc 2.41](https://packages.debian.org/trixie/libc6)。[Devuan 发布表](https://www.devuan.org/os/releases) 将 Debian 13 对应到 Devuan 6 Excalibur。会话不引导完整发行版，保留 Debian 软件包所需的 systemd 库，单独启动 D-Bus 和必要服务。只维护一个基础发行版。

建议分为四个交付单元。

| 单元 | 责任 | 上游入口 |
|---|---|---|
| Android 宿主 | 安装、前台会话、Surface 生命周期、横屏、输入和权限 | [SessionService](DroidDeck/app/src/main/java/com/droiddeck/launcher/session/SessionService.kt)、[SessionActivity](DroidDeck/app/src/main/java/com/droiddeck/launcher/SessionActivity.kt) 仅作行为参照 |
| ARM64 执行环境 | ELF 引导、路径与身份兼容、子进程、DNS、共享内存 | [ddexec](DroidDeck/app/src/main/cpp/ddexec/ddexec.c)、[NativeGuest](DroidDeck/app/src/main/java/com/droiddeck/launcher/runtime/NativeGuest.kt)、[hook](DroidDeck/tools/nativeguest/hook) |
| 显示与输入 | 外层 Wayland、Vulkan 呈现、输入法、触屏和键鼠 | [waylandcomp](DroidDeck/app/src/main/cpp/waylandcomp)、[PenStream](DroidDeck/app/src/main/java/com/droiddeck/launcher/input/PenStream.kt) |
| Debian 桌面 | rootfs 构建、Mesa/KWin 包、用户目录和会话服务 | [Ubuntu 构建参考](DroidDeck/tools/ubuntu)、[桌面脚本参考](DroidDeck/tools/linuxfs/desktop) |

宿主启动外层 wayland-0，应用私有运行目录映射到 /run 下的会话路径。KWin 连接 wayland-0 并提供 wayland-1，Plasma 与桌面程序连接内层。保留 [嵌套启动参数](DroidDeck/tools/linuxfs/desktop/kwin_wayland_wrapper) 的语义，按 Debian 实际二进制和参数调整。先验证外层单窗口，再嵌套 KWin，最后接入 Plasma。

## 3. 迁移方法

### 3.1 从最小宿主开始

1. 新建独立 Gradle、CMake 和 Debian 构建入口，使用新的 applicationId 和签名，保留引入文件的授权及修改记录。建立来源表记录路径、提交、补丁、许可证与构建命令。内部 DDNATV_*、JNI 名称和库名先按兼容要求保留，避免字符串长度和协议耦合。
2. 只引入执行器和最小环境生成逻辑。原 [会话预检](DroidDeck/app/src/main/java/com/droiddeck/launcher/session/SessionService.kt#L617) 在原生选择前仍要求 PRoot，原 [BwrapSpawner](DroidDeck/app/src/main/java/com/droiddeck/launcher/runtime/BwrapSpawner.kt) 也有回退。新宿主对所有入口统一使用原生启动，失败保留日志和可恢复状态。
3. 用 Android NDK 构建宿主 ELF 启动器和显示库，用 Debian arm64 glibc 工具链构建 guest hook。检查 ELF 架构、NEEDED、GLIBC 符号版本及递归加载。复用 [早期 glibc 兼容逻辑](DroidDeck/app/src/main/java/com/droiddeck/launcher/runtime/ElfSeccompPatch.kt) 前先验证 Debian 二进制匹配与幂等性。
4. 重写桌面启动脚本。原 [droiddeck-desktop](DroidDeck/tools/linuxfs/desktop/droiddeck-desktop) 含游戏入口、图标、手柄服务和桌面环境配置。只移植会话必需项。检查 [合成器构建](DroidDeck/app/src/main/cpp/waylandcomp/CMakeLists.txt) 的插帧、XR、HUD 和 JNI 依赖，逐步收缩到显示和输入。
5. 建立离线验收。使用本地已验证镜像，断网冷启动、打开终端、启动子进程。检查 APK、依赖清单、rootfs、运行进程及下载请求，确认无 PRoot 二进制、预检和游戏组件依赖。

### 3.2 Debian 镜像与数据

- 在构建机用 mmdebstrap 或 debootstrap 生成 trixie/arm64 基础镜像，验证仓库签名，记录快照、包版本、补丁和哈希。开发期提供最小诊断镜像和完整桌面镜像，两者共用配方。手机端只安装完成配置的产物。
- 桌面包从 plasma-desktop、plasma-workspace、kwin-wayland、Qt Wayland、D-Bus、Dolphin、Ghostty、KWrite、Firefox ESR、Breeze、中文字体和音频组件开始，显式检查依赖。避免整套桌面任务包自动拉入显示管理器及硬件管理服务。
- 默认以普通用户身份启动 Plasma，维护命令使用兼容层模拟 root。先审计上游 deck、/root 和 NSS 假设，再迁到独立用户目录。两种身份共用 Android 应用 UID，无法隔离不可信应用。
- 用户目录和系统文件分开保存。安装时校验签名清单、容量、归档路径和链接，暂存后切换。区分 APK 更新、系统重建和用户 APT 变更。重建前导出用户资料与手动安装包清单，明确提示系统层自定义内容的保留范围。
- 将自编译 Mesa/KWin 制作为有版本的 Debian 包。升级前验证 libc、动态链接器、图形库及 KWin 匹配，保留可启动恢复环境。对一次真实升级和一次中途失败进行回归，避免永久冻结安全更新。

### 3.3 Adreno 660 图形

[Debian arm64 驱动文件表](https://packages.debian.org/trixie/arm64/mesa-vulkan-drivers/filelist) 包含 freedreno ICD。能否访问目标 ROM 的 KGSL、导出缓冲区和完成呈现仍需真机验证。

- 在应用 UID 下验证 /dev/kgsl-3d0、Vulkan 实例与物理设备、同步和内存共享。区分宿主 Android Vulkan 与 Debian glibc 侧 Turnip，分别记录驱动和渲染器。
- 首选客体 Turnip/KGSL + Zink。优先验证 Debian 包，如不具备 KGSL 后端，在构建机重编 Mesa。对照 [Mesa 补丁](DroidDeck/tools/ubuntu/patches/mesa) 与 [渲染节点映射](DroidDeck/app/src/main/java/com/droiddeck/launcher/runtime/LinuxRuntime.java#L401)，按真实缺口迁移。软件渲染仅用于定位故障。
- 对照 [KWin 补丁](DroidDeck/tools/ubuntu/patches/kwin) 分别验证嵌套缩放、显式渲染节点、滚轮事件及 DMA-BUF 格式反馈。按 6.3.6 源码移植并逐项回归，避免假设 Ubuntu 补丁可直接应用。
- 首轮用 1280×720 固定尺寸调试，再按屏幕宽高比与安全区计算横屏逻辑尺寸。用 60 Hz 作为初测目标，记录持续负载 30 分钟的帧时间分布、温度、内存与功耗，之后确定默认分辨率和缩放。

### 3.4 输入与会话

| 输入 | 首版验收 | 风险 |
|---|---|---|
| 触摸 | 直接点按、拖动、长按右键、双指滚动、软键盘及中文候选 | 原生 wl_touch 和鼠标模拟按场景互斥，避免双击及重复滚动 |
| 键鼠 | USB/蓝牙热插拔、左右键、滚轮、组合键、键盘布局、焦点恢复 | Android 保留键另列，断开和切后台时释放按键 |
| 手写笔 | 悬停、笔尖点击和拖动、侧键、笔接近时防误触 | 取决于硬件和 Android 事件，普通电容笔可能仅上报触摸 |
| 绘图笔能力 | 单独验证压感、倾角、橡皮擦和历史采样 | 若为硬需求，在图形原型阶段先验证，不等桌面完成 |

[现有接口](DroidDeck/app/src/main/java/com/droiddeck/launcher/input/PenStream.kt#L13) 仅传 flags、x、y，[合成器](DroidDeck/app/src/main/cpp/waylandcomp/src/compositor.c#L4821) 将笔映射为指针。若需要绘图，先做 Android 事件采样，再验证 [tablet-v2](https://wayland.app/protocols/tablet-v2) 从外层到嵌套 KWin 的转发。若 KWin 后端无法转发，评估在其嵌套输入后端增加桥接。以 Krita 实际收到连续压感为验收条件。

所有输入使用同一套屏幕到桌面坐标变换。测试横屏翻转、留黑边、缩放、软键盘弹出和 Surface 重建。后台保留会话应受 Android 生命周期约束，系统杀进程后支持安全重启。退出时按顺序关闭桌面、辅助服务和合成器。

## 4. 里程碑与验收门槛

| 阶段 | 交付与通过条件 |
|---|---|
| M0 目标机基线 | 记录机型、ROM、API、内核、页大小、内存、屏幕、GPU、笔事件。确认真实目标机可用，明确压感是否首版必需 |
| M1 免 PRoot 终端 | 在应用 UID 下，从无 PRoot 的安装环境启动 true、env -i、bash、脚本和子进程。验证 DNS、TLS、APT 安装与卸载、普通用户和模拟 root |
| M2 图形原型 | 依次验证软件渲染窗口、Turnip 枚举、Vulkan 绘制与呈现、Zink、嵌套 KWin。记录实际渲染器和恢复结果，排除 llvmpipe 意外回退 |
| M3 已验证基线 | 6.8.4 桌面、应用、触控、数位笔、键鼠和 Vulkan 通过阶段验证，详见 [渲染记录](RENDERING.md) |
| M4 统一系统与 APT | 完整 dpkg、桌面内安装与卸载、核心包保护、统一 HOME、升级与回退。详见 [M4 验收表](M4-Plan.md) |
| M3 后续桌面闭环 | 直接进入 Plasma，打开 Dolphin、Ghostty、KWrite 和 Firefox ESR，中文输入、复制粘贴、文件保存、音频输出、注销和再启动通过 |
| M3 后续交互和稳定性 | 三类输入实测，建议连续 10 次冷启动、20 次切后台恢复、30 分钟持续操作，记录失败日志和资源曲线 |
| M5 可分发版本 | 新装、离线复启、升级失败恢复、用户目录保留、授权文件交换、依赖清单、许可证与对应源码完整 |

M0 至 M2 为已完成的早期验证。如果原生 glibc 启动、KGSL 呈现或必需的笔能力未通过，先定位对应层，再决定后续桌面投入。所有阈值均为建议验收值，未代表现有性能。

## 5. 从 M1 进入 M2 的实施顺序

2026-12-18，首个基线提交为 `46cc5b5`。M1 保持诊断镜像和持久系统分离，在 Debian 官方 trixie-slim ARM64 镜像上验证 PTY、普通用户目录、APT 和重启恢复。两个身份使用同一 Android UID。平台使用 DBY2-W00 实机，M-Pencil 3 诊断页试写已由用户确认。

| 顺序 | 验证内容 | 通过标准 |
|---|---|---|
| M1 回归 | 从诊断版更新、打开两个终端、更新索引、安装和移除 hello | PTY 可交互、签名校验正常、跨会话文件保留、dpkg 审计通过 |
| M2a | 单独测试 Debian Vulkan loader、Turnip 与 KGSL | 枚举出 Adreno 660、创建队列并验证离屏绘制的像素结果 |
| M2b | 移植外层 Wayland 服务并接入 Android Surface | wl_shm 客户端可显示，重建 Surface 后键鼠和触摸坐标准确 |
| M2c | 图形缓冲区共享、Zink 和 KWin 嵌套输出 | 实际呈现 GPU 渲染内容，检查渲染器、缩放、同步与资源释放 |
| M2d | 数位笔事件传递与校准 | 比较 Android 原始样本和嵌套客户端的连续压力及倾角，记录丢样情况 |

下一轮先保持 M1 终端可用，M2a 与 M2b 分别验证后再合并。完整 Plasma 安装和服务编排留在 M3。

## 6. M2a 真机结论与 M2b 入口

2026-12-18 在 DBY2-W00 上完成 M2a。Debian 原版 Freedreno 在本次配置中未枚举到 GPU。选择 Linux DD-Turnip 0.3.4 作为后续测试基线，已验证图形队列提交、实际 KGSL 文件描述符、离屏渲染、回读和线性 DMA-BUF 导出。详见 [M2a 记录](README.md#030-dev)。

## 7. M2b 真机结论与 M2c 入口

2026-12-18，DBY2-W00 已完成单窗口 wl_shm 上屏、等比缩放、输入和 Surface 重建验证。见 [M2b 记录](README.md#040-dev)。当前服务端只实现测试所需的 Wayland v1 接口子集，使用 CPU 拷贝。尚未接入通用桌面客户端、完整键盘映射或 tablet-v2。

M2c 先将 M2a 的线性 DMA-BUF 导出和 M2b 的跨进程显示结合，核对格式、行距、偏移量、同步与释放。先验证 Android 导入能力和像素正确性，再扩展 linux-dmabuf 协议并验证 Zink 与嵌套 KWin。保留 wl_shm 作为对照。压力和倾角的端到端校准留在 M2d。

## 8. M2c-1 与 M2c-2 兼容路径

DBY2-W00 已验证 Turnip 导出线性 RGBA8、SCM_RIGHTS 传递、Android 端等待发送进程退出后映射读取，以及按两端各自行距复制到 HardwareBuffer 后显示、回读。测试只发送一次，生产者先完成 Vulkan 外部队列所有权释放并等待 fence。连续帧仍需限制在途缓冲区数量并等待消费者释放。

Android EGL 未报告 EGL_EXT_image_dma_buf_import。Android Vulkan 报告 VK_KHR_external_memory_fd 与 VK_ANDROID_external_memory_android_hardware_buffer，未报告 VK_EXT_external_memory_dma_buf。不能根据 FD 扩展推断支持直接导入 DMA-BUF。后续保持同步行拷贝作为兼容路径，独立验证 Android 分配的缓冲区能否供 Debian Turnip 导入，检查实际布局、格式和同步，再决定连续呈现方式。外层 Wayland 仍使用 wl_shm，后续需接入 linux-dmabuf 协议并验证 KWin 要求的接口。

## 9. M2c-2 反向分配与 M2c-3 入口

DBY2-W00 的 Android gralloc 分配 RGBA8 HardwareBuffer。当前诊断使用 CPU_WRITE_OFTEN、GPU_SAMPLED_IMAGE 和 GPU_COLOR_OUTPUT。native handle 的第一个文件描述符只作为这台设备的候选数据平面，不能假定其他布局或 ROM 也适用。Android 先写入已知图案，Debian 逐像素核对并检查分配长度、行距、偏移和可导入内存类型后才执行 Vulkan 导入。绘制期间不需要 CPU 搬运成品帧。诊断仍包含初始化和回读开销。

下一步 M2c-3 要区分两种分配方向。普通 Wayland 客户端通过 linux-dmabuf 提交自己分配的缓冲区。先收窄到已验证的单平面线性格式，检查尺寸、修饰符、同步和释放，保留行拷贝及 wl_shm 路径。Android 反向分配则要求生产者能够使用指定的外部缓冲区。需另外验证缓冲池、消费者完成信号和 KWin 输出端的接入方式。当前三帧串行回读只能验证单块内存的复用，不能代替持续合成与显示端释放测试。

## 10. M2c-3 单窗口连续呈现与 M2c-4 入口

Android 外层服务在本地 wayland-0 提供 zwp_linux_dmabuf_v1 版本 3，受控客户端使用 DRM_FORMAT_ABGR8888、显式 LINEAR、单平面和当前窗口尺寸。当前测试无透明合成。服务端检查描述符、偏移、行距、长度与格式，支持异步 create 和 create_immed。客户端按三块缓冲区轮换，等待 Vulkan fence 后提交，分别等待帧回调和 wl_buffer.release。测试同时覆盖条件不满足时的普通文件拒绝。

兼容路径对 Debian 分配的线性 DMA-BUF 做 CPU 同步读取。反向分配路径在协议之外增加 Android 端缓冲池握手。服务端按设备号及 inode 匹配池中对象，使用 EGLImage 在 GLES 中采样，glFinish 后才允许重写。该握手仅在配套客户端中实现。普通 Wayland 客户端不能自动共享这个缓冲池。目标机的特殊布局、阻塞等待及应用后台行为均需在集成 KWin 时复查。

M2c-4 先验证 Debian Zink 在 Turnip 上创建真实 OpenGL 上下文并核实渲染器与像素。随后测试 Mesa Wayland WSI 的格式选择与同步需求。检查客户端需要的 wl_output、wl_surface 版本、格式和 EGL 扩展，再按实测补充。当前波纹动画由 Vulkan 客户端手动提交，不作为 Mesa WSI 或 KWin 已经运行的证据。

## 11. M2c-4 Zink 与 M2c-5 入口

在 DBY2-W00 上验证了 Debian 13 的 GLVND、Mesa EGL 和 Zink 通过 Linux Turnip 使用 Adreno 660。离屏上下文和标准 Wayland EGL 窗口均报告 OpenGL 4.6 Core，已经核对三帧 GLSL 输出与 KGSL 设备。测试入口与数据见 [0.8.0-dev 记录](README.md#080-dev)。

首次测试中 eglSwapBuffers 持续成功，默认帧缓冲已有图案，但 wl_shm 接收端全黑。检查 Mesa 25.0.7 的 egl/main/eglapi.c、egl/drivers/dri2/platform_wayland.c 与 gallium/drivers/zink/zink_screen.c 后，将无 DRM 初始化适配限定在窗口进程内的 libEGL_mesa。配合 LIBGL_KOPPER_DRI2，Mesa 窗口现在借助 Vulkan WSI 提交线性 DMA-BUF。外层不透明单窗口允许 ABGR、XBGR、ARGB、XRGB 四种 8888 排列，检查对齐、行距和内存范围。专用 HardwareBuffer 池仍限于 ABGR8888。窗口探针使用 CPU 复制显示，尚未将通用 Mesa 客户端接到专用缓冲池。

M2c-5 先准备隔离的 Debian KWin Wayland 运行依赖和会话 D-Bus。用嵌套模式启动单输出，记录协议绑定与渲染器，按实测补齐 wl_output、输入、缓冲区格式和版本差距。首个验收目标是内层客户端通过 KWin 显示且收到输入，确认外层 Surface 重建时的行为。当前没有验证 KWin、Plasma、XWayland 或完整桌面性能。

## 12. M2c-5 嵌套 KWin 与 M2d 入口

2026-12-18，DBY2-W00 已运行 Debian 13 ARM64 的 KWin 6.3.6，单输出为 1280 × 800。参考 DroidDeck 的 droiddeck-desktop 与 kwin_wayland_wrapper，沿用外层 wayland-0、内层 wayland-1 和 QPainter 基线。Android 工作线程直接管理私有 D-Bus、KWin 和内层客户端，沿用 libddexec 与 NativeGuest，未引入 root、PRoot、XWayland 或游戏组件。运行文件与 M1 持久系统分开，详见 [0.9.0-dev 记录](README.md#090-dev)。

- D-Bus 使用 EXTERNAL。Android ProcessBuilder 直接启动的进程可能重排环境变量，NativeGuest 现在在对端环境的前 4096 字节内按完整变量检查 DDNATV_USER=app。保留内核提供的应用 UID，解决同一用户的认证失败。
- 外层支持 wl_compositor v4、一个输出表面和一个光标表面。外层指针显示由 Android 负责。内层全屏客户端改用双缓冲，解决 KWin 持有当前缓冲区时只能看到首帧的问题。截图和事件日志分别验证显示与输入。
- 当前 KWin 嵌套后端需要 linux-dmabuf v4 的反馈和可用的图形设备，外层仅实现 v3。M2c-4 已验证的 Zink 路径仍独立保留。后续需评估 KGSL 下的导入、同步和呈现反馈，不能仅提高协议版本号。M3 仍需处理窗口装饰、光标主题、Compose 数据、应用菜单、会话服务和持久安装。

M2d 将参考 Celestia-Slate 的设备适配，先记录 Android 历史样本、压力、倾角、方向与时间戳，再对照内层 tablet-v2 客户端。Debian KWin 6.3.6 的 src/backends/wayland/wayland_backend.cpp 中 WaylandInputDevice::isTabletTool() 固定返回 false，需要验证嵌套后端的转发能力并评估补丁。当前手写笔走指针兼容路径。保留手指和鼠标基线，实物键鼠待测。

## 13. M2d 数位笔输入

2026-12-18，0.10.0-dev 继续使用免 root、免 PRoot 的 Debian 13 和嵌套 KWin。KWin 的 Wayland 宿主后端没有接收 tablet-v2 的实现，现由独立的 ARM64 输入模块给 KWin 注册平板与笔，KWin 自行决定焦点并向内层客户端分发标准 tablet-v2 事件。未申请访问 /dev/input，未创建系统级虚拟设备。

- Android 读取 MotionEvent 当前与历史样本，按横屏视口换算坐标，沿用 Celestia-Slate 的 X = tilt × cos(orientation)、Y = −tilt × sin(orientation)。压力限制在 0～1，KWin 转为 0～65535。当前 Qt 路径将倾角量化至整数度。
- 应用通过独立线程写入 KWin 子进程专属标准输入，Qt 事件循环接收。仅 kwin_wayland 加载 libestoile-pen.so。compositor/pen/inputdevice.h 摘自 Debian KWin 6.3.6 的 core/inputdevice.h 和 effect/globals.h。此模块使用 KWin 私有 C++ ABI，升级 KWin 或 Qt 前要重新核对声明与符号并复测。
- 内层准星按 tablet-v2 帧显示压力和倾角。KWin 抬笔事件不发送坐标，适配器先传递最终位置。tests/pen.py 按顺序检查接触与抬笔位置样本的数量、时间戳、坐标、压力和倾角，不把额外的进出感应区事件算作丢样。
- 0.9.0-dev 用户确认流畅，指出圆环锯齿。0.10.0-dev 加入边缘覆盖率混合，帧率见 README。M3 继续面向 Plasma 6 Wayland。实际绘画应用的压感验收需在引入 Krita 后进行。

本轮 M-Pencil 实笔测试两端分别录到 4021 和 4007 条接触及抬笔位置样本。内层还记录了额外协议事件，先耗尽记录额度。共同前缀 4007 条全部匹配，时间跨度 11.4 秒。末端截断，保留全程丢样率与倾角物理方向校准为待测项。下一步 M3 先建立最小 Plasma 会话及持久用户目录，再逐步验证桌面应用与输入。

## 14. M2d 横屏倾角校准

用户在 0.10.0-dev 实测笔杆向右时蓝点向下，笔杆向下时蓝点向右。两轴互换且符号保持。0.10.1-dev 在 Android 采样端统一改为 X = −tilt × sin(orientation)、Y = tilt × cos(orientation)，右为 +X，下为 +Y。启动页诊断和传给 KWin 的历史及当前样本共享同一转换，压力与笔尖位置保持原映射。回放按右、下、左、上循环两次，读取内层 tablet-v2 的有符号倾角。用户已用 M-Pencil 确认修正后的方向正确。

## 15. M3 Plasma 6 桌面实施计划

### 起点与目标

以 `55d3cbf`（0.10.1-dev）作为可回退基线。DBY2-W00 的 M-Pencil 横屏倾角方向已由用户复验。保留两种准星测试及原有终端用于定位回归。实物键鼠、长时间笔迹丢样率、Krita 应用内压感和 KWin GPU 合成仍待验证。前三者可在具备条件后补测，均不影响先验证桌面启动。

M3 的首个可见成果是 1280 × 800 横屏桌面，包含壁纸、底部面板、应用启动器、任务管理器和时钟，能用触摸或笔打开、切换和关闭窗口。最终验收还包括普通用户持久会话、应用、中文输入、剪贴板、文件保存、音频、注销与重启。始终限定 Debian 13 ARM64、Snapdragon 888 / Adreno 660、Android 应用权限和 NativeGuest。保留用户自行配置 APT 软件的能力。首轮仅运行原生 Wayland 客户端。

### 已核对的差距

- 本地已验证的 trixie arm64 索引中，`plasma-workspace 6.3.6-2` 直接依赖 36 个 qml6 模块。`plasma-desktop 6.3.6-1`、对应的两个 data 包、`qt6-wayland`、`plasma-integration`、Breeze 与 `kio6` 是首批核对对象。以 Debian 依赖解析结果为准，避免误选 KF5 的 kio。不要按包名手工裁掉硬依赖。系统服务的安装、启动和可用性分别记录。
- [现有打包脚本](tools/kwin.py) 从三个 ELF 入口追踪动态库。实查当前 kwin.zip，Qt 平台插件、QML 模块、D-Bus 激活文件与 Plasma 资源四类目录均为空。现有 APK 约 170 MiB，完整桌面另做带版本和校验信息的本地镜像，首轮通过 ADB 导入调试应用私有目录，避免每次改宿主都重装大镜像。
- [KWinSession](app/src/main/java/org/celestia/estoile/KWinSession.kt) 只把准星客户端指向 wayland-1。[会话总线](desktop/session.conf) 没有服务激活目录。必须分别处理宿主输出、内层环境、子进程继承和按需启动，并验证由应用菜单启动的进程。
- 参考 [DroidDeck 会话脚本](DroidDeck/tools/linuxfs/desktop/droiddeck-desktop) 的 XDG 环境、布局初始化和会话收尾，沿用 [KWin 包装脚本](DroidDeck/tools/linuxfs/desktop/kwin_wayland_wrapper) 的双 socket 语义。暂由 Android 直接管理唯一的 KWin，避免再次调用会拉起合成器的整套启动入口。保留已验证的笔输入管道，仅 KWin 加载适配模块。排除上游游戏布局、商店与相关服务。

### 分步交付与验收

| 步骤 | 实施内容 | 通过标准 |
|---|---|---|
| M3a 镜像与 Qt 客户端 | 生成签名索引对应的依赖、版本、SHA256、许可及容量清单。先试用已配置的 Debian 基础层，在构建机验证 ARM64 包配置方法。提供独立桌面测试入口与最小 Qt Quick 窗口 | 冷启动不依赖联网。Qt Wayland 插件、QML Controls、字体和图标可用。点击按钮可改变窗口内容，截图与日志一致。原终端和 KWin 准星回归通过 |
| M3b 桌面首屏 | 先启动会话 D-Bus、外层 wayland-0、KWin，再检查 wayland-1 和 org.kde.KWin。更新 D-Bus 激活环境，准备服务索引，按需启动 kded6、kactivitymanagerd 等，最后启动 plasmashell | 同一总线有 KWin 和 Plasma Shell。桌面、面板和时钟可见，启动器能打开 Qt 测试窗口，窗口可关闭。切后台再恢复仍可操作 |
| M3c 应用与持久化 | 补齐窗口装饰、光标、应用菜单、KIO、Dolphin、Ghostty、KWrite、Firefox ESR 和中文字体。测试面板布局只在首次启动生成。确认终端与桌面的软件包和用户目录策略后再合并入口 | 从菜单启动四款程序，任务栏切换、移动和缩放正常。KWrite 保存中文文件，Dolphin 和 Ghostty 可见。注销重开后文件、布局和设置保留。普通终端与 APT 维护入口仍可用 |
| M3d 三类输入与系统交互 | 补齐键盘映射、修饰键、滚轮、长按、双指滚动、Android IME 文本提交和焦点管理。接入双向文本剪贴板与应用私有音频输出桥 | 中文候选上屏、退格与组合键、跨端复制粘贴、音频播放与后台暂停通过。回归笔压和倾角并用 Krita 做专项验证。暂缺实体键鼠时分别记录注入结果和待测项 |
| M3e 入口与退出 | 默认进入桌面，保留诊断和恢复入口。按应用、Shell、会话服务、KWin、外层服务和总线顺序退出。验证异常中断后的恢复 | 有未保存内容时可取消注销。正常退出无残留进程或 socket。应用重开、系统回收后重启及离线启动均成功，用户文件保留。满足第 4 节 M3 验收后进入 M4 |

### M3a 首轮工作清单

1. 构建和安装前复核可用空间，分别估算下载、解包、暂存和回退所需容量。准备时通过 run-as 核对平板应用私有分区约余 32 GiB，开发机约余 47 GiB。开发机有工作区 QEMU，尚未发现 mmdebstrap 或 debootstrap。先验证现有 trixie-slim 与 dpkg 配置路线，记录必须在构建机执行的维护脚本。QEMU 仅供构建机使用。
2. 对照现有 Debian 基础层、graphics 锁文件与 desktop 锁文件检查重复库和 Qt 私有 ABI。保持 KWin 6.3.6 与笔模块配套，检查 Qt 插件路径、qmldir、字体缓存与 D-Bus 服务文件。输出包清单、未解析依赖和磁盘占用，保留来源。完整系统要求 dpkg 数据库与实际文件一致，并检查 `dpkg --audit` 和 `apt-get check`。
3. 系统镜像在应用私有持久目录分版本暂存，校验后切换，运行时 socket 与日志分离。试验阶段使用独立测试 HOME，不修改 files/trixie、files/home/celestia 或 cache/kwroot。迁移前记录用户安装包和配置，提供备份与回退，禁止用桌面镜像直接覆盖现有 APT 系统。
4. 普通用户的桌面进程统一继承 `WAYLAND_DISPLAY=wayland-1`、`QT_QPA_PLATFORM=wayland`、相同的 XDG_RUNTIME_DIR 和私有会话总线。仅 KWin 消费外层 wayland-0。检查由 D-Bus、KIO 与菜单派生的进程能否继续通过 libddexec 和 NativeGuest 执行。按就绪事件和超时推进，记录首个失败组件和退出码。
5. 首屏继续用 QPainter 与 Qt Quick 软件后端。记录冷启动、首屏、菜单响应、拖动帧间隔和内存。保留 Turnip、Zink 和共享显存测试作对照。对照 DroidDeck 的 KWin 补丁单独验证 KGSL、DMA-BUF v4 反馈与同步，只有确认真实渲染器、稳定呈现和负载收益后才切换默认后端。

M3a 交付时先提供可复现构建命令、镜像清单、安装与回退说明、Qt 实机截图及回归结果。M3b 再请用户实际体验桌面布局、字号、触控目标大小和拖动手感。

## 16. M3a 真机结果与 M3b 入口

0.11.0-dev 在目标设备显示 Debian qml-qt6 加载的 Qt Quick Controls 中文窗口。测试使用独立的 files/m3 版本目录，复用基础层和 KWin 运行包，扩展由 32 个锁定包提供候选文件。平板保留开发期间两个版本及压缩包，共约 575 MiB。应用窗口使用 wayland-1、Qt Quick 软件渲染和 wl_shm，KWin 继续以 QPainter 输出到 wayland-0。构建、导入、截图、脚本和回退见 [README](README.md#m3a--qt-quick-天光)。

实机抓取 Wayland 事件发现，旧版外层 wl_seat v1 无法发送指针帧结束事件，内层 Qt 收到按键后可能延至下次点击才处理。外层已支持 wl_seat v5，按客户端绑定版本发送 wl_pointer.frame。干净构建、验签、宿主检查、Debian 启动、直接与嵌套 Wayland、91 条模拟笔样本比对、Qt 触摸与模拟鼠标切换、后台恢复、退出清理和重开均通过。实物键鼠仍待测。

宿主临时 Debian 基础层通过 dpkg --audit 和 apt-get check。tools/desktop-check.sh 用基础层内的 ARM64 APT 对签名索引进行离线模拟，未配置完整 Plasma 系统。此快照下首屏方案新增 710 个包，下载 333.9 MiB，包声明安装量 1301.5 MiB，尚未计入基础层、缓存、脚本生成文件和升级暂存。M3a 的运行文件扩展不应作为完整系统的 dpkg 数据库使用。

M3b 首先根据 build/plasma-packages.txt 在独立构建目录配置 ARM64 桌面，保留真实软件包状态。重点检查 systemd-sysv、D-Bus、udev、XWayland 与桌面维护脚本，区分包依赖与实际运行服务，避免在 Android 会话中启动系统 init 或重复启动 KWin。完成包配置后重新执行审计，检查 Qt/KWin 私有 ABI、D-Bus 服务激活和 KService 菜单缓存。随后验证 plasmashell、面板、应用菜单及从菜单启动天光。当前尚无 Plasma 首屏或 GPU 桌面性能结论。

## 17. M3b 真机桌面与待验收项

0.12.0-dev 在 DBY2-W00 的应用 UID 下原生运行 Debian 13 ARM64 的 Plasma 6.3.6。构建机缺少 ARM64 子进程执行支持，因此主机负责验证索引和准备包，平板的独立暂存目录负责运行维护脚本。基础层加 711 个包共 789 个，含安装包约占 1.5 GiB。首次配置时 NativeGuest 跳过 systemd-sysusers，手动补齐 messagebus 和 polkitd 后完成配置，dpkg --audit 无输出，apt-get check 通过。安装脚本已改为提前准备账户，尚未在空目录重跑整套安装。

Android 负责外层 wayland-0 和进程生命周期。会话私有 D-Bus 提供服务激活，KWin 创建 wayland-1。确认 KWin 响应后更新 KService 索引，启动活动管理器、kded6 和 plasmashell。缺失的 MIME 缓存在启动时补建。首次布局包含壁纸、底部面板、启动器、任务栏、时钟和显示桌面。用户配置和收藏保留在独立 HOME。未启动系统 init、系统总线、XWayland 或 PipeWire 服务。

干净构建及真机调试测试通过。检查同一总线上的四个服务，采集桌面、收藏、所有应用、天光夜景和白昼、返回桌面六张画面，检查退出后的套接字和进程。当前使用 QPainter 和 Qt Quick 软件后端，尚无 GPU 桌面性能结论。待解锁后验证 Android 实际显示、触摸目标、切后台恢复和重开。M3c 将继续验证 Dolphin、Ghostty、KWrite、Firefox ESR 之间的中文文件读写及布局持久化。

## 18. M3c 应用选择、显示和性能

用户确认 M3b 桌面和 Android 前后台恢复正常，主观流畅度低于 DroidDeck。保留既有低分辨率测试模式，独立 Plasma 默认改用 1920 × 1200。主界面提供五档持久设置，KWin 输出、外层合成、触摸和 M-Pencil 共用会话尺寸。平板物理横屏为 2800 × 1840，当前保留 16:10 内容区及 Android 控件。合成器开始使用 wl_surface.damage 和 damage_buffer 的变化范围，首帧、无有效区域时整帧转换。1920 × 1200 的像素数为原来的 2.25 倍，KWin QPainter 与 Qt Quick 软件渲染仍会影响拖动表现。下一步在相同分辨率下测量窗口拖动、帧间隔和输入延迟，再决定 Zink 与缓冲区共享的接入顺序。

本轮在现有 M3b 桌面中增量安装 Debian 13 ARM64 软件包。System Settings 与 KScreen 提供偏好设置，硬件相关模块受 Android 权限、系统总线和嵌套输出限制。Dolphin、KWrite 与 Firefox ESR 使用 Debian main。KWrite 依赖 Kate，保留两个入口，文本及常用源代码默认由 KWrite 打开。未加入 Konsole。复用 GuestNameService 响应桌面应用 DNS 请求。

Ghostty 1.4.0 使用独立的社区发行包，锁定下载摘要与 ELF 摘要。DBY2-W00 的 5.4 内核上，原版启动后很快报告子进程已结束。适配副本对 libxev 的 pidfd_open 调用改用零标志，保留进程退出轮询。只对已核对的 ARM64 构建生效。更新 Ghostty 时应重新验证，禁止对未知版本直接套用。实际键鼠、面板拖动、中文输入、跨应用保存和重开后的布局保留继续待测。

## 19. 嵌套输出缩放和输入设备

DBY2-W00 的用户验证表明，1920 × 1200 基本可接受，日常操作还算流畅，M-Pencil 基本准确。应用深入验证因 Scale 故障中断。KDE 保存 WL-0 的 1.1 缩放后，KWin 在同一物理尺寸的输出上提交整数缓冲缩放 2。外层原先以 scale 1 only 拒绝，Wayland 断开后 KWin 以 134 退出。PipeWire 缺失 client.conf 的警告在正常启动时也存在。

0.13.1-dev 保持物理尺寸检查，接受正整数缓冲缩放，缩放帧走完整像素转换。单输出输入按 kwinoutputconfig.json 中 WL-0 的实际缩放映射。调试仪器和 Activity 在同一进程共享原生 display，必须互斥。手指经 wl_touch 进入 KWin，M-Pencil 由预加载模块注册为 KWin InputDevice，压力和倾角独立转发。两者均未经过 libinput 后端的 D-Bus InputDeviceManager。KDE 设置页的设备列表为空与输入事件能否到达应用需分别判断。

## 20. 分数缩放和 Plasma 6.8 迁移

0.14.0-dev 在同一台 DBY2-W00 的 125% 输出上复现了连续指针残影。KWin 6.3.6 的软件指针与工作区绘制使用了不同的画布坐标。compositor/pen/qpainter.cpp 在预加载模块中对 libkwin 的输出画布统一逻辑尺寸，缩放时启用平滑采样。测试使用固定轨迹检查旧位置和最终位置，滚动测试只确认列表内容变化。手指和笔的拖动手感、文本抖动仍需人眼评估。Android 侧增加可折叠键盘，便于无键鼠测试。

建议保留可回退的 Debian 13 镜像，按以下顺序移植。

1. 在单独入口验证 KWin 的 OpenGL 合成，走 Adreno 660 Turnip、Zink、嵌套 Wayland，复测 DMA-BUF、光标、缩放和后台恢复。DroidDeck 的 tools/desktop-kde 使用 Arch Linux ARM，固定 KWin 6.8.2，参考其嵌套输出缩放、渲染节点、滚动事件补丁。
2. 准备独立的 ARM64 桌面依赖集并核对 ABI。当前 Debian 13 镜像是 Qt 6.8.2、KF 6.13 和 Plasma 6.3.6。[KWin 6.8 移除了 QPainter](https://kde.org/announcements/changelogs/plasma/6/6.7.5-6.8.0/)，切换后移除对应兼容代码并重新适配 M-Pencil。[Plasma Keyboard 6.8 的构建要求](https://raw.githubusercontent.com/KDE/plasma-keyboard/v6.8.0/CMakeLists.txt)为 Qt 6.11、KF 6.30 起。
3. 接入原生 Plasma Keyboard，测试触摸焦点、手写笔点按、自动弹出和收起、窗口避让，以及 KWrite、Ghostty、Firefox 中的输入。多指手势还需要扩展当前单触点转发。

## 21. Plasma 6.8.4 首次真机运行

用户在 6.3.6 下仍观察到分数缩放时背景、指针和列表抖动。单帧残影检测无法排除帧间抖动。保留原入口和应用键盘，新入口从独立目录启动，安装与测试见 README。

- 已用签名索引复核 797 个包的锁文件。实验环境使用 Debian sid 的 glibc 2.44、Qt 6.11.2 和 experimental 的 Plasma 6.8.4。使用 NativeGuest 直接运行 arm64 ELF，不需要 root 或 proot。独立目录只展开包文件，尚需解决包管理与持续更新。
- 参考 DroidDeck 显式选择嵌套渲染节点的思路，按宿主反馈中的 KGSL 设备号匹配 KWin RenderDevice。固定硬件会话用空闲 eventfd 代替 udev 热插拔监听。6.8 使用单独的预加载库，避免引入 6.3 的私有 ABI 和 QPainter 补丁。
- 宿主实现固定主图层所需的子表面、视口、单色父缓冲、DMA-BUF v4 反馈和呈现回调。KWin 报告 OpenGL ES、Zink、Turnip Adreno 660。桌面客户端暂保留 Qt Quick 软件后端，宿主仍逐帧复制到 Bitmap。
- 从 KWin 6.8 的 WaylandOutput::applyChanges 和 applyConfigure 确认，嵌套缩放来自宿主。启动器提供 100% 和 125%，按 xdg_surface 的逻辑宽度换算输入。自动测试在移动指针时逐帧比较一条 1600 × 80 的固定背景。该检测不覆盖 Android 合成、光标位置的时间稳定性和滚动时文字的抖动。
- 已验证 Plasma Keyboard 英文键入。后续优先完成真实屏幕动态验收、M-Pencil 压力倾角和常用应用迁移，再决定是否切换默认入口。保留现有键盘按钮作为备用。

## 22. Plasma 6.8 呈现优化

用户已确认 6.8 的分数缩放视觉稳定、触摸准确、配置后的 Plasma Keyboard 可用，仍有间歇性延迟。原有应用键盘继续保留。

KWin 的主图层子表面通过 wl_surface.damage_buffer 提供物理像素范围。宿主对该帧的变化区域取外接矩形，用 GLES 3 的 GL_UNPACK_ROW_LENGTH 保留 DMA-BUF 步长，直接更新持久纹理，在片段着色器处理红蓝通道。首次提交和无有效范围的帧完整上传。保留 DMA-BUF 读同步，上传结束才释放缓冲。该路径仍有像素传输。窗口暂时销毁时保留 EGL 上下文和纹理。输入通过非阻塞管道唤醒 Wayland 事件循环，减少空闲轮询等待。帧反馈使用单调时钟的纳秒时间，渲染线程仅在 6.8 会话期间请求显示优先级。

DBY2-W00，1920 × 1200，125%，60 Hz。每个样本为预热后 6 秒的 Android Surface 提交记录。最后一次指针对照的 Bitmap 与 GLES 分别提交 326 和 359 帧，传输 P50 为 13.823 和 0.447 ms，提交间隔 P95 为 22.190 和 17.844 ms。指针归位及 Surface 重建后，PixelCopy 比较区均为 0 个显著差异像素。全屏动画对照提交 328 和 361 帧，传输 P50 为 14.726 和 8.244 ms。不同轮次有差异，同一新版指针测试也出现过 316 帧、间隔 P95 为 25.856 ms 的结果。继续追踪用户实际操作的长帧，不以短时提交数代替端到端流畅度验收。

## 23. Plasma 6.8.4 的 M-Pencil

使用 KWin 6.8.4 的 core/inputdevice.h 和 Debian arm64 libkwin.so.6 核对虚函数布局、输入设备注册符号和 tabletTool 信号。与 6.3.6 共享 Android 样本格式、横屏倾角映射和笔状态机。单独构建 libestoile-pen68.so，适配新版 proximity、tip、axis 的签名，不包含旧版 QPainter 修正。KWin 升级时须重新核对私有 ABI。

初次通过 LD_PRELOAD 启动时，Plasma Keyboard 继承了只在 KWin 中存在的符号依赖，导致键盘退出。改用 glibc 加载器的 --preload 参数，仅对当前 KWin 进程加载 KGSL 兼容库和数位笔模块。保留 NativeGuest 的环境变量供子进程使用。已回归虚拟键盘实际键入。

1920 × 1200 的 100% 和 125% 两次回放分别匹配 9 个接触样本，覆盖 8 档压力和抬笔、四个倾斜方向、历史事件与离开状态。旧版 6.3.6 的准星测试同样通过。实笔验收与具体绘图应用的兼容性另行确认。

## 24. M3e · Plasma 6.8.4 的触摸屏和数位板设置

6.8.4 的嵌套 Wayland 后端没有创建 libinput Connection。仅在该版本的 KWin 进程中，通过 QtDBus 的 QDBusVirtualObject 在 /org/kde/KWin/InputDevice 下提供两个固定设备。Touchscreen 使用 ListTouch，Drawing Tablet 读取 devicesSysNames 和 tabletTool。KDE 可以在首次落笔之前显示设置。设备仍由 Android 管理，不要求访问 /dev/input 或 uinput。libwacom 查询不到对应的 udev 节点，设置页使用通用数位笔布局。当前没有笔侧键和数位板按键的事件源。

在 ~/.config/estoile-input.json 中用 QSaveFile 原子保存支持的选项。触摸开关按接触序列生效，手写笔开关在离开感应区后对下一次接近生效。笔坐标在逻辑空间按归一化输入和输出矩形变换，压力使用 KDE 的两个贝塞尔控制点。Android 顶栏「输入设备」用已有私有管道的第 5 号控制消息设置两个开关。即使桌面端禁用了全部输入，也能恢复开关并保留其他选项。

真机验收覆盖原生 Touchscreen 取消 Enabled 并 Apply、进入 Drawing Tablet 的 Display 和 Pen 标签、D-Bus 写入压力曲线和两个区域、关闭和恢复两种输入，以及在独立的测试配置中重启会话。测试使用左半输入区映射到右半输出区，笔迹起点应从屏宽的 1/4 移至 3/4。曲线 0,1;1,1; 把第一档压力从约 8192 提升到 34555。测试配置与用户文件分离。

一次切换 Pen 标签时宿主报 single window only 并导致 KWin 退出。原日志没有给出触发限制的资源名。KWin 的 WaylandOutput 允许同时存在多份帧反馈，宿主现按父表面提交收集帧回调，丢弃被同一轮调度中新帧替代的呈现反馈，保留最新一帧的时间戳。修改后同一路径已通过。后续如再触发单实例限制，日志会指出具体资源类型。

## 25. M3f · 应用、命令行工具与登录环境

0.15.0-dev 在 DBY2-W00 上增量安装 Plasma 6.8.4 日用软件。原有 797 包快照保持不变，增加 264 个 Debian 包。桌面和独立终端的根目录仍分离。普通身份通过 NativeGuest 查询，目标平板为 celestia，UID 和 GID 均为 10312。root 用于模拟维护，两个身份都在相同 Android 应用沙箱内。

- 通过 kioclient 打开 Python 文件、主目录、PNG 和 HTML，分别在 KWrite、Dolphin、Gwenview 与 Firefox ESR 截图确认。Ghostty 日志确认默认程序为 /usr/bin/zsh，窗口内模拟输入 pwd 成功。独立终端和旧桌面使用 trixie 的 Zsh 5.9，6.8 桌面使用 5.9.2。以 build/zsh 为参考实现单行提示符和插件，未引入整套 Oh My Zsh、Bash 启动文件或 Hugging Face 镜像配置。
- Debian experimental 的 Krita 为 6.x，按需求锁定 sid 的 5.3.5。默认 OpenGL 画布在 Qt 5 Wayland 下触发 KisOpenGLModeProber 断言。仅为新配置初始化软件画布。临时 PNG 打开后，笔迹回放可见从细到粗的线条，Ctrl+Z 撤销成功。仍需实笔主观体验。
- btop 兼容构建在伪终端中显示内存和进程，按 q 退出成功。Android 拒绝访问 /proc/stat 和 /proc/uptime，保留受限范围内的统计。Zsh 导出 ESTOILE_GUEST_CWD 供命令行程序将 getcwd 路径转换回客体路径，解决 ncdu 相对目录扫描失败。
- experimental 的 curl 与 libcurl4t64 配合现有依赖时在 HTTPS 连接中崩溃，改用同一索引中 sid 的 8.24.0-1 版本。真实桌面中 curl 和 wget 请求 example.org 均返回成功，TLS 验证保持开启。

### 后续排查的刷新问题

用户反馈菜单边缘偶发残留、注销页出现横向大块旧图。宿主按 damage_buffer 外接矩形更新持久纹理，并忽略嵌套表面的普通 damage。菜单阴影、透明度变化和全屏过渡都需要重绘原遮挡区。斜切边缘也可能来自上游渲染或缓冲同步，单帧无法定位。保留渲染逻辑，后续可用相同场景对照完整纹理上传与现有局部更新，比较 DMA-BUF 和 Android Surface 同帧画面，再决定排查哪一层。

## 26. 外接键鼠输入

DBY2-W00 通过无线 ADB 同时识别 Logitech Wireless Receiver Mouse 和 B.O.W Keyboard。原 WaylandActivity 只转发方向键和空格，KWin 软件光标和 Android 指针同时可见。参考 DroidDeck 的 SessionActivity 和 GuestKeys，桌面 Surface 使用 PointerIcon.TYPE_NULL。保留 Android 控件的系统光标。物理键盘按设备记录按下状态，将标准扫描码或 Android 键码对应的 evdev 事件发送给已有的 wl_keyboard。KWin 负责布局及下游的修饰键状态。新增滚轮轴、中键和失焦释放处理。

0.15.1-dev 在连接上述设备的平板上通过 PeripheralTest。测试使用 B.O.W 的设备 ID 注入合成事件，检查实际 Qt Quick 窗口收到的结果。实物测试另行记录。
