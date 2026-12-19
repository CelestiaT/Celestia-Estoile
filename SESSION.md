# M3.9 桌面会话与日用配置

## 复现与取舍

DBY2-W00 的旧版事件日志中，18:15 至 18:16 同一任务叠了三组 MainActivity 与 WaylandActivity。18:17:20 华为 iAwareF[SystemManager] 又终止了整个进程。这两个症状分别需要启动入口去重和降低后台回收概率。Android 强制停止进程、重启设备或者系统强制回收后，内存中的 Linux 进程无法原地恢复。

对照仓库 DroidDeck `effe93d04` 的 AndroidManifest、FrontEndActivity 的 ACTION_RESUME 路径、SessionActivity 的 onNewIntent、surfaceDestroyed 和 onStop，以及 SessionService 的前台通知、onTaskRemoved、停止和资源释放。沿用前台服务、非粘性启动、单会话与窗口分离。此项目的诊断模式也共用 WaylandActivity，采用 singleTop 配合对已有窗口的 CLEAR_TOP 恢复，避免跨任务强制清除调试页。DroidDeck 的普通任务移除会停止会话，这里把退出留给桌面工具条，由原有 APT 事务锁把关。

- 进入 Plasma 时 DesktopSessionService 发布常驻通知。SessionEngine 在唯一渲染线程内管理 NativeGuest、KWin、输入管道、EGL 或位图回退、D-Bus 与子进程。独立图形探针仍由窗口控制。
- 窗口失焦时暂停剪贴板同步并释放鼠标捕获。Surface 销毁后丢弃显示目标，重新创建时按代次重绑并重画。服务不在通知里暴露剪贴板或文件名。通知点按及桌面图标都经过启动器恢复入口。
- 服务使用 START_NOT_STICKY。明确退出或主进程异常结束时清理会话，未完成启动仍按原来的 Sid 记录检查。前台服务无法阻止用户强制停止或厂商清理。若 ROM 询问通知权限，允许后可以直接点按通知。

## 主题与应用

- Android 字体增加字重，备用键盘、配置弹窗、调试界面统一使用启动器配色。沿用原生 View，按 Material 3 的圆角、字号、间距和色调设计，未引入新的 UI 框架。登录与返回使用淡入淡出。
- 手指双击左上角呼出居中工具条，显示期间自动释放鼠标，收起后恢复。保留键盘和笔的输入路径。
- 对照 DroidDeck 的 KDE 布局。Plasma 6.8 的系统托盘嵌套在 Applets 下，从 0.23.2 起，新布局高度 50，关闭面板和小部件浮动，托盘 General 设置 scaleIconsToFit=false（Small）。保留已配置的桌面。仅迁移一次，旧面板备份在 ~/.config/plasma-org.kde.plasma.before-estoile-v39。图标任务管理器依次固定 Firefox、Dolphin、Ghostty、KWrite。
- fastfetch 2.71.0 不接受 custom 枚举。采用 fastfetch --gen-config - 生成默认模块，追加 file-raw 与字符画绝对路径，保留美元符号。仅替换项目生成的旧版仅含 logo 的文件或初始化空白环境，保留已有用户 JSONC。
- 新 Sid 副本完成快照索引配置并退出会话后，通过 `tools/m4-preload.sh "$SERIAL" "$SLOT" konsole` 安装备用终端，依赖取自 desktop/m4-konsole.lock。保留原 Fcitx 安装脚本入口。KDE 未设置终端时指定 Ghostty。APK 本身不携带 Sid 软件包。

## 回归

运行 `python3 tests/desktop-theme.py`。真机自动化前请保存并退出桌面，保持解锁。运行 `adb shell am instrument -w org.celestia.estoile/.ResumeTest` 检查窗口重建和 Konsole。正常进入桌面并打开一个 Dolphin 后执行 `tests/resume.sh "$SERIAL"`，用旧日志中两种启动标志重复按 Home 和打开图标，检查任务栈、应用进程、KWin、plasmashell 与 Dolphin PID。

### 0.23.1-dev

DBY2-W00 默认输出改为 2100 × 1380，保持屏幕比例。升级保留显式选择，已有设备可在「分辨率」中切换。面板高度、单行托盘和 KDE 缩放均由用户配置决定。旧的 KCM 和笔迹回放仍按宽度 1920 校准，日用桌面走 PlasmaProfile 和 SessionEngine 的实际分辨率。

设备同时运行多个 Android 用户时，恢复脚本按当前用户过滤 PID 和任务记录。真机 ResumeTest 在窗口重建后保留同一 KWin 会话和 Konsole 进程，Zsh 执行 fastfetch 并检出字符画与 Kernel 字段。FullscreenTest 通过启动器验证了 2800 × 1840 全屏窗口、工具条、备用键盘与托盘配置。

2100 × 1380 真机回归中，kscreen-doctor 与 fastfetch 均报告 WL-0 为 60 Hz。tests/resume.sh 连续三次从 Home 恢复后，Android 应用、KWin、plasmashell、Dolphin 的 PID 均未变，任务中只有一组启动器与桌面窗口。此检查未模拟厂商长期休眠回收。

### 0.23.3 Ghostty 与 Dolphin

DroidDeck effe93d04 从 desktop-kde/seeds.txt 安装 Dolphin，由 droiddeck-desktop 和 KDE 默认布局固定启动项。GPU 路径切换位于会话环境，没有单独的文件名颜色补丁或 Ghostty 配置。这里保持 Qt 与 KWin 的渲染设置。底栏、应用菜单与 D-Bus 继续使用适配 Linux 5.4 的 /usr/local/bin/ghostty。仅在配置缺失或仍为已知的 1.4.0 注释模板时写入 config.ghostty，主题 Arcoiris-pp 缺失时单独补齐。剪贴板程序读取设为 ask。全局快捷键的注册取决于桌面支持，未实测外接键盘。

Dolphin 4:26.08.3-1 的 src/kitemviews/kstandarditemlistwidget.cpp 在 isPressed 时使用 HighlightedText，而 kitemlistwidget.cpp 在未选中、非当前行且无悬停时不画相应背景。kitemlistcontroller.cpp 释放时仅清理可见行。对锁定版本的 arm64 libdolphinprivate.so.6 验证完整 SHA256 后在 run/estoile/dolphin 原子生成会话副本。等价源码变更为在 KItemListWidget::setPressed(bool enabled) 入口设置 enabled = false。代价是取消短暂的按压变色。保留正常选中、悬停和激活。启动时校验失败或版本不符就不添加该搜索路径。原包未被修改。

在 DBY2-W00 的 2100 × 1380、100% Breeze 浅色双栏详情视图中，右侧进入 ~/.config/qtvirtualkeyboard，点击面包屑 .config 返回，再进入 ghostty 并返回。检查 qtvirtualkeyboard 行。用 adb exec-out screencap -p 保存截图，运行 `python3 tests/dolphin-label.py screenshot.png --box 1552 1238 1752 1270`，根据窗口位置调整文件名矩形。原始报告与旧版复现均为 0 个深色像素。新版从底栏启动并确认进程加载会话副本，两轮均显示正常。此检查只衡量文字对比度。

### 0.24.0 Ghostty

按新的 config.ghostty 将 background-opacity 设为 0.8，并使用 clipboard-read = allow。终端中的程序可以主动读取剪贴板，开启双向同步时请留意 Android 剪贴板内容。仅升级已知的注释模板和 0.23.3 原始默认文件，保留用户改写的配置与主题。可使用 /usr/local/bin/ghostty +validate-config 校验。

外部软件测试见 [ARM64 应用验证](PACKAGE-TESTS.md)。
