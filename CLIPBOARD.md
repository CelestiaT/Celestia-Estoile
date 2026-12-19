# M3.6 双向文字剪贴板

## DroidDeck 对照

仓库内 DroidDeck `effe93d04`。SessionActivity 在恢复、暂停、画中画及窗口焦点变化时管理 SessionClipboard。它监听 Android ClipboardManager，经 WaylandCompositor.java、waylandcomp_jni.c、droiddeck_ext.c 的消息队列到达 wl_clipboard.c。合成器根据键盘焦点分发 wl_data_device，同时提供 wlr-data-control。源切换会取消旧读取，管道分段收发，带超时、代次和文本去重。回程由 JNI 通知主线程并核对当前监听者。test_wayland_host_order.py 用桩替代剪贴板，仍需另验最终粘贴。

另一路由 SessionService 设置 DD_ANDROID_CLIPBOARD，SessionFiles 部署自动启动项，SessionClipboard 临时文件改名后由 droiddeck-desktop-clipboard 或 droiddeck-session 拉起的 X11 辅助程序读取。clipboard.c 用 inotify 跟踪变更并响应 X11 SelectionRequest，退出时释放选择权。

## 本项目的选择

- 应用接入内层 KWin 的 wayland-1。外层 wayland-0 只看到 KWin。沿用前台监听、异步管道、代次、去重与超时，改用 Sid 提供的 ext-data-control-v1。无需 X11 中转、KWin 补丁或轮询历史。tools/wayland.sh 从 desktop/pen.lock 的 wayland-protocols 1.44 生成客户端接口。
- 日用桌面确认就绪后，KWinSession 按需从 APK 部署辅助程序到 /run/estoile，由现有 NativeGuest 启动，和桌面一起回收。stdin/stdout 使用大端 32 位代次、字节数和 UTF-8 数据。正文不写日志、命令行或中转文件。辅助程序异常退出不终止桌面，重新进入可重试。
- Android 失焦时取消监听并暂停。代次变化丢弃旧读，零长度帧只改状态。忽略初始 Linux 选择和自己的 MIME 标记，保护已有富文本。最多 8 个并发粘贴写入，每次管道传输限时 3 秒。敏感标记只能按来源应用提供的信息判断，不能识别普通文本中的密码。关闭同步不擦除已复制内容。

## 复测

构建调试版后运行 `bash tools/test-clipboard.sh`。依赖本机 KWin、wl-clipboard、Wayland 开发文件和 dbus-run-session。脚本隔离 HOME、运行目录、Wayland 与 D-Bus。设置 SID_ROOT 为本地已解包的 Sid 根目录时，改用 QEMU 运行打包的 ARM64 客户端。两种模式均通过长文本双向传输、暂停、超限、URI、密码标记与退出检查。

调试版 `adb shell am instrument -w org.celestia.estoile/.ClipboardTest` 默认只检查过滤条件。添加 `-e mode temporary` 会覆盖两端剪贴板并启动日用桌面，需提前保存内容、退出桌面、解锁亮屏。改用 `-e mode enable` 在成功后保持开启。检查 INSTRUMENTATION_CODE 为 -1。

## 设备记录

2026-12-19，DBY2-W00，API 31，0.20.0-dev，日用 Sid / Plasma 6.8.4。调试程序在真实 WaylandActivity 中打开 Qt Quick TextEdit，以合成的 Ctrl+V 和 Ctrl+C 经桌面输入路径完成约 96 KB 中文、换行及表情往返，回程加前缀后逐字核对。Android 标记敏感的测试条目没有替换 Qt 可粘贴的普通文字。另启 MainActivity 使桌面失焦，在 Android 写入新文字，结束该窗口后回到原 Qt 客户端粘贴成功。退出后确认无遗留 KWin、QML 和剪贴板进程。未覆盖用户手动跨第三方应用操作、锁屏或厂商冻结后恢复。
