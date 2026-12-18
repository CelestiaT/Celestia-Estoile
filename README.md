# Celestia-Estoile

面向 Snapdragon 888 / Adreno 660 的横屏 Debian 13 桌面移植。当前版本 0.2.0-dev 提供持久化 Debian 13 ARM64、交互式 Bash 和 APT。KDE 和 GPU 图形输出尚未集成。详见 [移植计划](Celestia-Estoile-Plan.md)。

## 使用终端

首次打开任一终端，会从 APK 内置的 Debian 官方 trixie-slim 镜像安装 78 个基础软件包的已配置文件系统。安装先写入临时目录，完成后整目录改名。持久系统在应用私有 files/trixie，普通用户家目录映射到 files/home/celestia。覆盖更新 APK 保留这些目录，卸载应用或清除应用数据会删除它们。独立的诊断按钮不会重装持久系统。

- 「打开 Debian 终端」以 celestia 身份在 /home/celestia 启动 Bash。
- 「APT 维护终端」以模拟 root 身份在 /root 启动。首次安装软件先执行 `apt update`，再执行例如 `apt install hello`。命令结束后可从普通终端运行 `hello`。终端的退出按钮会关闭会话，安装期间请等待提示符返回。
- 点按终端唤出 Android 键盘，可使用外接键盘、双指缩放和下方快捷键。剪贴板粘贴需要主动触发。
- 默认使用清华 TUNA 的 Debian 与 Debian Security HTTPS 镜像，在 /etc/apt/sources.list.d/debian.sources 中配置。保留 Debian 密钥签名和 HTTPS 证书检查。引导 CA 来自 Debian ca-certificates 包的 Mozilla 证书目录。DNS 通过应用私有 Unix socket 使用 Android 解析器。
- 此版本在 APT 内配置 `APT::Sandbox::User "root"`，因为无法切换到 _apt 的组。下载进程缺少独立 _apt 用户隔离。两种身份实际共用 Android 应用 UID，不能隔离不可信代码。需要真实内核特权、完整 systemd 或特殊硬件服务的软件未验证。

## 设备验证

安装 `app/build/outputs/apk/debug/app-debug.apk` 后打开 Celestia-Estoile。应用需要网络权限以解析域名和获取软件包，不需要共享存储权限或 Android root。左侧显示 SoC、Android API、页大小、KGSL 路径可读性和系统报告的 Vulkan 版本。后两项不能证明 Turnip 已经成功出图。

点击「验证 Debian 13 启动」。应用只解包 APK 内置的最小测试文件到私有 probe 目录，依次运行 true、Bash 读取 /etc/os-release、env -i 启动 Bash 和 id、切回 Android 应用 UID。每次测试会重新准备测试文件。失败时记录左侧输出。

右侧用主动笔试写。笔迹粗细反映压力，左侧显示原始压力、倾角、按 Slate 坐标约定分解的 X/Y 和历史采样条数。双指轻触可清空。用户已确认目标平板试写正常。该界面不验证嵌套 Wayland 的压感转发。

## 在 x86-64 Linux 上构建

已使用 Fedora 44、JDK 25、Gradle 9.1.0、AGP 9.0.1、Android SDK 36 和 Build Tools 36.0.0。需要 Python 3、skopeo、curl、gpgv、GNU tar、xz、binutils、Debian archive keyring 以及交叉编译器的宿主动态库依赖。设置 ANDROID_HOME。若密钥环不在 /usr/share/keyrings 下，设置 DEBIAN_KEYRING 指向可信 Debian archive keyring。

```sh
python3 tools/fetch.py
tools/prepare-base.sh
./gradlew :app:assembleDebug
```

tools/prepare-base.sh 下载指定摘要的 Debian ARM64 镜像、Termux 终端 AAR 和证书包，按 tools/base.sha256 校验。首次构建获取 trixie 仓库的签名索引并校验各包。构建脚本只在工作区解包工具和运行文件。当前工作区已经准备好包，可直接运行 `./gradlew --offline :app:assembleDebug`。根目录 build/debian 同时用作缓存，删除后需重新获取。tools/trixie-probe.sha256 记录首次验证的包哈希，fetch.py 重新获取的是当前仓库版本。

宿主调试工具使用 gcc 和静态链接的 qemu-aarch64。设 QEMU_AARCH64 为绝对路径，或将 qemu-aarch64 放到 PATH。当前工作区可运行以下命令。

```sh
QEMU_AARCH64="$PWD/build/usr/bin/qemu-aarch64" tools/verify.sh
```

验证脚本检查 APK 签名和文件清单，从 APK 中解出运行时，用编译后的 Kotlin 类验证 Debian glibc 兼容处理的幂等性，再执行 ARM64 子进程和身份测试。QEMU 和 tests/relay.S 只在宿主测试中使用。测试不覆盖 Android SELinux、seccomp、Surface、真实 GPU 或输入设备。

## 来源

- Termux App 0.118.0 的 [terminal-emulator 和 terminal-view](https://github.com/termux/termux-app/tree/v0.118.0)，使用 JitPack 构建产物。

- DroidDeck effe93d04 的 tools/nativeguest、tools/linuxfs/preload/guest_dns.h、ddexec.c、ElfSeccompPatch.kt 和 GuestNameService.kt。保留 [上游许可](LICENSE) 和 [NativeGuest 许可](runtime/nativeguest/LICENSE)。启动器入口改为汇编，兼容 GCC ARM64。Kotlin 包名调整为 org.celestia.estoile。上游目录中的说明仅描述原项目。
- Celestia-Slate f0c68b8 的 DrawingCanvas.kt 提供笔压归一化和倾角坐标约定。这里使用本地 MotionEvent 历史采样，无需远端 TCP 或 uinput。
- Gradle Wrapper 沿用 Celestia-Slate 的 9.1.0 配置。Debian 二进制来自官方 trixie 主仓库。调试包用于本地验证，公开分发前还需整理对应源码与各包授权。

## DBY2-W00 真机验证记录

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
