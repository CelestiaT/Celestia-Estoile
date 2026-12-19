# M3.5 双向文件共享

DBY2-W00，Android API 31，0.19.0-dev。操作指南见 [README](README.md#双向文件共享)。

## DroidDeck 对照

仓库内 DroidDeck `effe93d04`，沿以下实际路径检查实现。

- FrontEndActivity 在返回时检查 AllFilesAccess，跳转到应用专属或通用权限页。SessionPrefs 和 LinuxRuntime.sharedStorage 选择共享存储，LinuxRuntime.binds 先绑定宿主路径，保留 /root/Storage 优先级，再提供 /sdcard。NativeGuest 和 BwrapSpawner 将映射交给环境变量，runtime/nativeguest 的 setup、paths 和 env 处理前缀、反向映射、子进程和路径规范化。LinuxRuntimeSharedStorageTest 与 AllFilesAccessTest 覆盖启用、缺失及目录范围。
- AndroidManifest 以 MANAGE_DOCUMENTS 和 URI 授权注册 AppFilesProvider。文件选择器经 queryRoots、queryChildDocuments、isChildDocument、openDocument 等操作真实文件。AppFilesProviderTest 覆盖私有目录隔离、路径和删除保护。
- tools/linuxfs/overlay/usr/local/bin/droiddeck-session 在启动时调用 droiddeck-desktop-bookmarks。test_desktop_bookmarks.py 覆盖书签标记、重复运行、用户自定义项、卸载和错误 XML。

## 本项目取舍

- Android 的所有文件权限直接用系统设置控制，每次构建日用 Shell 都重新检查。只给日用副本添加 `宿主路径:/sdcard|宿主路径:宿主路径`，优先返回 /sdcard。celestia 无需 /root/Storage。DebianRuntime.prepare → KWinSession.launch → KWin、D-Bus、Plasma 及子进程继承相同环境。NativeGuest 已直通 /storage 和 /sdcard，映射开关无法充当权限边界，必须从系统设置撤权。无内核挂载或后台同步服务。
- HOME 以日用副本及授权令牌组成文档 ID。重新启用、改变隐藏策略或更换日用副本时旧 ID 不适用于新共享。维护菜单单次启动不改变导出位置。系统文件管理器不可用时回退到系统文件选择器。普通安卓文件管理器是否列出第三方提供器取决于其 SAF 支持。
- 目录逐级以 O_NOFOLLOW 打开，访问结束关闭持有的目录描述符。打开普通文件先检查类型和链接数，再截断或返回独立描述符。拒绝路径分隔符、点路径、特殊文件、符号链接和多硬链接文件。删除目录先遍历检查，遇到受保护条目则拒绝。写操作在提供器内部串行，Linux 进程与已打开的文件不受该锁控制。文件改名后旧 URI 不保证有效，用户应刷新或重新选取。搜索最多遍历 10000 项，返回 64 项。
- KWin 启动前通过客体 Python 更新 Dolphin 的 user-places.xbel。只管理带 EstoileStorage 标签的书签，保留个人条目及隐藏状态。临时文件与原文件同目录，写入后检查原内容并原子替换。解析失败保留原文件，不阻塞桌面，日志位于 cache/plasma68/places.log。Android 侧未创建 HOME 下的挂载目录或链接，M4 备份不会沿此映射收录公共存储。

## 验证步骤

先保存工作并退出桌面。仪器测试会重启应用，使用随机命名的临时目录。只在已部署日用 Sid 的调试 APK 上运行。启用共享后可以通过以下命令重复验证。

```sh
python3 tests/places.py
adb shell am instrument -w -e mode provider org.celestia.estoile/.SharingTest
adb shell am instrument -w -e mode both org.celestia.estoile/.SharingTest
adb shell am instrument -w -e mode apps org.celestia.estoile/.SharingTest
```

- `off` 只在两项均关闭时运行。验证不列出共享根且没有配置 /sdcard 映射。
- `provider` 在未启动 Plasma 时通过 ContentResolver 和 DocumentsContract 测试中文名、创建、打开、复制、改名、移动、目录删除、父子关系及路径拒绝。
- `both` 追加真实 WaylandActivity，会话内用 Python 读写 HOME 和 /sdcard/Download 的测试文件，Android 读回，另写入和核对 32 MiB 文件。检查 Dolphin 书签和实际窗口。
- `apps` 在此基础上启动 Ghostty 与 Zsh，读取公共目录中的测试文件，生成视频并让 mpv 无窗口解码。KWrite 打开公共存储中的文本，Krita 打开测试 PNG。截图在应用私有 cache/plasma68/sharing-*.png，检查最终图像，不能仅凭进程启动就判断窗口成功。华为系统删除公共图库文件时可能创建隐藏的 .hwbk，后续测试将图片和视频放在 /sdcard 下应用自己的外部缓存。测试返回码应为 -1。
- 手动验收时从「文件共享」打开系统文件管理器，确认 HOME 已显示，在其中创建测试文件夹并从 Dolphin 复核。关闭所有文件访问权限后重新启动桌面，确认原有个人书签保留。不要用真实资料测试删除或并发保存。

## 2026-12-19 真机回归

- 主机离线 assembleDebug、APK 资源、签名与 NativeGuest 检查通过。tests/places.py 验证已有书签、去重、重复运行、关闭时清理和无效 XML 保留。
- 未开启时 off 通过。用户授权两项后，在平台 DocumentsUI 的选择器与文件管理器均看到 Celestia-Estoile，系统文件管理器创建测试目录后，Linux 在 /home/celestia 确认并移除。曾复现复用下载窗口，快捷入口改用独立文档任务后，从下载页面重试成功。未确认华为文件管理器自身侧栏支持。
- 真机 provider、both、apps 通过。Android 创建中文文件，Linux 直接读写，Android 读回。确认 Dolphin 侧栏四个入口及下载目录，KWrite 窗口显示 Linux 写入的文本，Krita 窗口显示 PNG，Ghostty / Zsh 和 FFmpeg / mpv 无窗口解码通过。首次应用测试读写成功，清理公共媒体时发现华为媒体服务保留两个 .hwbk，后续调整测试目录后清理通过。未操作用户原有文档。
- Android 本身拒绝测试构造硬链接，提供器多硬链接拒绝逻辑尚未独立实测。真实撤权、换代后重新授权、异常断电与并发写入冲突仍需单独验收。测试中未撤销用户授予的系统权限。
