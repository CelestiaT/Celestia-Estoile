# 0.30.3 日用桌面遗留问题

2026-12-20，DBY2-W00。按对日用的影响排序。历史计划中早期原型的限制以当前版本的实测为准。

## 首要回归

**Firefox ESR。** 用户确认原入口音视频可播放。KWin 标题栏已通过真机检查。Bilibili 滚动仍有明显停顿，XWayland 体感没有改善。0.30.3 在 root 中提供可关闭的实验选项，等待日用反馈。详见 [滚动和 Speedometer 实测](RENDERING.md)。r2 镜像已检查 Zsh 模板，已有 HOME 保持原配置。

## 暂缓

1. **Flatpak 曾缺少监听，WPS 365 安装失败。** 0.30.0 有一次现场记录，频率未知，等同型号设备全新安装后再测。安装下载完成后报 apply_extra 256，内部为 bwrap 连接被拒绝。保存工作后结束并重进 Plasma 曾恢复，重试可能重新下载约 800 MB。0.30.1 本次检查同时看到 flatpak-listene 线程与 @org.celestia.estoile.bwrap 套接字，仅说明当时在监听。下次故障先保留现场，检查初始化、accept 退出及会话关闭顺序。先用冷启动、反复登录、后台恢复和换槽验证监听生命周期，再从 Ghostty 走真实安装、菜单启动和文档保存。详见 [Flatpak 现场记录](FLATPAK.md)。无需预装 WPS。
2. **实体键盘 Ctrl+空格。** 单独在 KWrite 和 Ghostty 记录按键到达情况及切换前后的 fcitx5-remote 状态，区分 Android 拦截、快捷键冲突与窗口输入状态。保留本机默认拼音、跨窗口同步和左 Shift 切换。实体 Super 键等全尺寸键盘到位再测，屏幕键盘单独验收。见 [输入记录](M4-Plan.md)。

## 下一轮回归

- **音频。** 先测声明了 PulseAudio 权限的 Flatpak 客户端，再验证后台恢复、空闲唤醒及备用输出。仅在确认耳机路由后做有声测试。麦克风未实现。见 [音频](AUDIO.md)。
- **换机。** 在第二台同固件平板走本地导入、重启、音频、中文、终端和 Flatpak。区分 APK、镜像默认值和个人 HOME。核实新镜像的 Zsh Ctrl+方向键绑定，避免覆盖现有 .zshrc。见 [分发](DISTRIBUTION.md)。
- **性能。** Firefox 拖边改大小仍可能卡顿。按相同页面、分辨率和缩放记录帧间隔，独立于旧的菜单残影问题。Krita 6 保留已验证的 XWayland GPU 路径，原生 Wayland 黑屏或透明问题优先级较低。见 [渲染](RENDERING.md)。

## 已验证或已区分原因

- 实体 Ctrl+→ 到达 Ghostty 的序列正确，Zsh 绑定后用户确认可逐词接受建议。左 Shift 中英文切换已通过实体键盘验证。
- 鼠标移动、滚轮与中键串动作已由用户复验。菜单和注销残影已通过同步修复回归。Dolphin 文件名白字补丁依赖特定库版本，升级时复查[双栏详情视图](SESSION.md)。
- mpv 经 PulseAudio 输出到 FreeArc 已由用户确认。退出后服务清理，重新进入仅一个实例。
- **tar 查看与解压。** 在 Ghostty 两次执行的是 tar -tzvf，只列目录。gzip -t 和 tar 全量读取均通过。用下列命令在当前目录实际解出 47 个普通文件。只忽略 GNU tar 无法识别的扩展头警告，本次为 LIBARCHIVE.xattr.security.selinux。保留已有文件，遇到重名会报错。不要全局屏蔽 tar 警告。

```sh
tar --warning=no-unknown-keyword -xzkf archive.tar.gz
```
