# M5 · Celestia-Estoile 0.30.4 本地分发

[平板安装和换机](INSTALL.md) · [旧版 ADB 内测记录](DISTRIBUTION-preview.md)

面向两台相同固件的 DBY2-W00，个人使用优先。无需下载服务、云账号、ADB 安装器或在线升级。公开源码供社区尝试。正式 APK 采用个人签名，旧的 Debian 13 独立终端、Termux 依赖、调试组件和测试镜像仅在开发构建中使用。

## 与 DroidDeck 的对照

参照本地 DroidDeck `effe93d04` 的 DesktopCatalog、LinuxRuntimeInstaller 和 tools/packs/build.sh。原实现从目录选择组件包，下载或复用归档，校验后在独立路径展开，普通文件先于链接，成功后切换目录，失败时可保留旧系统。

- 沿用归档与宿主分离、互斥安装、临时文件、校验后解包和保留上个系统的方式。只需要一份完整 Sid ARM64 系统。取消目录服务、联网下载、游戏组件与多种硬件选项。
- r2 沿用相同 Sid 快照，更新 usr/local/share/estoile/zshrc 和 estoile-tools.md5sums。签名 APK 在 SystemStore 固定长度、SHA-256 和固件指纹，单独收到的新镜像需要对应的 APK。主机检查路径、目录、重复项、链接顺序、特殊文件、用户状态和启动文件。设备通过系统选择器只读本地 URI，限长复制到私有 image.part，核对完整摘要后再把同一份副本送入系统 tar。此路径只接受已审计的精确字节，不能用来解压任意外部 tar。
- 由前台服务执行，退出桌面后维护。Android 选择器返回的 URI 仅用于当前操作，进程被杀后重选。解包、校验启动文件、生成 machine-id、首次注册本地 Flathub 用户源后才更新系统记录。APT 和 Flatpak 后续由用户操作。

## 数据位置和故障边界

以下路径相对于应用私有 files。Android 和客体之间依然使用 NativeGuest 映射，不需要内核挂载。

| 路径 | 用途 |
| --- | --- |
| installation/image.part、systems/.installing | 本次镜像和未发布的系统。下次重试时清理 |
| systems/desktop.XXXXXXXX | 独立可写的系统及其 dpkg 数据库 |
| systems/current | AtomicFile 记录当前和可选备用系统编号 |
| sid-selection | 启动中和已经通过桌面健康检查的编号 |
| users/celestia | 两套系统共用的 /home/celestia |
| users/.restoring、users/.before-restore | HOME 校验暂存及重命名期间的原目录 |

安装完成会选中新系统。首次桌面健康检查在用户登录时执行。若启动未完成，显示重试提示，用户可在维护页手动切换。已有两套系统时，需成功启动当前系统才能再次替换备用系统。切换会校验目标启动文件。两个槽共享 HOME，回退无法撤销应用写入的用户数据。不能依赖双槽替代离机备份。强杀发生在目录改名与记录发布之间时，可能遗留未引用的目录。

HOME 备份使用 gzip 流、带类型的相对路径记录和尾部 SHA-256。恢复时先校验内容，再创建允许的相对链接，最后交换目录。中断时若缺少 HOME，启动器尝试恢复改名前保留的目录。只适用于可信备份。跨系统不自动重放 APT 安装，也不自动迁移旧调试版。

## 本机构建

请先准备 [DroidDeck 与音频模块构建输入](AUDIO.md#构建输入)。需要已准备的 Android SDK、Gradle、交叉编译和 M4 构建输入。0.28 内测包的旧镜像缺少新版 Zsh 绑定，不能直接作为 r2 输入。重新生成时请参阅 [完整树构建](DISTRIBUTION-preview.md#构建和验收) 中的 m4-image.sh。仅使用已审计、无复用文件的完整 delta.tar.gz 和同批 installed-project。新归档的长度和摘要如有变化，重新审计，更新 SystemStore 对应常量并重新构建签名。启动组件变动时同步审核 sid-boot.sha256 和回退兼容性。

```sh
python3 tests/local-image.py
python3 tools/check-local-image.py "$IMAGE/delta.tar.gz"
./gradlew --offline :app:assembleRelease
# ESTOILE_KEYSTORE 指向本机密钥库，ESTOILE_ALIAS 指定别名。按提示输入密码。
tools/sign-local.sh
tools/pack-local.sh "$IMAGE/delta.tar.gz" "$IMAGE/installed-project"
```

输出目录为 `build/distribution/Celestia-Estoile-0.30.4/`。不要把密钥库、密钥备份、口令、个人备份或测试设备目录加入版本库。更换签名会影响覆盖更新。公开发布二进制前还需核对各项授权、对应源码和通知。

## 2026-12-20 验收

- 主机检查完整镜像，72,404 个普通文件，29,434 个链接，普通文件合计 3,328,372,727 字节。检查 APK 签名、启动文件清单、架构和分发目录摘要。
- 旧版首发测试在一台 DBY2-W00 上卸载调试版，使用正式签名构建从 Android 文件选择器导入。实测拒绝损坏文件、解压中强停后重试、Plasma 登录、菜单启动 Krita 6、Ghostty 检查用户 Flathub 和 sudo apt check。通过真实维护页导出及恢复测试 HOME，重装到第二个槽，覆盖更新 APK，手动切回，Dolphin 两次都显示同一个测试目录。最终清空测试数据，重装单系统并验证登录。
- 尚未实测第二台设备、存储耗尽、突然断电、跨不同镜像版本回退、大量个人文件及 Flatpak 应用迁移。此次未重新做人手笔压和多指体验测试。
