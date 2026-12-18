# Celestia-Estoile

面向 Snapdragon 888 / Adreno 660 的横屏 Debian 13 桌面移植。当前版本 0.1.0-dev 用于验证 ARM64 启动和笔输入，尚未集成 KDE、APT 或交互终端。详见 [移植计划](Celestia-Estoile-Plan.md)。

## 设备验证

安装 `app/build/outputs/apk/debug/app-debug.apk` 后打开 Celestia-Estoile。应用不申请网络、存储或 root 权限。左侧显示 SoC、Android API、页大小、KGSL 路径可读性和系统报告的 Vulkan 版本。后两项不能证明 Turnip 已经成功出图。

点击「验证 Debian 13 启动」。应用只解包 APK 内置的最小测试文件到私有 probe 目录，依次运行 true、Bash 读取 /etc/os-release、env -i 启动 Bash 和 id、切回 Android 应用 UID。每次测试会重新准备测试文件。失败时记录左侧输出。

右侧用主动笔试写。笔迹粗细反映压力，左侧显示原始压力、倾角、按 Slate 坐标约定分解的 X/Y 和历史采样条数。双指轻触可清空。需在目标平板确认方向与范围。该界面不验证嵌套 Wayland 的压感转发。

## 在 x86-64 Linux 上构建

已使用 Fedora 44、JDK 25、Gradle 9.1.0、AGP 9.0.1、Android SDK 36 和 Build Tools 36.0.0。需要 Python 3、curl、gpgv、GNU tar、xz、binutils、Debian archive keyring 以及交叉编译器的宿主动态库依赖。设置 ANDROID_HOME。若密钥环不在 /usr/share/keyrings 下，设置 DEBIAN_KEYRING 指向可信 Debian archive keyring。

```sh
python3 tools/fetch.py
./gradlew :app:assembleDebug
```

首次构建获取 trixie 仓库的签名索引并校验各包。构建脚本只在工作区解包工具和运行文件。当前工作区已经准备好包，可直接运行 `./gradlew --offline :app:assembleDebug`。根目录 build/debian 同时用作缓存，删除后需重新获取。tools/trixie-probe.sha256 记录首次验证的包哈希，fetch.py 重新获取的是当前仓库版本。

宿主调试工具使用 gcc 和静态链接的 qemu-aarch64。设 QEMU_AARCH64 为绝对路径，或将 qemu-aarch64 放到 PATH。当前工作区可运行以下命令。

```sh
QEMU_AARCH64="$PWD/build/usr/bin/qemu-aarch64" tools/verify.sh
```

验证脚本检查 APK 签名和文件清单，从 APK 中解出运行时，用编译后的 Kotlin 类验证 Debian glibc 兼容处理的幂等性，再执行 ARM64 子进程和身份测试。QEMU 和 tests/relay.S 只在宿主测试中使用。测试不覆盖 Android SELinux、seccomp、Surface、真实 GPU 或输入设备。

## 来源

- DroidDeck effe93d04 的 tools/nativeguest、tools/linuxfs/preload/guest_dns.h、ddexec.c 和 ElfSeccompPatch.kt。保留 [上游许可](LICENSE) 和 [NativeGuest 许可](runtime/nativeguest/LICENSE)。启动器入口改为汇编，兼容 GCC ARM64。Kotlin 包名调整为 org.celestia.estoile。上游目录中的说明仅描述原项目。
- Celestia-Slate f0c68b8 的 DrawingCanvas.kt 提供笔压归一化和倾角坐标约定。这里使用本地 MotionEvent 历史采样，无需远端 TCP 或 uinput。
- Gradle Wrapper 沿用 Celestia-Slate 的 9.1.0 配置。Debian 二进制来自官方 trixie 主仓库。调试包用于本地验证，公开分发前还需整理对应源码与各包授权。

## DBY2-W00 真机验证记录

2026-12-18，调试 APK SHA256 为 `2388408295303f87fefacd2749c3844cead57c8d63fd0928aa43d631cb3f9f38`。设备报告 SM8350 / lahaina、Adreno 660、Android 12 API 31、内核 5.4.86、4 KiB 页、横屏 2800×1840 和 360 dpi。SELinux Enforcing，Activity 主进程 Seccomp 为 2。应用报告 Vulkan 1.1。

在已安装调试包且屏幕解锁时，可用以下命令复测。命令会停止并启动此应用，按界面按钮范围操作，不清除数据。

```sh
python3 tests/device.py "$ANDROID_SERIAL" --runs 3
```

实机三次冷启动通过。Debian Bash 读取 Debian 13，env -i 子进程显示模拟 UID 0，普通模式 UID 与应用一致。测试覆盖管道写文件、POSIX 共享内存、pthread、文件路径 Unix socket 通信，以及 Debian 进程对 /dev/kgsl-3d0 的 O_RDWR 打开。尚未验证 Vulkan 设备枚举、渲染和呈现。主机 QEMU 测试也覆盖 IPC，需要允许绑定本地 Unix socket。

引入 /dev/shm 映射后曾出现 Bash 退出 126。Debian Bash 提供自己的 getenv 和 setenv，NativeGuest 在写入绑定缓存前需要先读取启动器路径。调整 runtime/nativeguest/hook/setup.c 的初始化顺序后，主机和真机都恢复正常。保留带映射的普通用户子进程测试作为回归用例。

平板报告 HUAWEI M-Pencil 3 和 huawei,ts_pen。系统声明压力范围 0～1，底层压力轴 0～16384，TiltX/Y 为 ±90°。这些是设备声明范围，用户已在目标设备上确认诊断页试写正常。嵌套 Wayland 转发仍待验证。
