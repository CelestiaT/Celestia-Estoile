# M3.8 全屏桌面与用户选择

## 设计与参考

对照仓库内 DroidDeck `effe93d04` 的 FullscreenMode、SessionPrefs、FrontEndActivity、SessionActivity、DrawerEntryHint 和 DrawerCornerTap。启动时读取模式，窗口恢复或横竖屏变化时重新应用系统栏和挖孔策略。菜单可通过按键或角落双击开启，捕获鼠标和剪贴板跟随焦点。此项目固定横屏，API 30 及以上通过 WindowInsetsController 隐藏系统栏并允许边缘临时显示，旧系统保留 immersive sticky。窗口取得焦点后重设。顶栏改为浮层，SurfaceView 尺寸不随工具条变化。展开工具条临时释放捕获，收起后按用户选择恢复。

DroidDeck 的 tools/linuxfs/desktop/droiddeck-desktop、desktop-kde 和 Ubuntu 覆盖层把 systemtray 放在任务列表与时钟之间，并在新布局上设置托盘图标。test_desktop_steamos_panel.py 覆盖旧布局备份和一次性切换。此处沿用原生托盘，迁移现有面板时仅在时钟前插入缺少的组件，保留其他部件和顺序。未引入 Steam、游戏控制器或独立系统登录服务。

## 使用

- 应用启动后显示标志和逐字标题。用户选择页是 Android 启动器，两个入口不提供密码认证或 Android 提权。celestia 进入日用桌面，root 打开显示、共享、输入和维护页。独立 Debian 13 终端仍供诊断。
- 用手指双击屏幕左上角 42 dp 区域，或按 Android 返回键、Ctrl+Alt+Home 切换工具条。鼠标捕获时部分 Android 返回事件被系统映射为中键，可直接双击左上角。工具条显示时点外侧关闭，并吞掉这次点击。粉色「返回」先提示保存工作，确认后检查 APT 锁并终止会话。应用不会逐个询问保存。若只需暂离请回 Android 主屏。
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

### 0.24.0 备用键盘

参考 DroidDeck effe93d04 的 SessionActivity 返回分发、togglePcKeyboard、KeyboardHost、KeyboardCapture、PcKeyboard 的修饰键和按键释放，以及 SessionKeyboardPadTest、KeyboardHostTest。这里仅处理 Linux 座席。打开六行备用键盘即隐藏工具条并释放鼠标捕获，Android 返回键先关闭备用键盘，恢复原来的显示区域和鼠标捕获。实体鼠标来源的返回事件仍按中键处理。Plasma Keyboard 独立工作。

布局依据用户提供的 example.html，包含 F1–F12、DEL、双侧修饰键、WIN、Caps Lock 和倒 T 方向键。0.27.0 起按住修饰键时用另一指点目标键，松手即释放。单按 WIN 发出完整的左 Meta 按下与松开事件。Fn 是本地层，配合左右上下分别发送 Home、End、Page Up、Page Down。Caps 指示仅反映备用键盘的切换，不跟踪外接键盘 LED。

真机回归使用 FullscreenTest 注入 Android 返回按键、角落双击和工具条外点击，检查窗口尺寸和退出取消。另在 KWrite 新建临时草稿，键入后点击「返回」再取消，检查文字保留。按「结束桌面」仍有丢失未保存内容的风险。

### 0.27.0 触点与过渡

对照 DroidDeck effe93d04 的 SessionActivity → PcKeyboard → sendGuestKey → compositor.c，以及 GuestKeys、KeyboardHost 与 ShortcutsRelay。保留按下时发送、取消和离开时释放的逻辑。按平板多指使用需求取消单次与锁定修饰键模式。应用键盘直接发送 evdev，不走 Android 实体 Win 键拦截路径。外层 compositor/server.c 把事件送给嵌套 KWin，由 KWin 管理键盘状态和快捷键。Fn 在触点按下时决定方向键映射，先松 Fn 也能释放原来的导航键。实体与屏幕键盘同时按住同一键时，最后一个来源松开才释放。

键盘使用与工具条相同的深色表面和粉色强调，保留六行键位比例。root 配置页淡入上移，退出反向过渡。进入桌面时在壁纸下方显示进度环和操作提示，桌面就绪后随遮罩淡出。

## 多指触摸与系统手势（0.27.1-dev）

对照仓库内 DroidDeck effe93d04ebfa3d873c627a6f2c28f0870ceb266 的 SessionActivity、DirectTouchHold、waylandcomp/src/compositor.c 和 DirectTouchHoldTest、SessionTouchRoutingTest。沿用直接触摸路径的触点 ID、逐指抬起和中断取消。嵌套 KWin 6.8.4 的 wayland_backend.cpp 处理 pointAdded 和 touchFrame，桌面无需引入 DroidDeck 的长按与模拟鼠标回退逻辑。

旧版本在 WaylandActivity 只跟踪首指，合成器又把 ID 固定为 0。现在一次移动的所有触点共用一个时间戳、一次入队和一个 wl_touch.frame。KWinSession 在第一指按下时读取触摸开关，直到最后一指抬起或取消。失焦时取消触摸。保留左右返回、顶部通知栏与底部退出手势，不申请边缘排除区域，不写入系统三指截图设置。

调试版先保存工作、退出桌面，再运行 `adb shell am instrument -w org.celestia.estoile/.KritaPinchTest`。测试会启动并关闭桌面，在 Krita 打开临时色块图，从 Activity 分发入口注入编号 7 和 3 的双指，先抬首指。旧逻辑无法满足画布先缩小再放大的断言。DBY2-W00 实测截图宽度为 1548 → 844 → 1452 像素。此测试不经过厂商系统手势识别，仍需手指实测。
