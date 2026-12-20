# M4.2 用户级 Flatpak

0.25.0-dev 在受管理的 Sid ARM64 桌面支持用户级 Flatpak。用 celestia 在 Ghostty 或 Konsole 中执行。首次安装应用还会下载共享运行时，建议预留数 GB。

```sh
command -v flatpak
flatpak --version
flatpak remotes --user
flatpak install --user flathub com.github.tchx84.Flatseal
flatpak run com.github.tchx84.Flatseal
flatpak update --user com.github.tchx84.Flatseal
flatpak uninstall --user com.github.tchx84.Flatseal
```

**只安装可信软件。** Android 仍以应用 UID 运行所有这些进程。NativeGuest 用路径映射模拟挂载，没有独立的内核命名空间、只读挂载或标准 bubblewrap 的安全隔离。Flatseal 能查看和修改 Flatpak 权限记录，不能保证强制限制网络或文件访问。Flathub 及其应用更新与固定的 Debian 快照分别管理。

## 部署

完成 M4.1 快照和 APT 索引部署后退出桌面。安装对应调试 APK，再对目标槽运行以下命令。新安装的 APK 没有内置 Sid 软件包。

```sh
tools/m4-preload.sh "$SERIAL" "$SLOT" flatpak
```

- desktop/m4-flatpak.lock 固定了 29 个包的路径与 SHA256。使用 APT 安装 Flatpak、GTK Portal 及 PyGObject，保留 GPG 验证。当前快照的 KDE Portal 依赖 Plasma 6.7，与 6.8 冲突。使用 GTK 后端。
- 配置 celestia 的 Flathub 用户仓库，保留同名已有配置。桌面关闭时 Android DNS 服务尚未启动，可能提示额外元数据下载失败。进入 Plasma 后用 `flatpak remote-info --user flathub com.github.tchx84.Flatseal` 验证在线访问。
- 首次进入后命令应解析到 /usr/local/bin/flatpak。直接调用 /usr/bin/flatpak 会跳过兼容层。菜单和 D-Bus 启动项由 FLATPAK_BINARY 在安装时生成。旧版测试导出若指向 /usr/bin/flatpak，可在新环境重新安装对应应用。
- 启动失败时先确认运行时是 aarch64，且 glibc 可加载 NativeGuest。没有 PRoot、FEX、x86 模拟或通用静态程序回退。按需安装的 GL 扩展、嵌套沙箱、依赖 systemd 和仅支持 X11 的程序需要单独验证。

## 对照和故障回归

对照仓库内 DroidDeck effe93d04ebfa3d873c627a6f2c28f0870ceb266 的 SessionFiles、SessionService、FlatpakManager、droiddeck-session、droiddeck-flatpak-setup、droiddeck-flatpak、droiddeck-flatpak-run、droiddeck-bwrap、BwrapSpawner、ElfRunpath、droiddeck-documents 和配套测试。脚本与 Kotlin 移植部分沿用 GPLv3。采用用户仓库、导出目录、代理、原生运行时启动与文件描述符交接。保留 Sid 的 APT、CLI、Wayland 与已有会话总线，不启动商店、游戏环境或独立系统总线。

| 旧入口和现象 | 处理及验收 |
| --- | --- |
| 安装 GNOME 50 时 statx 缺少挂载 ID | 仅给 Flatpak 命令链加载兼容库。AT_EMPTY_PATH 查询从 fdinfo 读取内核挂载 ID。旧验证见 PACKAGE-TESTS.md。 |
| 运行时报 mkdirat(home) 只读 | libglnx 直接调用 SYS_open_tree 打开 Android 根。返回 ENOSYS 触发其自身的 openat 路径，在 HOME 下正确建立 .var/app。 |
| bwrap 无法读取 overflowuid | 仅通过 FLATPAK_BWRAP 指向兼容程序。解析参数 FD、保留共享锁，简单请求本地执行。重映射请求由同 UID 套接字交给 FlatpakSpawner，按需用 SCM_RIGHTS 传递 FD。 |
| ldconfig 后应用退出 159 | 首次启动和后续 exec 都使用临时适配的 glibc 与 loader，不改 OSTree 对象。进程退出时回传状态并清理目录，断开时终止子进程。 |
| 代理套接字路径长达 108 字节 | Flatpak 使用 /run/fp，链接回会话的 Wayland、总线、音频与 .flatpak 实例信息。代理的 .flatpak-info 存于私有会话目录，下次启动清理。 |
| Plasma 能搜索却不能启动 | 同时加载用户导出的 applications 和 dbus-1/services。用实际菜单搜索并点击，确认 D-Bus 成功激活且窗口可操作。 |
| FUSE 文档挂载失败 | 沿用 DroidDeck 的就地文档服务，只允许交还已可访问的文件。没有持久文档挂载，GetMountPoint 仍可能记录 No document store mount。 |

在独立槽的 Ghostty 中可用 sh 执行 tests/flatpak-session.sh 重测安装、运行时、导出和窗口。本地 tools/verify.sh 验证 APK 资产、参数 FD、UID、映射和锁。DroidDeck 的 test_documents.py 将 SCRIPT 指向本仓库 app/src/main/assets/flatpak/estoile-documents 后，临时 D-Bus 下 11 项通过。

DBY2-W00 独立测试槽实测 Flatpak 1.18.6、GNOME 50、Flatseal 2.4.1。测试安装加 --no-related 控制下载量。Ghostty 中卸载、重新安装、检查更新、启动通过，远端没有可用更新。重启后从菜单打开并切换网络权限，flatpak override --user --show 能读回 shared=network，恢复原值后卸载。测试应用不加入日用预装。

## 0.26.0-dev 的 XWayland 与 WPS 365

参考上述 DroidDeck 版本的 droiddeck-desktop、droiddeck-session、droiddeck-flatpak-run、droiddeck-bwrap 和 desktop-kde 构建路径。DroidDeck 使用 startplasma-wayland，让 kwin_wayland_wrapper 准备显示和监听描述符。Estoile 直接启动 KWin，需要保留既有的 Adreno 660、手写笔和嵌套 Wayland 入口。按 KWin 6.8.4 的 kwin_wrapper.cpp、main_wayland.cpp 和 xwaylandlauncher.cpp 补齐交接。

当受管理的桌面有 /usr/bin/Xwayland 时，x11-launch 在载入 NativeGuest 前绑定抽象和文件套接字，交给 KWin 按需启动和管理 Xwayland。每次会话使用新的显示号和私有 Xauthority，关闭 TCP。Xwayland 使用共享内存，未验证 X11 硬件加速。会话结束时清理凭据和本次监听路径。Wayland 应用继续使用原有图形路径。

在桌面终端运行 python3 tests/x11-session.py 可验证 Xlib 连接、KWin 窗口管理器属性和无凭据拒绝。使用 QT_QPA_PLATFORM=xcb kwrite 验证实际窗口。在独立测试槽中执行以下命令，另外从 Plasma 菜单打开 WPS Office。

```sh
flatpak install --user --no-related flathub cn.wps.wps_365
bash tests/wps-session.sh
```

2026-12-19，DBY2-W00，Flathub aarch64/stable，提交 a99622b91a2f086d43971afe6c27b5b774d70d0ab0ac6802e40f6dcbdd17e57c。Freedesktop 26.08 和约 798 MB 的额外 deb 安装成功。入口 wps 是指向 wps_runner 的绝对链接。按应用 ID 和入口名限定兼容处理，在 Bash 中保留原始 $0 和文档参数，避免找不到 wps 或分派到错误组件。

菜单启动后出现 wpsoffice 和 promecefpluginhost 进程，未出现可操作的编辑窗口。厂商脚本会返回 0。分别从调试终端和 Ghostty 直接运行 office6/wps /prometheus，在 libkccservice.so +0xe7a98 捕获 SIGSEGV，退出码 139。尚未确定崩溃根因，不能据此判断其他版本。WPS 仅在测试槽安装。

本轮设备回归通过 X11 鉴权及拒绝无凭据连接。测试槽中强制 KWrite 使用 xcb，打开临时文档，通过 ADB 输入 X11input，点保存后从磁盘读回相同内容。Ghostty 中短管道断开后下一条 Flatpak 命令成功。日用槽冷启动后重新验证窗口管理器属性和鉴权。外接键鼠体验、X11 中文输入和图形性能未实测。

本地 tests/x11-launch.py 需要允许 Linux 抽象 Unix 套接字，通过人为占用初始化路径验证失败回退及资源所有权，随后检查三个监听描述符均传给新进程。只验证交接，不启动真实 KWin。

## WPS 365

从 0.26.3-dev 起，WPS 365 按需安装。启动 Plasma 不再触发下载，旧版已安装的 WPS 和用户数据保留。已部署 Flatpak 和 Flathub 的桌面可以直接在终端安装，无需手动配置兼容库或套接字路径。版本随 Flathub 变化，独立于 Debian 快照。建议预留 7 GiB 用于下载和解包。

首次启动需自行阅读和决定是否接受协议。建议先把文档副本放到 ~/Documents，从 WPS 内打开。安装或重装时可执行以下命令。

```sh
flatpak install --user --no-related flathub cn.wps.wps_365
flatpak run cn.wps.wps_365
```

2026-12-20 在同一 DBY2-W00、同一 Flathub 提交和全新测试 HOME 复测。三个问题可以分别复现。

- 菜单启动时 libkccservice.so 调用 if_nameindex，随后直接访问返回值。原始探针在 Sid 和 Freedesktop 26.08 中都返回 NULL 和 EACCES。对照 DroidDeck effe93d04 的 LinuxNetworkLinkComponent、BwrapSpawner.preload、tools/linuxfs/preload/netif.c 和 BwrapSpawnerTest。上游有网络快照、动态更新、预载和释放逻辑，是否进入具体应用取决于启动分支和运行时 ABI。Estoile 走 env -i，仅在 WPS 的 wps_runner 别名入口追加兼容库，保留 NativeGuest。仅在 EACCES 或 EPERM 时提供 lo，沿用 glibc 的 if_freenameindex，不模拟外网地址或 MAC，不改变网络访问权限。
- 没有 user-dirs.dirs 时，Flatpak 不会把 xdg-documents 映射进来，即使 ~/Documents 已存在。仅在缺少配置时为 WPS 初始化 Documents，保留已有用户设置。已有自定义文件但未定义 XDG_DOCUMENTS_DIR 时需自行配置。
- 打开 DOCX 时，Qt 在临时目录 bind，rename 到 kprometheus.* 后，子进程 connect 返回 ENOENT。对照 NativeGuest hook/setup.c 和 hook/sockets.c，长路径在 bind 和 connect 时使用缩短的套接字名，普通 rename 使用原路径。给 WPS 单独映射短目录 /tmp/wps 到应用视图的 /tmp 并设置 TMPDIR=/tmp，保留嵌套 X11 挂载。其他应用不变。

回归可在独立槽中将 tests/wps-ifaces.c 用 guest-gcc 编译到 /pkgtest/wps-ifaces，并把 APK 内 assets/estoile-wps-net.so 放到 /pkgtest，再运行 tests/wps-session.sh。主机 tests/wps-net.sh 模拟成功、权限拒绝和内存不足。真机验收需从 Plasma 菜单打开 WPS，加载 LibreOffice 生成的 DOCX，编辑、保存、检查 ZIP 内 word/document.xml，然后退出并重新打开。本次在测试副本中完成菜单启动、协议页、编辑和保存。重启应用后从最近文档打开、继续编辑并保存，解压检查和独立 LibreOffice 读回都包含 xyz123。ADB 快速批量输入 EstoileRoundTrip 曾得到 EstoileRodddTrip，逐键输入正确。未验证实体键盘、中文、云服务、复杂排版和其他 Office 格式。

0.26.2-dev 日用槽实测自动下载、安装标记、ARM64 引用及提交号核对通过。Plasma 菜单可搜索 WPS Office、表格、演示和 PDF。日用 HOME 独立打开首次许可页，没有复制测试副本的许可状态。

## 0.30.0 现场记录 · WPS 365 安装时监听服务不可用（待修复）

2026-12-20，DBY2-W00，Flathub aarch64/stable 提交 a99622b9。Ghostty 中普通安装和指定 --user 均在下载完成后报 `apply_extra script failed, exit status 256`。用 `flatpak install -v --user --no-related flathub cn.wps.wps_365` 复现，内部错误为 `bwrap: Estoile is not answering ([Errno 111] Connection refused)`。Android 进程仍在，但 /proc/net/unix 无 @org.celestia.estoile.bwrap，线程列表也没有 flatpak-listene。XDG_DATA_DIRS 提示与本次失败无关。仅检查 flatpak remotes 和 APT 无法发现此问题。

临时处理为保存工作、结束 Plasma 并重新进入。此次同一 Android 进程内监听恢复，重试后 bsdtar 解包成功，WPS 显示许可窗口。无需卸载系统。重试可能再次下载约 800 MB。

监听为何消失尚未证实。对照 DroidDeck effe93d04 的 App.kt、BwrapSpawner.kt 和会话入口，上游进程级监听，Estoile 由 KWinSession.prepareFlatpak 创建并在 stopChildren 关闭。后续先记录初始化异常、accept 退出、关闭时序及地址占用，连续重进桌面复现。候选方案为进程级监听与当前会话映射分离、异常退出后重建、启动前探活。保留同 UID 校验，关闭会话时清理旧连接，切槽后禁止复用旧 root 和绑定。回归需覆盖冷启动、重复退出重进、后台恢复、换槽、真实 apply_extra 及菜单启动。

0.30.2 暂缓改动，等待同型号全新安装复测。代码复核发现 prepareFlatpak 的初始化异常仅记录日志，桌面仍会继续启动。accept 抛出 IOException 后监听线程会退出，正常关闭也会走到此处。若仅发生 accept 异常，仍被引用的服务器套接字可能存在。现场连套接字都消失了，优先排查未成功绑定和生命周期内提前关闭。目前不能确认出现频率或唯一原因。
