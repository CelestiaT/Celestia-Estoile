# Celestia-Estoile

面向 Snapdragon 888 / Adreno 660 的横屏 Linux 桌面。Android 应用私有目录中运行 Debian Sid ARM64 固定快照、KDE Plasma 6.8.4 和 Wayland，无需 Android root 或 proot。当前离线版 **0.30.3**。安装签名 APK 后在应用内选择配套 `.estoile` 镜像，详见 [安装和换机](INSTALL.md)。详见 [移植计划](Celestia-Estoile-Plan.md) 和 [M4 迁移与回退](M4-Plan.md#14-m4f-日用桌面)。

音频输出、构建输入与测试见 [桌面音频](AUDIO.md)。另见 [日用桌面遗留问题与回归清单](FOLLOW-UP.md)。

安装后选择 **celestia** 进入全屏桌面，选择 **root** 打开配置与系统维护。用手指双击左上角唤出工具条，点外侧收起，点「返回」并确认后结束桌面。切换应用后可通过应用图标或常驻通知恢复会话。详见 [M3.9 会话管理](SESSION.md) 与 [全屏与主题](FULLSCREEN.md)。在 Ghostty 中使用 celestia 和 Zsh。APK 不含完整桌面镜像，单独安装 APK 不会自动迁移或部署系统。参见[同型号设备分发方案](DISTRIBUTION.md)。

```sh
sudo apt update
sudo apt check
sudo apt -s install hello
sudo apt install hello
sudo apt remove hello
```

仅在 Sid 日用桌面使用上述命令。系统升级、自动清理仅可预演，禁止改动受保护的运行时组件。上次安装异常中断时先用 `sudo apt recover` 检查计划，核对后再用 `sudo apt recover apply`。

从 `estoile-apt 0.18.0+m4.6` 起，日用系统可在上游元数据过期后继续使用 [2026-12-18 的固定 Sid 快照](https://snapshot.debian.org/archive/debian/20261218T140000Z/)。仍需归档可访问、签名有效、内容匹配。**固定快照不提供后续安全补丁**，请按 [M4.1 维护说明](M4-Plan.md#15-m41-固定快照长期使用) 更新系统基线。

「root → 维护与调试」下的旧版 Plasma 6.8 和 Sid 副本仅供单次启动，各自保留独立文件，切回日用桌面不会合并改动。旧版桌面不支持 APT 维护。

## 双向文件共享

在启动器「文件共享」中分别授权。Android 与 Linux 直接修改同一份文件，覆盖和删除会立即影响另一端。避免两端同时保存同一个文件。

- **Android 打开 Linux 文件**。开启「Android 访问 HOME」，再次打开共享菜单，选择「用系统文件管理器打开 HOME」。支持 SAF 的应用也可在系统文件选择器侧栏选择 Celestia-Estoile。入口指向日用 `/home/celestia`，无需启动 Plasma。Android 公共存储不会出现 HOME 的镜像目录。无法看到第三方存储入口的文件管理器请改用系统入口。
- **Linux 打开 Android 文件**。为 Estoile 开启「所有文件访问权限」，重新启动 Plasma。在 Dolphin 的位置栏输入 `/sdcard`，或进入侧栏的 Android 书签。Ghostty 中可用 `cd /sdcard/Download`。Android 仍限制其他应用私有目录。开发仓库、可执行文件和依赖 Unix 权限或链接的项目建议放在 HOME。
- **关闭共享**。在「文件共享」关闭 HOME，或在系统设置撤销所有文件访问权限。先保存并退出桌面。已打开的文件描述符可能仍然有效。切换隐藏文件策略会使旧文档标识失效，需要重新选择。SSH、GPG、常用配置与凭据路径、链接及特殊文件受限。请勿将共享目录当作存放秘密的安全边界。
- Android 的所有文件权限属于应用 UID，包括共享该身份的 Linux 程序与诊断环境。仅日用桌面配置快捷路径及书签。备份工具只导出 Linux 用户目录与指定系统状态，不备份 Android 公共存储。更多细节见 [M3.5 记录](SHARING.md)。

## 中文输入

日用桌面预装 Fcitx5 和拼音。按 **Ctrl+空格** 切换中英文，输入 `nihao` 后按空格选中「你好」。在应用菜单中打开 Fcitx 5 配置可调整输入法和快捷键。已有的 Fcitx 配置会保留。Plasma Keyboard 仍由 KWin 管理。

0.30.2 离线系统已包含 Fcitx 5 拼音。手动部署旧 Sid 基线时，在完成 M4.1 快照配置、更新 APT 索引并退出桌面后，执行 `tools/m4-fcitx-stage.sh "$SERIAL" "$SLOT"` 预装输入法。调试 APK 单独安装不包含这些 Debian 包。详见 [M3.7 部署与验证](M4-Plan.md#m37-拼音预装)。

在同一阶段执行 `tools/m4-preload.sh "$SERIAL" "$SLOT" flatpak`，部署 [Flatpak 用户级支持](FLATPAK.md) 和 Flathub。可按需安装 [WPS 365](FLATPAK.md#wps-365)，请预留至少 7 GiB 可用空间。仅运行可信的 ARM64 应用。NativeGuest 不提供标准 Flatpak 内核隔离，Flatseal 的权限开关不能作为安全边界。

## 双向文字剪贴板

在启动器点「双向文字剪贴板」确认开启，再进入日用桌面。默认关闭，设置会保留。进入桌面时导入 Android 当前可用文字。桌面失焦或进入后台时暂停同步，回到前台时检查 Android 有没有新文字。Linux 中按常规方式复制、粘贴，Ghostty 使用 Ctrl+Shift+C 和 Ctrl+Shift+V。

仅同步单项普通文字，最多 256 KiB（UTF-8）。图片、文件、鼠标选区、清空动作和已识别的敏感标记不会同步，另一端可能仍有上一次的内容。两端应用和剪贴板历史可能保留文字，敏感内容请先关闭同步并重新进入桌面。详见 [M3.6 验证记录](CLIPBOARD.md)。

## 独立 Debian 13 终端（开发诊断）


首次打开任一终端，会从 APK 内置的 Debian 官方 trixie-slim 镜像安装 78 个基础软件包的已配置文件系统。安装先写入临时目录，完成后整目录改名。持久系统在应用私有 files/trixie，普通用户家目录映射到 files/home/celestia。覆盖更新 APK 保留这些目录，卸载应用或清除应用数据会删除它们。独立的诊断按钮不会重装持久系统。

- 「打开 Debian 终端」以 celestia 身份在 /home/celestia 启动 Bash。
- 「APT 维护终端」以模拟 root 身份在 /root 启动。首次安装软件先执行 `apt update`，再执行例如 `apt install hello`。命令结束后可从普通终端运行 `hello`。终端的退出按钮会关闭会话，安装期间请等待提示符返回。
- 点按终端唤出 Android 键盘，可使用外接键盘、双指缩放和下方快捷键。剪贴板粘贴需要主动触发。
- 默认使用清华 TUNA 的 Debian 与 Debian Security HTTPS 镜像，在 /etc/apt/sources.list.d/debian.sources 中配置。保留 Debian 密钥签名和 HTTPS 证书检查。引导 CA 来自 Debian ca-certificates 包的 Mozilla 证书目录。DNS 通过应用私有 Unix socket 使用 Android 解析器。
- 此版本在 APT 内配置 `APT::Sandbox::User "root"`，因为无法切换到 _apt 的组。下载进程缺少独立 _apt 用户隔离。两种身份实际共用 Android 应用 UID，不能隔离不可信代码。需要真实内核特权、完整 systemd 或特殊硬件服务的软件未验证。

## 设备验证

安装 `app/build/outputs/apk/debug/app-debug.apk` 后打开 Celestia-Estoile。应用需要网络权限以解析域名和获取软件包，不需要共享存储权限或 Android root。左侧显示 SoC、Android API、页大小、KGSL 路径可读性和系统报告的 Vulkan 版本。后两项不能证明 Turnip 已经成功出图。

点击「验证 Debian 13 启动」。应用只解包 APK 内置的最小测试文件到私有 probe 目录，依次运行 true、Bash 读取 /etc/os-release、env -i 启动 Bash 和 id、切回 Android 应用 UID。每次测试会重新准备测试文件。失败时记录左侧输出。

右侧用主动笔试写。笔迹粗细反映压力，左侧显示原始压力、倾角、按横屏笔杆方向校准的 X/Y 和历史采样条数。双指轻触可清空。用户已确认目标平板试写正常。该界面不验证嵌套 Wayland 的压感转发。

## Wayland 单窗口测试

点「启动 Wayland 测试」。触摸或用鼠标移动准星，按住时圆环变橙色，松开恢复青色。方向键每次移动 25 个逻辑像素，空格回到中心。按 Home 后从应用图标返回会保留画面，点「返回」结束会话。

Android 端在应用私有目录 files/trixie/run/estoile 创建 wayland-0。Debian 普通用户进程通过 NativeGuest 访问 /run/estoile，使用 glibc 版 libwayland-client 与服务端协商 xdg-shell 配置，向 wl_shm 提交 1200 × 750 的 XRGB8888 缓冲区。客户端缓存静态网格。服务端在 JNI 内将 XRGB 转换后直接写入 Bitmap，释放缓冲区，再由 SurfaceView 的硬件画布等比缩放。该测试只支持配套客户端的协议子集、单指、指针和五个测试按键，笔暂作指针。诊断日志仅在应用缓存中保留本次会话前 4096 条输入事件。

目标平板解锁并保持默认横屏布局后，运行 `python3 tests/wayland.py "$ANDROID_SERIAL"`。需要 Python Pillow。脚本会冷启动应用，请先保存终端工作。脚本按 2800 × 1840 屏幕和默认系统栏尺寸检查客户端坐标与截图，最后停留在测试窗口。追加 `--bench` 会再执行三次 900 毫秒拖动，读取 SurfaceFlinger 的实际呈现时间戳。帧率按相邻呈现间隔的平均值计算。测试仅覆盖准星窗口持续移动时的表现，不测触笔到屏幕的端到端延迟。

## Turnip 连续呈现

维护与调试页有两个波纹动画入口。两者都在 Debian 中使用 Turnip 和 Vulkan 绘制 1280 × 800 的全屏三角形，通过 xdg-shell 和 linux-dmabuf v3 提交三块交替使用的 RGBA8 图像。顶部显示当前呈现路径。按 Home 暂停，从应用图标返回恢复，点「返回」关闭会话。输入测试仍使用单独的准星窗口。

| 入口 | 分配和显示 | 何时允许重写 |
|---|---|---|
| Turnip · DMA-BUF 动画 | Debian 分配线性图像并导出。Android 在读同步区间内复制到 Bitmap，再由硬件画布缩放 | CPU 读同步结束后发出释放事件 |
| Turnip · 共享显存动画 | Android 分配 HardwareBuffer，启动时通过私有套接字交给客户端。Turnip 导入后直接绘制，Android 识别返回的同一分配并用 EGLImage 采样 | GLES 完成采样并提交显示后发出释放事件 |

共享显存路径在启动时检查三块缓冲区的已知图案，连续帧无需应用层 CPU 像素复制。它仍有一次 GLES 采样绘制，并使用阻塞式 Vulkan fence 和 glFinish。此处没有验证直接扫描输出、通用客户端的隐式同步或异步显式同步协议。两个入口分开运行，便于核对实际使用的路径。

在解锁的目标平板上运行 `python3 tests/present.py "$ANDROID_SERIAL"`。脚本需要 Pillow，会冷启动应用，依次测试一次复制和两次共享显存呈现，核对普通文件拒绝、三块缓冲区的释放计数、截图变化、SurfaceFlinger 时间戳、后台恢复及套接字清理。

## Adreno 660 图形验证

点击「验证 Adreno 660 离屏绘制」。测试以普通用户启动 Debian 的 glibc 和 Vulkan loader，先检查 Debian Mesa 25.0.7 的 Freedreno，再在前者不可用时测试 DD-Turnip 0.3.4。两者都通过进程级 VK_DRIVER_FILES 选择，库解压到应用缓存，不替换 Debian 系统库。测试结果仅适用于此启动路径，普通 Bash 下未配置全局 Vulkan 驱动。

测试绘制覆盖整个 256 × 256 图像的三角形。片元着色器将坐标写入红绿通道，将方格奇偶性写入蓝通道。程序等待 fence，回读 RGBA8 并逐像素比较，再单独绘制线性图像，导出 DMA-BUF，执行 CPU 读同步并按实际行距逐行比对。

Debian 进程通过独立 Unix socket 和 SCM_RIGHTS 传递文件描述符，另附 48 字节的尺寸、格式、偏移、行距和分配大小。Android 在发送进程退出后接收，检查对端 UID、格式和范围，在 DMA_BUF_IOCTL_SYNC 读同步区间内将各行复制到 Android 分配的 HardwareBuffer。此预览要求 Android 11 以上。诊断程序回读其硬件位图并与首张图比较，保留该图作为兼容预览。脚本独立核对两份像素。该离屏诊断路径有一次 CPU 行拷贝，独立于上面的 Wayland 动画。驱动报告的 Vulkan 版本来自 Linux 用户空间，首页系统值来自 Android PackageManager。

随后 Android 分配 1280 × 800 的 RGBA8 HardwareBuffer，将候选 DMA-BUF 交给 Debian。Turnip 导入后直接在同一块内存上绘制三帧，每帧改变红色通道。Vulkan fence 完成后通知 Android 回读，Android 校验后回传帧号，生产者才能复用。最后一帧由 ImageView 显示。如果直接渲染失败，界面会标记兼容模式并显示先前的 256 × 256 结果。自动测试要求直接路径通过，另从应用缓存读取三个 SHA-256 摘要和最后一帧的完整像素，在主机重新计算并比较。

已连接且解锁的调试平板可执行以下测试。脚本只冷启动本应用，通过 ADB 取回原始像素并独立计算期望值。

```sh
python3 tests/device.py "$ANDROID_SERIAL" --gpu --runs 3
```

## Zink 桌面 OpenGL

- 「Zink · OpenGL」启动无窗口的 Mesa EGL 测试，在 OpenGL Core 上下文编译 GLSL、链接程序并向 RGBA8 帧缓冲绘制三次。预览显示最后一帧。程序检查渲染器、已加载的 Turnip 库、实际打开的 KGSL 设备和全部像素。
- 「Zink · EGL 窗口」创建 xdg_toplevel 和 wl_egl_window，使用 eglCreatePlatformWindowSurface、桌面 OpenGL 及 eglSwapBuffers 绘制动态光环。Mesa 负责窗口交换。外层服务确认收到 DMA-BUF，检查首帧中心像素，再将内容复制到 Android Bitmap。按 Home 暂停，返回应用继续，点「返回」退出。
- 首次使用这两个入口时会把 Debian 的 GLVND、Mesa 25.0.7、LLVM 19 等解压到应用私有 cache/gl-libs。两个入口共用约 212 MiB 缓存。驱动环境限定在测试子进程，普通终端尚未配置该环境。APK 内的 Zink 附加包约 66 MiB。

目标机没有常规 DRM 渲染节点。窗口探针专用的 `egl-kgsl.so` 在子进程内拦截 getenv，仅对来自 libEGL_mesa 的 LIBGL_ALWAYS_SOFTWARE 查询返回 true，允许该版本的 EGL 初始化无 DRM 的 Kopper 路径。Gallium 保持硬件设备选择。全局设置同名变量会改变 Zink 的 Vulkan 设备选择。该适配依赖当前 Mesa 的实现和库名，升级时需重新验证。详见 [移植记录](Celestia-Estoile-Plan.md)。

以下脚本会冷启动应用，运行前先保存终端工作。第二个脚本需要 Pillow 和目标平板的默认横屏布局。

```sh
python3 tests/device.py "$ANDROID_SERIAL" --zink --runs 2
python3 tests/present.py "$ANDROID_SERIAL" --zink
```

## 嵌套 KWin 6

点击「KWin 6 · 嵌套桌面测试」，首次准备约需数秒。屏幕显示可拖动的准星。该窗口运行在 Debian KWin 的 wayland-1，KWin 将 1280 × 800 横屏输出交给 Android 端的 wayland-0。按 Home 切到后台后重新打开应用可恢复原会话，点返回退出测试。测试使用独立的 cache/kwroot，清除缓存会丢弃该测试环境。终端的 files/trixie 和用户文件保持独立。

构建时 tools/prepare-kwin.sh 按 desktop/kwin.lock 下载和校验 Debian 包。tools/kwin.py 从三个入口递归解析 ELF 依赖，复用基础系统与图形库，附带键盘布局、字体、配置和版权文件。测试包不运行安装脚本，不写入持久系统的 dpkg 数据库。

在已解锁的 DBY2-W00 上运行以下命令。脚本会停止并重新启动本应用，核对 D-Bus 返回的 KWin 版本和合成类型、输入日志、截图、后台恢复、退出清理及重开。日志在应用私有 cache/kwin，support.log 来自 org.kde.KWin.supportInformation。

```sh
python3 tests/wayland.py <设备序列号> --kwin --bench
```

### M-Pencil 与 tablet-v2

在嵌套 KWin 窗口中从轻到重试写，橙色圆环随内层客户端收到的压力增大，蓝点应跟随笔杆倾倒方向，屏幕向右为 X 正向，向下为 Y 正向。长按上方状态文字可回放含历史样本的合成笔迹。触摸、鼠标和直接 Wayland 窗口仍可独立测试。两个窗口均对准星圆环做了抗锯齿处理。

实笔比对请重新进入 KWin 测试，短暂试写后抬笔，保持窗口打开。以下命令仅读取该次会话的数据，不注入输入。

```sh
python3 tests/pen.py <设备序列号>
```

调试版在应用私有 cache/kwin/pen.bin 保留本次会话前 4096 条映射后的样本，包括坐标、时间、压力和倾角。内层日志 estoile-target.log 最多记录 4096 条事件，含触摸、按键和悬停。两份记录下次启动测试时重置。长时间试写可能超出日志上限，请用短笔画比对。自动回归的 --kwin 选项会另外执行回放与 ADB 触控笔拖动。

## M3a · Qt Quick 天光

在 DBY2-W00 上点「Qt Quick · 天光」。应用在独立的 Debian 13 测试目录中启动 D-Bus、KWin 和 Debian 的 qml-qt6，加载 [Sky.qml](desktop/Sky.qml)。点击左下按钮切换星夜与晴昼。图标来自 KDE Breeze，中文使用文泉驿微米黑。能切换画面说明 Qt 收到了输入，截图和应用私有 cache/quick/estoile-quick.log 可交叉验证。按 Home 再打开应用应保留场景，按返回退出后重开应回到星夜。

构建调试 APK 后，首次使用或镜像摘要变化时执行以下命令。导入通过调试应用的 run-as，设备端不需要联网。自动测试会重启本应用，先保存正在编辑的内容。

```sh
serial=替换为设备序列号
adb -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
tools/install-quick.sh "$serial"
python3 tests/quick.py "$serial"
```

- Gradle 使用 [quick.lock](desktop/quick.lock) 和 [quick.py](tools/quick.py) 生成 app/build/images/quick.zip，签名 APK 包含对应的 SHA256 和解包大小。首次安装先校验，再把基础层、KWin 和扩展解包至 files/m3/.stage，完成后改名为 files/m3/v1-摘要前16位。不同摘要的测试目录各自保留，更新会额外占用空间。
- 缺失或不匹配时重新导入同一构建的扩展。使用当前 APK 的「KWin 6 · 嵌套桌面测试」可直接回到准星。需要回到旧版 Qt 场景时，用对应源码和同一签名构建更高 versionCode 的调试 APK，配套导入该版镜像。不要卸载或清除应用数据。
- 测试目录单独使用自己的 HOME，既有 files/trixie、files/home/celestia 和 cache/kwroot 不参与安装。这里只部署 Qt 与 KWin 的运行文件，未将其登记到基础层的 dpkg 数据库。请继续在原有 APT 维护终端管理软件。
- 测试窗口显式使用 Qt Quick 软件后端，内层提交 wl_shm。Qt 日志可能出现 wayland-egl 集成插件缺失的提示。当前测试不涵盖 Qt 的 GPU 加速或完整 Plasma 会话。

在宿主构建后可运行以下离线检查，验证基础层并估算后续桌面镜像大小。

```sh
QEMU_AARCH64="$PWD/build/usr/bin/qemu-aarch64" tools/desktop-check.sh
```

该脚本在临时目录展开基础层，通过镜像内的 Debian 密钥环验证本地 trixie InRelease 和 arm64 索引摘要。运行 dpkg 审计、APT 依赖检查和无推荐包的模拟安装。输出 build/plasma-apt.txt 与 build/plasma-packages.txt，后者每行依次为包名、SHA256、仓库路径和版本。仅使用主仓库本地快照，结果用于容量和依赖分析，不含后续安全更新，也未执行桌面包的维护脚本。

## 日用桌面

仅提供 [Plasma 6.8.4](#plasma-684-桌面)。旧版 6.3 桌面已下线，已迁移设备在运行目录外保留备份。独立 Debian 13 终端和单窗口 KWin 测试继续用于开发。[M4 迁移流程](M4-Plan.md) 使用独立副本。

## 在 x86-64 Linux 上构建

已使用 Fedora 44、JDK 25、Gradle 9.1.0、AGP 9.0.1、Android SDK 36 和 Build Tools 36.0.0。需要 Python 3、wayland-scanner、glslc、skopeo、curl、gpgv、GNU tar、xz、binutils、Debian archive keyring 以及交叉编译器的宿主动态库依赖。设置 ANDROID_HOME。若密钥环不在 /usr/share/keyrings 下，设置 DEBIAN_KEYRING 指向可信 Debian archive keyring。

```sh
python3 tools/fetch.py
tools/prepare-base.sh
tools/prepare-gpu.sh
tools/prepare-zink.sh
tools/prepare-kwin.sh
tools/prepare-kwin.sh desktop/pen.lock
./gradlew :app:assembleDebug
```

tools/prepare-base.sh 下载指定摘要的 Debian ARM64 镜像、Termux 终端 AAR 和证书包，按 tools/base.sha256 校验。首次构建获取 trixie 仓库的签名索引并校验各包。构建脚本只在工作区解包工具和运行文件。当前工作区已经准备好包，可直接运行 `./gradlew --offline :app:assembleDebug`。根目录 build/debian 同时用作缓存，删除后需重新获取。tools/trixie-probe.sha256 记录首次验证的包哈希，fetch.py 重新获取的是当前仓库版本。

宿主调试工具使用 gcc 和静态链接的 qemu-aarch64。设 QEMU_AARCH64 为绝对路径，或将 qemu-aarch64 放到 PATH。当前工作区可运行以下命令。

```sh
QEMU_AARCH64="$PWD/build/usr/bin/qemu-aarch64" tools/verify.sh
```

验证脚本检查 APK 签名和文件清单，从 APK 中解出运行时，用编译后的 Kotlin 类验证 Debian glibc 兼容处理的幂等性，再执行 ARM64 子进程和身份测试。QEMU 和 tests/relay.S 只在宿主测试中使用。测试不覆盖 Android SELinux、seccomp、Surface、真实 GPU 或输入设备。

## 来源

- [DD-Turnip v0.3.4](https://github.com/Droid-Deck/Drivers-CI/releases/tag/DD-Turnip-v0.3.4) 只使用 Linux ARM64 库，摘要与上游 DroidDeck 的 tools/ubuntu/base.env 一致。图形包包含驱动 NOTICE、LICENSES 和相关 Debian 包的 copyright。graphics/debian.lock 记录 Debian trixie 的已校验索引所列 ARM64 包路径和 SHA256。

- Termux App 0.118.0 的 [terminal-emulator 和 terminal-view](https://github.com/termux/termux-app/tree/v0.118.0)，使用 JitPack 构建产物。

- Android 版 libwayland-server.so、libffi.so、服务端头文件、xdg-shell 与 linux-dmabuf 生成文件来自本地 DroidDeck 的 waylandcomp 和 jniLibs。许可见 [Wayland](compositor/NOTICE-wayland)、[libffi](compositor/NOTICE-ffi) 和生成文件头。Debian 客户端库与开发包由 graphics/debian.lock 固定。
- DroidDeck effe93d04 的 tools/nativeguest、tools/linuxfs/preload/guest_dns.h、ddexec.c、ElfSeccompPatch.kt 和 GuestNameService.kt。保留 [上游许可](LICENSE) 和 [NativeGuest 许可](runtime/nativeguest/LICENSE)。启动器入口改为汇编，兼容 GCC ARM64。Kotlin 包名调整为 org.celestia.estoile。上游目录中的说明仅描述原项目。
- Celestia-Slate f0c68b8 的 DrawingCanvas.kt 提供笔压归一化和倾角分解参考，横屏倾角轴已按目标平板实测交换。这里使用本地 MotionEvent 历史采样，无需远端 TCP 或 uinput。
- Gradle Wrapper 沿用 Celestia-Slate 的 9.1.0 配置。Debian 二进制来自官方 trixie 主仓库。调试包用于本地验证，公开分发前还需整理对应源码与各包授权。

## DBY2-W00 真机验证记录

### 0.14.0-dev

调试 APK SHA256 为 `ff40634e2c0990ff44a1a42e8262cecdd28527cfd53e42620007dc04fadf472e`。125% 下验证了指针移动后旧像素清除、系统设置侧栏滚动和缩放恢复，100% 下通过 Android 屏幕按键打开 Ghostty 并键入 pwd。滚动过程的视觉稳定性仍需实测。仅对 Debian 6.3.6 的 KWin QPainter 合成路径使用画布修正，升级 KWin 要重新验证预加载模块。

### 0.13.1-dev

修复非整数缩放导致的启动循环。调试时请先保存并退出桌面，再执行 `python3 tests/plasma.py "$SERIAL" --scale`。该测试重启应用，临时切换 WL-0 缩放，检查菜单并在正常退出前恢复原值。运行期间不要手动启动桌面。强制中止测试可能保留临时缩放。

### 0.13.0-dev

2026-12-18，调试 APK SHA256 为 `7f628e82a5ec6d308ae08246c76ca96d44bcf9e37656600114dffbb01c25d6a6`。DBY2-W00 增量部署，默认桌面改为 1920 × 1200。用户确认上一版后台恢复正常。KDE 已打开 System Settings、Dolphin 和 KWrite。由 kioclient 打开临时 Python 文件，确认 KWrite 收到文件。Firefox ESR 通过 HTTPS 加载 example.org。Ghostty 的 Bash 会话通过模拟按键执行 pwd 并返回 /home/celestia。完整应用测试命令为 `python3 tests/plasma.py "$SERIAL" --apps`，要求已部署 Ghostty，运行时会重启应用并访问示例网站。实物键鼠及新版桌面流畅度待测。

### 0.12.0-dev

2026-12-18，调试 APK SHA256 为 `5fd7e69ba91eda243e0a79e761322ea98cfa6fc033f122ade9047bb9b485dbe2`。DBY2-W00 上完成 Plasma 6.3.6 首屏、Kickoff 启动天光和返回桌面回归。KWin 使用 QPainter，Qt Quick 使用软件渲染。直接采集应用内合成帧，Android 前后台切换和真实触控待测。

### 0.11.0-dev

2026-12-18，调试 APK SHA256 为 `d4126d53bf58878df3c8b0085faeec0789e7dc3293fd34dd5b3908bb10f427d0`。Qt 扩展 SHA256 为 `840f44df3094cf81ef25b9030a41501246b716ff3db3c74567b06f8d4b7284cc`。扩展共 138 个文件，压缩后 4,489,767 字节，解包后 13,737,806 字节，另需基础环境和 KWin 的空间。真机测试检查 Qt Wayland 首帧、Breeze SVG、昼夜切换、后台恢复、模拟鼠标、退出和重开。截图由测试保存到 build/quick-night.png 和 build/quick-day.png。

### 0.10.1-dev

调试 APK SHA256 为 `02db1e4858e68a4174bb9248ef7873cd84a03b1d05cbf03e0038aba943081f4a`。按实笔反馈交换横屏倾角轴。平板上的四向合成回放通过，连同 ADB 触控笔拖动共 88 条接触及抬笔位置样本匹配。KWin 触摸、模拟键鼠、后台恢复和重开回归通过。用户已确认校准后的实笔方向正确。

### 0.10.0-dev

2026-12-18，调试 APK SHA256 为 `762c1d025bce00a443837f1f68d80cd3b90ce7a25b37f769ac9ff276463edf7f`。干净构建、验签、宿主测试与两条 Wayland 输入、恢复和重开路径通过。直接窗口三轮为 117.8、120.1、120.1 FPS，嵌套 KWin 为 60.0、60.0、59.5 FPS。合成回放和 ADB 触控笔合计 91 条接触及抬笔位置样本逐条匹配。回放覆盖历史批次、两个倾角轴和 8 档压力。实笔约 11.4 秒的共同记录中，4007 条接触与抬笔位置样本逐条匹配。压力出现 2183 个不同值，峰值 44743/65535，X 倾角 −43°～41°，Y 倾角 −44°～62°。独立日志均达到容量上限，无法评估截断后的丢样或整段丢样率。这些值描述本次试写，不能推断设备的完整压力范围。Krita 验收待完成。

### 0.9.0-dev

2026-12-18，调试 APK SHA256 为 `3c7ede01dc098a7db995cfe4aecebc5226fed28a7a16c569278956d8ff4253cc`。干净构建、签名、宿主运行时、Debian、Turnip 和 Zink 回归通过。直接 Wayland 准星三轮拖动为 119.0、120.1、120.1 FPS。共享显存动画两轮为 120.1 FPS，Zink EGL 窗口两轮为 42.4 和 41.8 FPS。

KWin 6.3.6 / Qt 6.8.2 通过 D-Bus 报告 QPainter 和 60 Hz。内层准星三轮 900 毫秒拖动为 59.5、58.4、60.0 FPS，中位帧间隔均为 16.66 毫秒，P95 为 25.04～25.08 毫秒。触摸、拖动、方向键、鼠标、后台恢复、退出与重开均通过。内层窗口走 wl_shm，完整 Plasma 及 KWin GPU 合成仍待验证。ADB 模拟键鼠不能覆盖实体设备，数位笔压力和倾角留在 M2d。

### 0.8.0-dev

2026-12-18，调试 APK SHA256 为 `46863cb4782482c7666205e7b15a3c57fba4e23bd2fc378b37c5821ee4ac4bf7`。DBY2-W00 返回 EGL 1.5、OpenGL 4.6 Core、GLSL 4.60，渲染器为 `zink Vulkan 1.3(Turnip Adreno (TM) 660 (MESA_TURNIP))`。两次离屏冷启动均通过三帧独立比对，每次 196608 像素。两次 EGL 窗口测试均检查到 481 次交换并通过截图变化、后台恢复和退出清理。120 Hz 下约 0.95 秒的短采样为 42.1 和 45.2 FPS，P95 帧间隔分别为 33.34 和 41.66 毫秒。清除调试时的重复库后再次通过离屏校验和两次窗口回归，采样为 43.8 和 41.8 FPS。动画和缓冲区路径都与专用 Vulkan 探针不同。原有 Debian、Turnip、两种 Vulkan 动画和准星测试也通过。

### 0.7.0-dev

2026-12-18，调试 APK SHA256 为 `9e7cb8515fa4fbb4c98577da40b0ff255b1516561e094a95fc9fe5445f5dd8ef`。干净构建、验签、主机测试、Debian 启动、两轮离屏 GPU 和 Wayland 输入回归通过。准星窗口三次拖动为 118.9、120.1、119.0 FPS。

连续动画在 120 Hz 下按 SurfaceFlinger 约 0.95 秒时间窗采样。复制路径一次为 62.6 FPS，P95 帧间隔 25.05 毫秒。共享显存两次均为 120.1 FPS，P95 分别为 8.37、8.38 毫秒。三次会话分别检查到 600、720、720 个帧回调，各次释放总数与回调数一致。无效文件拒绝、截图变化、后台恢复、退出清理及重新打开均通过。短时间窗结果只描述这台平板的测试动画。

### 0.6.0-dev

2026-12-18，调试 APK SHA256 为 `015a5ee2b3b85418db411335168d2cb22935da5bfb4ed2dcf33423ff8eae671f`。用户确认上版 Wayland 测试窗口流畅，外接实物键鼠仍待验证。目标平板反向分配的 1280 × 800 图像为 4096000 字节，偏移 0，行距 5120 字节，导入内存类型掩码 0x7。三轮 GPU 冷启动共九帧通过主机独立校验。干净构建、签名、宿主测试、Debian 启动及 Wayland 输入与后台恢复均通过。三轮拖动为 119.0、119.0、120.1 FPS。实际渲染路径无应用层成品帧拷贝，测试包含 CPU 初始化和逐帧回读。Wayland 测试窗口仍走 wl_shm。

### 0.5.0-dev

2026-12-18，调试 APK SHA256 为 `60fb23189af4a16fd168b17c891e2035c3072cb3f56b6aea6838669f23c923b7`。干净构建、签名、主机与 Debian 回归、两轮 GPU 跨进程回读、Wayland 输入和后台恢复均通过。256 × 256 RGBA8 源行距 1024 字节，两端回读各 65536 像素完全匹配。Android 系统 EGL 与 Vulkan 均未报告 DMA-BUF 直接导入扩展，详见移植方案第 8 节。

用户已在 0.4.0-dev 确认手指和手写笔可操作并反馈卡顿。实物键鼠待测。旧版连续拖动 2 秒呈现 29 帧，按帧间隔计算约 13.8 FPS。优化版同一手势最近 127 帧约 120 FPS。最终构建三次 900 毫秒拖动各呈现 109、111、110 帧，中位帧间隔均为 8.33 毫秒，P95 分别为 8.37、8.35、8.37 毫秒。每 100 次呈现统计的平均耗时中，带帧的事件分发和复制为 1.53～1.62 毫秒，画布提交为 1.10～1.52 毫秒。该数据仅适用于 wl_shm 测试窗口。

### 0.4.0-dev

2026-12-18，调试 APK SHA256 为 `54732860cc57a2dd35204472109ff899c2bbf5759f392d675593a9effe9441b6`。干净构建、签名、主机测试、Debian 与 GPU 真机回归通过。两轮 Wayland 自动测试均通过。ADB 注入触摸、滑动、鼠标点击、方向键和空格，核对客户端事件与准星位置。后台恢复前后 2656 × 1660 视口逐像素相同。退出后验证套接字已移除，再打开成功。外接实物键鼠和笔在此窗口的手感仍待人工确认。

### 0.3.0-dev

2026-12-18，调试 APK SHA256 为 `72c3633a7567252c8218a3572e0452b12125e95a79ca671c2cc82185fa3a2bd1`。干净构建、宿主验证、真机基础回归和连续三次图形冷启动均通过。Debian 原版驱动在该配置下枚举失败（VkResult -3）。DD-Turnip 识别为 Turnip Adreno (TM) 660、Mesa 27.0.0-devel e2ab6687d5、Vulkan 1.3.363。进程持有 /dev/kgsl-3d0。每轮 65,536 个像素全部匹配，线性 DMA-BUF 行距 1,024 字节，256 行均匹配。首帧 RGBA 原始文件 SHA256 为 `65390a72efe3a1286a27e28b8b51825f0faacf6008a31770e6bd4636b47314f1`。

### 0.2.0-dev

调试 APK SHA256 为 `7eae2a49806eeccde8b0956f4adeab6149755779c147c85d33d2b6e4fe769350`。2026-12-18 实机验证 PTY、两个用户身份、DNS、HTTPS 更新三组索引、安装 hello 2.10-5 并在普通用户会话运行。覆盖更新后再次运行 hello 并核对家目录测试文件，随后移除测试包、清理标记，apt-get check 和 dpkg --audit 均通过。最终 APK 通过宿主验证和设备冷启动回归。未执行发行版升级。

### 0.1.0-dev

2026-12-18，调试 APK SHA256 为 `2388408295303f87fefacd2749c3844cead57c8d63fd0928aa43d631cb3f9f38`。设备报告 SM8350 / lahaina、Adreno 660、Android 12 API 31、内核 5.4.86、4 KiB 页、横屏 2800×1840 和 360 dpi。SELinux Enforcing，Activity 主进程 Seccomp 为 2。应用报告 Vulkan 1.1。

在已安装调试包且屏幕解锁时，可用以下命令复测。命令会停止并启动此应用，按界面按钮范围操作，不清除数据。

```sh
python3 tests/device.py "$ANDROID_SERIAL" --runs 3
```

实机三次冷启动通过。Debian Bash 读取 Debian 13，env -i 子进程显示模拟 UID 0，普通模式 UID 与应用一致。测试覆盖管道写文件、POSIX 共享内存、pthread、文件路径 Unix socket 通信，以及 Debian 进程对 /dev/kgsl-3d0 的 O_RDWR 打开。尚未验证 Vulkan 设备枚举、渲染和呈现。主机 QEMU 测试也覆盖 IPC，需要允许绑定本地 Unix socket。

引入 /dev/shm 映射后曾出现 Bash 退出 126。Debian Bash 提供自己的 getenv 和 setenv，NativeGuest 在写入绑定缓存前需要先读取启动器路径。调整 runtime/nativeguest/hook/setup.c 的初始化顺序后，主机和真机都恢复正常。保留带映射的普通用户子进程测试作为回归用例。

平板报告 HUAWEI M-Pencil 3 和 huawei,ts_pen。系统声明压力范围 0～1，底层压力轴 0～16384，TiltX/Y 为 ±90°。这些是设备声明范围，用户已在目标设备上确认诊断页试写正常。嵌套 Wayland 转发仍待验证。

## Plasma 6.8.4 桌面

在已构建并安装 debug APK 的 DBY2-W00 上，退出桌面后执行以下命令。预留约 5 GiB 平板空间。传输时保持 ADB 连接。

```sh
tools/prepare-plasma.sh plasma68
tools/install-plasma68.sh "$SERIAL"
adb -s "$SERIAL" shell am instrument -w -e preview 68 org.celestia.estoile/.PlasmaTest
```

重新打开应用后选择「Plasma 6.8.4 · 桌面」。桌面入口默认 100%，在 root 页面可选择 100%、125%、150%、175%、200%、250%，下次启动生效。嵌套 KWin 6.8 根据宿主提供的 wp_fractional_scale_v1 设定比例，KDE 内的缩放滑块不会改变宿主比例。触摸支持 Wayland 文本输入的控件时由 KWin 调起 Plasma Keyboard。顶部的应用键盘仍可手动使用。

- 桌面目录为 `files/m3/plasma68`，使用独立的 home、D-Bus 和 Wayland 套接字。日志在 `cache/plasma68`。这是基于 trixie-slim 展开 sid 和 experimental 软件包的运行时快照，dpkg 数据库只反映底包，请勿在其中用 APT 升级。独立终端的软件源保持不变。
- `desktop/plasma68.lock` 固定 arm64 软件包的 SHA256 与镜像路径。维护者可用 `tools/resolve-plasma68.sh` 在主机 QEMU 下重新解析签名索引，输出完整清单 `build/k68/plasma.lock` 和增量清单 `build/k68/apps.lock`。滚动仓库可能移除旧包，需保留已验证的 `build/k68/debs` 缓存。更新 KWin 时检查 `compositor/kgsl68.c` 依赖的 C++ 符号。
- 0.16.0-dev 默认通过 Qt Quick Vulkan 和 Turnip 绘制 Plasma 6.8 客户端。若出现兼容问题，在启动页取消勾选「6.8 下次启动使用 Vulkan 绘制 Qt Quick 界面」，重新进入桌面即可恢复客户端软件绘制。KWin 仍以 OpenGL 经 Zink / Turnip 合成，Plasma Keyboard 保留软件绘制。各应用独立选择的图形后端不由此选项统一控制。
- KWin 完成绘制后，宿主将线性 DMA-BUF 的变化区域上传到 Android GLES 纹理。EGL 初始化失败时回退到 Bitmap。宿主仅支持全尺寸主图层与固定横屏，不支持叠加层和 GPU 热插拔。详见 [DroidDeck 对照、同步诊断及复测](RENDERING.md)。
- 在上面的测试命令中加 `-e scale yes` 可单独以 125% 启动，移动指针并滚动系统设置，不改启动器偏好。测试会重启应用。固定背景采样只检查 KWin 输出，最终显示还需观察 Android 屏幕。

### 在 Android Surface 上测量 6.8

保持平板亮屏解锁，先保存工作并退出桌面。每次测试会重启应用，采用启动器中已有的分辨率和缩放设置。测试会在独立桌面移动指针，避免在运行期间操作平板。

```sh
for mode in bitmap texture; do
    adb -s "$SERIAL" shell am instrument -w -e path "$mode" org.celestia.estoile/.FrameTest
    adb -s "$SERIAL" shell am instrument -w -e path "$mode" -e stress yes org.celestia.estoile/.FrameTest
done
```

- 每轮预热后采样 6 秒。普通测试在移动前、归位后和 Surface 重建后用 PixelCopy 保存画面。压力测试运行一个全屏渐变 QML 窗口。
- `transferUs` 包括 DMA-BUF 同步和像素传输，`postUs` 包括绘制和提交等待，`gapUs` 为连续提交的时间间隔。三个数依次为 P50、P95、P99，单位微秒。`over33ms` 统计超过两个 60 Hz 刷新周期的间隔。提交帧数无法直接代表屏幕实际显示帧数。
- 记录保存在应用私有 `cache/plasma68`，每行 CSV 按顺序记录提交结束时间、像素传输耗时、提交耗时和更新像素数，时间单位为纳秒。`bitmap` 保留原整帧复制路径作为基线，`texture` 使用当前渲染路径。无窗口的 `.PlasmaTest` 仍使用 Bitmap 读取 KWin 输出。

静态壁纸下完成普通测试后运行 `python3 tests/frame-surface.py "$SERIAL" texture`，对比 Android 最终画面在指针归位和 Surface 重建后的差异。该检查忽略底部时钟区域，测试时请勿打开弹窗或动态壁纸。

### 在 Plasma 6.8.4 中试笔

打开「Plasma 6.8.4 · 桌面」，等待面板出现。点顶部「试笔」打开全屏准星。用 M-Pencil 从轻到重划线，观察橙色压力环。把笔杆向右、向下倾斜，蓝点应跟随笔杆方向。点「结束试笔」返回同一桌面。

Android 采集笔事件和历史样本，按当前输出比例换算为逻辑坐标。KWin 6.8.4 接收绝对位置、压力、两个方向的倾角、接近和离开事件，再通过 Wayland tablet-v2 发给支持的应用。普通 Plasma 会话不记录原始笔迹。准星诊断客户端会把收到的测试事件写到应用私有的 `cache/plasma68/estoile-target.log`。

先保存工作并退出应用，再运行 `python3 tests/pen.py "$SERIAL" --plasma68`。调试程序会重启应用，在 1920 × 1200 的 100% 和 125% 缩放下分别回放合成笔迹，逐样本核对时间、坐标、压力、倾角和抬笔。只在自动测试时启用 6.8 的源样本文件 `cache/plasma68/pen.bin`。

### 在 Plasma 6.8.4 中配置触摸和笔

从 0.14.1-dev 起，进入 System Settings，搜索 Touchscreen 或 Drawing Tablet。单设备时 KDE 可能隐藏设备选择器，直接显示设置。

- Touchscreen 的 Enabled 控制 Celestia Touchscreen。取消勾选并应用后，手指无法操作 Linux 桌面。可用笔操作，或点 Android 顶栏「输入设备」→「全部启用」恢复两种输入。顶栏也能单独关闭 M-Pencil。已打开的设置页如仍显示旧值，请重新进入。
- Drawing Tablet 的 Pen 页可调压力曲线。用「试笔」对比轻压和重压。切换到相对模式后，抬笔再落下会从上次位置继续移动。
- Display 页可设笔的有效区域和屏幕映射区域。要修改 Mapped Area，先在 Map to screen 中选择固定输出 WL-0。只有一个横屏输出，映射到整个工作区也使用这块屏幕。超出映射范围的坐标限制在边界。
- 设置保存在桌面的 `~/.config/estoile-input.json`。顶栏「全部启用」保留压感和区域设置。KDE 的 Defaults 用于恢复默认曲线和区域。当前未接入 libwacom 硬件信息、数位板快捷键、旋转校准和硬件压力阈值。

以下调试命令会重启应用，请先保存工作并退出。两轮共用独立的 `estoile-input-test.json`，请按顺序运行。第一轮的界面点击按英文默认窗口位置和 1920 × 1200 布局编写。

```sh
adb -s "$SERIAL" shell am instrument -w -e preview 68 -e devices yes org.celestia.estoile/.PlasmaTest
adb -s "$SERIAL" shell am instrument -w -e preview 68 -e devices reload -e scale yes org.celestia.estoile/.PlasmaTest
```

### M3f · 日用应用和 Zsh

Plasma 6.8.4 桌面使用独立的用户目录。首次安装按前面的完整安装流程执行，已有 6.8 桌面只需覆盖安装 APK 后执行下面的增量安装。先退出桌面，不要清除应用数据。宿主需有本项目的交叉编译工具链、GNU patch、tar 和 unzip。增量安装预留 2 GiB 平板空间。

```sh
tools/prepare-plasma.sh plasma68
tools/install-apps68.sh "$SERIAL"
```

- `desktop/plasma68.lock` 的 797 个底包保持不变。`desktop/apps68.lock` 增加 284 个从签名索引选出的包。安装脚本在宿主校验并解包，然后在桌面目录更新动态库、MIME、GSettings 和证书缓存。仍然不能用 APT 管理这个混合快照。
- 默认用 Dolphin 打开目录，KWrite 打开文本和常见代码，Gwenview 打开常见图片，新版镜像使用 Krita 6.0.5 打开 KRA，Firefox ESR 打开 HTML 和网页。已有 mimeapps.list 保留。Krita 6 使用 Qt 6、XWayland 和 Zink 加速画布。旧槽的 Krita 5 仍用软件画布。KWin 仍使用 Zink 和 Turnip。
- Ghostty 1.4.0 继续使用本项目的 Linux 5.4 兼容构建。终端工具有 curl、wget、git、btop、tree、ncdu、zoxide、fzf、Yazi、ya 和 fastfetch。Yazi 使用 [官方 ARM64 GNU 发行包](https://github.com/sxyazi/yazi/releases/tag/v26.9.1)。安装脚本固定 Ghostty 和 Yazi 下载摘要。
- 额外预装 Neovim（`nvim`）、FFmpeg（含 `ffprobe`）、mpv、ripgrep（`rg`）、jq 和 fd-find（`fdfind`）。KWrite 保留为默认编辑器。运行 `tests/apps68.sh "$SERIAL"` 检查 btop 交互、编辑器写入、搜索和视频编解码。测试只在临时目录写入样例，mpv 的自动化检查使用空输出。平板另行验证了 `gpu-next` 显示无声视频。
- Android 限制了全局 CPU 和网络统计。`/usr/local/bin/btop` 由 Debian btop 1.4.8 源码和 `desktop/btop-android.patch` 编译，显示内存和可见进程。进程 CPU 占比按运行时间和 CPU 核数估算。`/usr/bin/btop` 使用同一适配版。旧配置中的 CPU 和网络面板会在运行时被过滤。选择进程时也跳过单独的 CPU 重绘，避免读取受限的 `/proc/stat`。
- `celestia` 是 NativeGuest 映射的普通用户。安装了 Zsh 的环境默认使用 `/usr/bin/zsh`，可用 `getent passwd celestia` 查看。维护终端继续使用模拟 root 和 Bash。`/bin/sh` 保持 Debian 默认。三个环境各有自己的 HOME。
- `desktop/estoile.zshrc` 提供简洁提示符、Git 分支、历史记录、补全、自动建议、语法高亮、zoxide 和 fzf。Ctrl+R 搜索历史，`z` 跳转目录。不加载 Bash 脚本、Oh My Zsh 或第三方镜像环境变量。安装只在缺少 .zshrc 时创建文件。

独立 Debian 13 终端可安装下列 Debian 13 包。先初始化对应环境并退出会话。这里仅安装 Zsh 及其配套工具。

```sh
tools/install-zsh.sh "$SERIAL" terminal
```

调试命令会重启应用。第一轮通过 KDE 打开样例文件和应用，第二轮用临时 PNG 回放笔迹、撤销并向 example.org 发起 HTTPS 请求。截图和日志保存在应用私有的 cache/plasma68 中。核对应用画面时请同时查看截图，测试进程退出码只表示调试脚本完成。

```sh
adb -s "$SERIAL" shell am instrument -w -e preview 68 -e apps yes org.celestia.estoile/.PlasmaTest
adb -s "$SERIAL" shell am instrument -w -e preview 68 -e apps krita org.celestia.estoile/.PlasmaTest
```

### 外接鼠标和键盘

0.15.3-dev 的 Plasma 桌面在单窗口前台发现外接鼠标时自动请求 Android 指针捕获。此时 Linux 光标限制在桌面内，从 0.23 起，展开工具条时释放 Android 指针，收起时恢复捕获。失焦、暂停或断开鼠标时释放捕获。部分系统在未捕获时会将滚轮改写成光标移动，把中键改写成返回。捕获期间，虚拟键盘发出的非虚拟硬键 Back 也会按中键处理。滚轮只发送 Wayland 轴事件，左右中三键分别跟踪按下和释放。

Plasma 6.8 已启用 KWin 全局快捷键。若 Android 拦截 Win，点「输入设备」勾选「右 Ctrl 作为 Super」并应用。此选项默认关闭，开启后左 Ctrl 仍可正常使用。物理键盘优先使用 Linux 扫描码，缺少扫描码时回退到常用 Android 键码。键盘布局和长按重复由 Linux 会话处理。Android 拦截的系统快捷键可能无法传入桌面。窗口失焦、应用暂停或键盘断连时释放按键。

保存工作并退出桌面后可运行以下回归测试。无线调试时，SERIAL 使用 adb devices 列出的无线设备地址。

```sh
adb -s "$SERIAL" shell am instrument -w org.celestia.estoile/.PeripheralTest
```

测试在实际 Android Activity 和 Plasma 6.8.4 会话中合成 Android 输入事件，检查桌面 Surface 的隐藏指针设置、Qt Quick 文本框中的 Ctrl+A、Shift、字母、数字、标点、退格、回车和向上滚轮。捕获时使用根布局的 dispatchCapturedPointerEvent 和 Activity 的 dispatchTrackballEvent 接收相对鼠标，避免未处理的移动被 Android 转为方向键。测试从窗口根节点和轨迹球入口分别发送相对移动，再从根节点发送滚轮和中键，检查 Qt 中的位置、滚动方向和点击。普通鼠标测试故意偏移滚轮坐标，检查 Qt 接收滚动时的指针位置，并验证鼠标来源的 Android Back 能触发 Qt 中键点击。最后合成一次 Super，在应用私有缓存 `plasma68/peripheral.png` 保存桌面画面，供人工确认启动器是否打开。实体键鼠还需要单独验证 Android 的事件分发。
