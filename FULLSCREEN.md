# M3.8 全屏桌面与用户选择

## 设计与参考

对照仓库内 DroidDeck `effe93d04` 的 FullscreenMode、SessionPrefs、FrontEndActivity、SessionActivity、DrawerEntryHint 和 DrawerCornerTap。启动时读取模式，窗口恢复或横竖屏变化时重新应用系统栏和挖孔策略。菜单可通过按键或角落双击开启，捕获鼠标和剪贴板跟随焦点。此项目固定横屏，API 30 及以上通过 WindowInsetsController 隐藏系统栏并允许边缘临时显示，旧系统保留 immersive sticky。窗口取得焦点后重设。顶栏改为浮层，SurfaceView 尺寸不随工具条变化。展开工具条临时释放捕获，收起后按用户选择恢复。

DroidDeck 的 tools/linuxfs/desktop/droiddeck-desktop、desktop-kde 和 Ubuntu 覆盖层把 systemtray 放在任务列表与时钟之间，并在新布局上设置托盘图标。test_desktop_steamos_panel.py 覆盖旧布局备份和一次性切换。此处沿用原生托盘，迁移现有面板时仅在时钟前插入缺少的组件，保留其他部件和顺序。未引入 Steam、游戏控制器或独立系统登录服务。

## 使用

- 应用启动后显示标志和逐字标题。用户选择页是 Android 启动器，两个入口不提供密码认证或 Android 提权。celestia 进入日用桌面，root 打开显示、共享、输入和维护页。独立 Debian 13 终端仍供诊断。
- 用手指双击屏幕左上角 42 dp 区域，或按 Android 返回键、Ctrl+Alt+Home 切换工具条。鼠标捕获时部分 Android 返回事件被系统映射为中键，可直接双击左上角。点「返回」退出会话，APT 事务仍受退出锁保护。「收起」仅隐藏工具条。
- 登录页、启动过渡与 Plasma 使用同一张居中裁切壁纸。DBY2-W00 的 2800 × 1840 屏幕默认渲染 2100 × 1380（宽高均为原屏的 75%）。已保存的分辨率继续生效，仍可选择 1920 × 1262，尺寸按宽度和屏幕比例取整到偶数。KWin、Wayland、手写笔逻辑高度、触摸和鼠标映射使用同一输出比例。Android 备用键盘显示时主动缩小可见桌面，避免遮住输入区。
- APK 从 Estoile-Design 选取应用图标、启动图、用户头像、壁纸和 fastfetch 字符画。首次初始化写入 ~/.face.icon 和 fastfetch 配置，保留用户已有文件。仅替换项目旧默认壁纸。面板更改前备份为 ~/.config/plasma-org.kde.plasma.before-estoile-v38，迁移标记为 ~/.config/.estoile-panel-v38。
- 新打包的 estoile-plasma 不再安装天光。已部署的受保护包在用户目录通过 Hidden=true 覆盖旧 desktop 文件，移除任务栏和活动管理器收藏。保留包管理器名下的旧文件，避免破坏校验。独立 Qt Quick 测试素材不在日用菜单中。

## 验证

运行 `python3 tests/desktop-theme.py` 检查迁移幂等性和自选配置。构建调试版后运行 `tools/verify.sh`。保存工作、退出桌面并保持解锁后执行以下回归。

```sh
adb shell am instrument -w org.celestia.estoile/.FullscreenTest
adb shell am instrument -w org.celestia.estoile/.PeripheralTest
```

DBY2-W00 实测从启动器进入 root 配置、返回选择 celestia、打开菜单及托盘、双击左上角唤出与收起工具条、展示备用键盘、退出。托盘可展开状态和通知，具体项目取决于会话服务，不能直接管理 Android 系统网络与电池。Fcitx 可能提示交给 KWin 启动，当前保留 Plasma Keyboard 的输入法接口和 Fcitx 工具包前端。fastfetch 强制终端输出时核对字符画首行和美元符号。FullscreenTest 使用合成快捷键和触摸，检查实际 Surface 尺寸、系统栏、备用键盘展开后的角落手势及面板配置。

0.22.0-dev 真机 FullscreenTest 返回 2800 × 1840，PeripheralTest 返回 capture=stable 和 relative=move + wheel + middle。输入通过合成事件验证，尚需用户确认外接键鼠、笔及动画的实际手感。
