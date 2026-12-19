# 0.24.0 ARM64 应用验证

DBY2-W00，固定 Sid，Plasma 6.8.4，2100 × 1380。测试在日用系统之外的完整副本中进行，使用空白 HOME。调试版 PackageSessionTest 通过 candidate 参数打开带 pkgtest 目录的已部署副本，保留原日用选择。该副本仍共用 Android 应用 UID，不能提供安全隔离。以下软件、依赖、实验库均不随 APK 和基础镜像发布。测试结束后释放副本空间。

## Blender 5.1.0 ae6d847d66fa

使用新提供的 aarch64.tar.gz。解压后在二进制所在目录执行以下命令。后台打印 (5, 1, 0) 与 3，Vulkan 窗口越过欢迎页，显示默认立方体，进程加载了 libvulkan 和 Turnip。另一次 Zink OpenGL 测试窗口黑屏，两个测试的初始窗口尺寸不同。没有验证复杂渲染或 GPU 计算。

```sh
./blender --background --factory-startup --python-expr 'import bpy; print(bpy.app.version, len(bpy.context.scene.objects))'
VK_DRIVER_FILES=/usr/lib/turnip.json VK_ICD_FILENAMES=/usr/lib/turnip.json XDG_SESSION_TYPE=wayland XDG_CURRENT_DESKTOP=KDE ./blender --factory-startup -p 20 20 1360 840 --gpu-backend vulkan
```

## Obsidian 1.15.1

参考仓库 DroidDeck effe93d04 的 AppImageManager、droiddeck-appimage-exec、droiddeck-appimage-run 与 test_appimage_run.py。ARM64 AppImage 的自解包入口被 glibc 拒绝，提示 ELF file ABI version invalid。对这一份镜像从 SquashFS 魔数和版本定位偏移，用 squashfs-tools 解包。其他版本需重新测偏移。

```sh
unsquashfs -offset 197808 Obsidian-1.15.1-arm64.AppImage
cd squashfs-root
APPDIR="$PWD" ARGV0=Obsidian-1.15.1-arm64.AppImage XDG_SESSION_TYPE=wayland ./AppRun --ozone-platform=wayland
```

Quick start 能创建测试库并显示 Welcome 和关系图。日志报告 WebGL1 被禁用。AppRun 在用户命名空间不可用时可能自动关闭 Chromium 沙箱。仅测试空白库，未授权第三方插件或同步服务。

## WPS Office 12.1.2.25882 ARM64

在测试副本通过 sudo apt --no-install-recommends --no-remove -y install ./wps-office_*.deb 安装。提前准备 libglu1-mesa、bsdextrautils、xdg-utils，另建议提供 binutils。实测首次 postinst 缺少 hexdump，临时补齐 hexdump 和 xdg 工具后 sudo apt recover 仅计划配置 WPS，执行 sudo apt recover apply 后 dpkg-query 显示 install ok installed，dpkg --audit 无输出。仍有 readelf 缺失和 systemd 不可用警告。

包内 Qt 只提供 xcb。以用户身份在同一 Wayland 会话内启动带 MIT-MAGIC-COOKIE-1 认证、禁用 TCP 的独立 Xwayland :81 -shm -geometry 1440x900 -decorate。系统 Fontconfig 需要 FT_Done_MM_Var，WPS 内置 FreeType 缺符号。仅对测试进程将系统 libfreetype.so.6 和 libm.so.6 的宿主绝对路径追加到 NativeGuest 的 LD_PRELOAD，保留原钩子。设置 DISPLAY、XAUTHORITY、QT_QPA_PLATFORM=xcb、独立 TMPDIR，使用 /opt/kingsoft/wps-office/office6/wps /prometheus 打开测试文件。能显示许可页和主窗口。用户自行接受协议后，RTF 和空白 DOCX 均触发 std::range_error，日志为 wstring_convert::to_bytes，编辑不可用。更换语言环境及 C++ 库仍复现。

## Flatseal 2.4.1

以下记录保留 0.24.0 的故障复现步骤。0.25.0 日用部署和测试结果见 [Flatpak](FLATPAK.md)。

本轮只在临时副本安装 Flatpak 1.18.6、Flathub 用户级远端和 Flatseal。清理副本后日用系统没有 flatpak 命令。下列命令要求已准备测试副本、仓库描述文件和 GuestNameService，不能直接在日用 Ghostty 中复现。

对照 DroidDeck effe93d04，flatpak.md 主要描述 PRoot，实际 droiddeck-session 和 droiddeck-flatpak-run 通过 FLATPAK_BWRAP 指定 droiddeck-bwrap。无需重新映射时它可直接执行，否则把挂载、文件描述符和启动请求交给 Android 的 BwrapSpawner。在 NativeGuest 会话中，run 先尝试 nativeLaunch，检查运行时兼容性并为子进程构造独立的根目录和绑定映射。原生路径不可用或父会话使用 PRoot 时才走 PRoot。未采集用户的 DroidDeck 启动日志，无法断定其实际分支。

Estoile 测试仅复用 Flathub 仓库描述文件，保留签名检查，未移植上述启动链。安装触发器的 bwrap 报错和运行时的 mkdirat 报错是两个观测点，后者还需独立定位。免 proot 适配应对照 BwrapSpawner.nativeLaunch，明确报告不兼容的运行时。

原版 libglnx 在安装 GNOME 50 运行时时报告 statx 缺少挂载 ID。测试库只对有效文件描述符的 AT_EMPTY_PATH 查询从 /proc/self/fdinfo 读取内核挂载 ID，保留其他查询结果。主机完成 tools/runtime.sh 交叉工具链准备后构建，将输出放入测试副本 /pkgtest。

```sh
PATH="$PWD/build/cross/usr/bin:$PATH" LD_LIBRARY_PATH="$PWD/build/cross/usr/lib/x86_64-linux-gnu" guest-gcc -shared -fPIC -O2 -fno-delete-null-pointer-checks -Wl,-z,max-page-size=16384 tests/flatpak-mount-id.c -ldl -o build/mount-id.so
```

在副本的 celestia 会话内执行。使用 --no-related 控制额外下载量。

```sh
flatpak remote-add --user --if-not-exists flathub /pkgtest/flathub.flatpakrepo
LD_PRELOAD="$LD_PRELOAD:$DDNATV_ROOT/pkgtest/mount-id.so" flatpak --user install -y --noninteractive --no-related flathub com.github.tchx84.Flatseal
flatpak info --user com.github.tchx84.Flatseal
flatpak --user run com.github.tchx84.Flatseal
```

info 确认来源 flathub、安装范围 user、架构 aarch64。安装触发器中的 bwrap 不能访问 /proc/sys/kernel/overflowuid。run 在 mkdirat(home) 报只读文件系统，未进入 GUI。
