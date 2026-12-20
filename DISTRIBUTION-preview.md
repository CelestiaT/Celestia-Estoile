# Celestia-Estoile 0.28.0-preview · 同型号内测

本阶段将免 root、免 PRoot 的横屏 Plasma 桌面整理成完整离线系统包。适用华为 DBY2-W00、Snapdragon 888、Adreno 660，要求固件指纹完全匹配 `HUAWEI/DBY2-W00/HWDBY2:12/HUAWEIDBY2-W00/104.2.0.252C00:user/release-keys`。安装时需要 Linux 电脑、Bash、GNU coreutils 和 adb，日常使用可断开电脑。此包使用调试签名和 run-as，仅供可信设备内测。

## 阶段成果

- Debian Sid ARM64 固定快照 20261218T140000Z，Plasma/KWin 6.8.4 Wayland。原生客体进程经 NativeGuest 运行，Android 应用内的外层合成器显示嵌套桌面。root 入口管理运行环境，不提供 Android root。
- 横屏全屏、默认 2100 × 1380、触控和 M-Pencil、外接键鼠、应用键盘及 Plasma Keyboard。双击左上角打开工具条。保留系统边缘手势。文件共享和剪贴板按设备授权。
- 常用工具包括 Firefox ESR、Dolphin、KWrite、Gwenview、Ghostty、Konsole、Zsh、Fcitx 5 拼音、Git、Neovim、FFmpeg、mpv。附带固定 APT 索引与 Flatpak 用户安装支持。Flatpak 兼容层不能提供标准 Linux 沙箱隔离，请只安装信任的软件。
- Krita 和 krita-data 均为 Debian ARM64 1:6.0.5+dfsg-1。菜单与终端的 krita 使用 XWayland、Zink、Turnip。仅 Krita 使用这套图形参数。保留独立的 estoile-krita6 配置和资源目录，无 PyQt6 脚本支持。直接调用 /usr/bin/krita 会跳过 GPU 启动脚本。首次启动需要建立笔刷数据库。此版本未预装 WPS、Wine 或 Steam。
- 已安装的旧系统不会因更新 APK 被覆盖。新归档不含用户 HOME 数据、设备机器标识、软件许可状态或已下载的 Flathub 应用。完整文件清单见 files.sha256，包版本见 installed-project。

## 在空白设备安装

校验从可信渠道收到的外层 tar 摘要，再解包。SHA256SUMS 用于检测损坏，不能替代发行签名。设备需有至少 7 GiB 空闲空间。在平板上开启 USB 调试并授权电脑，解锁并保持亮屏。解包后进入目录执行以下命令。

```sh
sha256sum -c SHA256SUMS
adb devices
bash install-preview.sh '替换成设备序列号'
```

安装程序检查型号对应的系统指纹、剩余空间与已有安装，安装 APK，在独立槽内解包并核对普通文件，检查 APT 与 Flathub，再自动打开 Plasma 和 Krita，用临时图片测试双指缩放。请等待输出 Verified 后再打开应用选择 celestia。测试失败时不发布 daily。请保留日志和槽名，不要清除旧应用数据。仅在确认是没有个人数据的全新失败安装时，才可卸载这次安装的应用并重试。

开发者可以在 APK 字节完全一致的设备上追加 `--stage-only` 测试新槽，操作前必须保存工作并退出桌面。此模式不切换 daily，不导入原用户数据。调试管理页可看到新槽。测试会重启应用，每次执行都会再创建一个独立槽。

## 构建和验收

沿用仓库 M4-Plan.md 中的离线 core 与 integrated 主机构建。M4 基线锁保留历史包，tools/m4-image.sh 从该空白系统复制独立目录，用 APT 和四份附加锁升级 Krita、加入 QuaZip、Konsole、Flatpak、拼音及快照工具。只交付升级后的完整树，排除 packages、project 和临时目录。不要直接发布基线。运行前设置 QEMU_AARCH64，并确认四组 ARM64 软件包已缓存或镜像仍可下载。

```sh
./gradlew --offline assembleDebug
tools/m4-image.sh "$CORE" "$INTEGRATED"
tools/pack-preview.sh "$IMAGE"
```

CORE 和 INTEGRATED 分别是已配置的核心 root 目录和已集成的 M4 桌面构建目录。IMAGE 使用 m4-image.sh 打印的新 desktop.XXXXXXXX 目录。产物在 build/distribution 下，分发 .tar 与对应的 .tar.sha256 文件。

参考仓库 DroidDeck effe93d04 的 LinuxRuntimeInstaller、DesktopCatalog、tools/packs/build.sh 和构建校验流程。沿用独立归档、摘要核对、暂存和失败保留旧系统的原则。这里采用 adb 向独立槽传输完整归档，链接在普通文件之后重建，复用数必须为零。调试程序从 .desktop 入口检测实际画布变化和 Adreno 渲染器，发布点为 files/m4/daily。旧设备 HOME 迁移仍按独立备份流程处理。

## 本次验证范围

2026-12-20 在 DBY2-W00 上完成同机独立新槽的完整解包、普通文件 SHA-256 校验、APT 检查、Flathub 用户源注册和 Plasma 首启。1196 个包已配置。Krita 6 从桌面文件启动，日志确认 xcb 和 Turnip Adreno 660。对 3508 × 2480 临时图片注入双指缩放及旋转，截图宽度为 1368 → 772 → 1400 像素。原先独立安装的同版 GPU 方案已经过用户实测。本次没有在第二台空白设备执行安装和发布，也没有在新槽复测实际笔压。

## 正式发行前

以下是后续目标。内测包尚未实现免电脑首装、正式签名、应用内恢复或跨版本自动迁移。公开发布前需完成许可清点、对应源码和通知，以及第二台空白设备验收。

## 建议交付

- 固定签名的 release APK，包含安装器、可信清单验证公钥、宿主程序和资源。保留签名密钥的离线备份。开发版到正式版如果签名不同，应先通过导出和还原测试，再考虑替换安装。
- 独立完整的 ARM64 系统归档及签名清单，可一起放入一个安装文件。记录系统版本、APK 支持范围、硬件和 Android 构建、文件大小、展开空间、文件类型、权限、摘要与链接关系。由锁定的构建目录生成，禁止依赖已有设备。将固定 Sid 索引、Fcitx、Konsole 和 Flatpak 部署步骤纳入构建或首次初始化。
- 分发前清点组件及素材的再分发许可、对应源码和通知。系统归档排除测试软件、WPS 二进制文件、个人 HOME、授权凭据、机器标识、私人 APT 配置、缓存、日志与套接字。

## 首次安装与更新

1. 用户安装 APK，在启动器内通过系统文件选择器选取归档。先检查硬件、ABI、系统版本、剩余空间、签名与兼容范围。
2. 流式解压到应用私有的临时候选目录。拒绝绝对路径、路径穿越、写入链接目标、设备文件和超出清单限制的内容。分开处理目录、常规文件和链接。保留可执行权限，按本机实际私有路径重建链接。
3. 生成本机 machine-id、用户配置和运行目录。按目标设备实际 UID 初始化环境。文件共享权限由本机用户重新选择。
   WPS 365 由用户通过 Flathub 按需安装。需另计运行时和 WPS 下载、解包空间。不打包用户许可状态。
4. 为正式版加入受信任安装器的候选验证入口，复用 DesktopSlots 的校验和启动健康检查。通过后原子发布 daily。断电、空间不足或首帧失败时保留旧槽，不覆盖 HOME。
5. APK 和系统分别更新，显式检查兼容范围。迁移前停止桌面并检查 APT 待恢复状态。用户自行安装的软件和 HOME 要有独立迁移与恢复策略。
6. 在第二台空白设备上离线验收首次安装、重启、损坏归档、空间不足、更新回滚，以及真实的输入、图形、APT、Flatpak 和 X11 窗口。
