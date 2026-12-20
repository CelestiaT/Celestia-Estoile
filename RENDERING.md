# Adreno 660 桌面渲染对照

以本仓库 DroidDeck effe93d04 为主，和 ../DroidDeck d7898360e 交叉检查。前者固定 KWin 6.8.4，与当前实验桌面一致。后者为 6.8.2。两版的 OpenGL 会话策略一致。

| 环节 | DroidDeck 的参考入口和实现 | Estoile 0.15.3 及判断 |
|---|---|---|
| 启动和 GPU 选择 | tools/linuxfs/overlay/usr/local/bin/droiddeck-session 选择 ICD，tools/linuxfs/desktop/droiddeck-desktop 根据模式走软件或 OpenGL，dbus-run-session 经 startplasma-wayland 分发环境 | KWinSession.kt 单独启动 D-Bus、KWin 和客户端。只给 KWin 指定 Turnip ICD，不能从合成器的 renderer 推断客户端加速 |
| Qt Quick | OpenGL 模式取消强制软件，桌面继承 Zink、Kopper，只有 KWin 包装脚本指定 GALLIUM_THREAD=0 | 所有进程固定软件 Qt Quick，禁用 Qt Wayland 硬件集成。先对比相同桌面不同后端，检查 plasmashell 的实际渲染器及注销确认窗口 |
| 嵌套输出 | tools/desktop-kde/patches/0001 处理缩放，0002 在设备匹配失败时使用唯一显式节点，0003 转发滚动来源 | compositor/kgsl68.c 单 GPU 设备匹配，nested68.h 和 KWinSession 按逻辑尺寸适配缩放。保留已验证的几何和输入行为，检查 125% |
| 帧生产 | 同版 KWin Wayland EGL 后端 glFlush，交换链保留 releaseFence，按 buffer age 维护 damage | 输出为线性 DMA-BUF。glFlush 不保证执行完毕，需检查提交后像素是否仍在变化 |
| 交接和显示 | app/src/main/cpp/waylandcomp/src 下 wl_dmabuf.c 协商格式，vk_present.c 导入或中转，区分生产者同步和消费结束，sc_layer.c 与 ahb_swapchain.c 管理可用路径的 fence 和回收 | compositor/server.c、dmabuf.c 通过 DMA_BUF_IOCTL_SYNC 包围 CPU 读取，更新常驻 GLES 纹理再释放。PoolDisplay.kt 显示，EGL 初始化失败退回 Bitmap。目标系统未暴露直接导入扩展，不能照搬 Vulkan 导入假设。需区分上游画错和局部上传残留 |
| 验收 | 对照完整会话和显示出口 | 分别观察整帧 Bitmap 和 Android 实际 Surface。比较菜单、注销确认、固定背景、缩放、启动和帧时间。注销仅显示确认页并取消 |

## 0.16.0-dev 实验

设备为 DBY2-W00，1920 × 1200，Linux ICD 使用 tools/prepare-gpu.sh 固定的 DD-Turnip 0.3.4。参考 DroidDeck 把 ICD 选择扩展到整个会话，OpenGL 的强制驱动配置按下文实测收窄。KWin 私有预加载仍限于 kwin_wayland。测试应用通过各自的 D-Bus 和 Wayland 套接字启动。

| 客户端路径 | 真机结果 |
|---|---|
| 原 Qt Quick software | 两次整帧检查内容可见，无法排除局部更新的残留 |
| Qt Quick OpenGL → Zink → Turnip | 日志确认 Mesa 26.3.2 OpenGL 4.6，但两次启动均出现黑色客户端。单独设置 LIBGL_KOPPER_DISABLE=true 也未解决 |
| Qt Quick Vulkan → Turnip | Qt 日志报告 Vulkan 1.3.363、Turnip Adreno (TM) 660。菜单图标、背景和注销确认可见。另测 MESA_VK_WSI_DEBUG=sw 画面也可见，正常启动不设置这个选项 |

KWin 6.8.4 源码 src/backends/wayland/wayland_backend.cpp 的 supportedCompositors 只添加 OpenGL。Qt Quick Vulkan 仅用于内层客户端。KWin 自身继续通过 Zink 使用 Turnip。由 KWin 启动的 Plasma Keyboard 保留旧版软件 Qt Quick 配置。Krita 的画布首选项不变。主界面可取消勾选 Vulkan，下一次会话恢复软件 Qt Quick。6.3.6 不参与变更。

## 交接与验证

KWin 的 src/backends/wayland/wayland_egl_backend.cpp 在 endFrame 里 glFlush 后将 fence 交给自己的交换链。外层并未拿到生产者 fence。测试在 wl_buffer.release 前，对同一个 DMA-BUF 分两次执行完整同步和复制，间隔 4 ms。同步修复前 Vulkan 组 79 帧里有 3 帧发生变化。在 Android Surface 两次实际打开注销确认页，第二次出现横向壁纸残留。由此可知只更换 Qt 客户端后端无法解决该问题。

compositor/kgsl68.c 在嵌套 KWin 进程内将 libepoxy 的 glFlush 分发指针替换为调用 glFinish 的函数。实际会等待该进程里所有走此入口的 GL 刷新，可能增加重负载延迟。此方案依赖当前 libepoxy ABI。下一次升级 KWin 或 Mesa 时检查符号并重复测试。长期可让生产者传递显式完成 fence，以恢复更多并行度。常规显示不进行诊断双读，不增加固定睡眠。

修复后相同测试先后为 0/76 和 0/78。一次 Android Surface 复测中两轮菜单和注销画面均无可见残留。相同的 6 秒指针移动负载下，同步前后分别提交 348 和 355 帧，间隔 P95 为 23.89 和 20.40 ms，均无超过 33.33 ms 的间隔。单轮数据用于检查明显退化，不能证明吞吐提升。

## 复测命令

保存工作并退出桌面，保持屏幕解锁。按实际 adb devices 设置 SERIAL。以下测试会重启应用。确认页只调用 promptLogout，随后发送 Esc。

```sh
adb -s "$SERIAL" shell am instrument -w -e preview 68 -e graphics vulkan org.celestia.estoile/.PlasmaTest
adb -s "$SERIAL" shell am instrument -w -e panels yes org.celestia.estoile/.FrameTest
adb -s "$SERIAL" shell am instrument -w -e preview 68 -e scale yes org.celestia.estoile/.PlasmaTest
adb -s "$SERIAL" shell am instrument -w -e stress yes org.celestia.estoile/.FrameTest
```

graphics 也接受 software、opengl。检查 lateFrames 和渲染器日志，手动比较应用私有 cache/plasma68 目录里的 vulkan-menu0.png、vulkan-logout0.png 与 texture-menu0.png、texture-logout0.png 等两轮截图。空白桌面检查仅为粗筛，不能识别局部破图。

最终构建还进行了 125% 缩放测试，32 个指针移动采样的固定背景变化 0 次。菜单、设置和 Plasma Keyboard 可见。1920 × 1200 全屏 Qt Quick 颜色动画在 6 秒内提交 349 帧，每帧更新 2,304,000 像素，提交间隔 P95 为 21.90 ms，传输 P95 为 8.81 ms。保留的纹理上传仍有带宽成本。

## 应用兼容性

将 DroidDeck 的 Zink 和 Kopper 覆盖同步到所有进程时，Ghostty 只绘制边框，Krita 在 45 秒截图里仍停留在启动图。最终只向 KWin 强制指定 Zink 和 Kopper。Qt Quick 通过 Vulkan 选择 Turnip，普通 OpenGL 应用保留 Mesa 的自动选择。重新通过 kioclient 打开 KWrite、Dolphin、Gwenview、Ghostty、Firefox ESR 和 Krita，逐张检查输出，六个应用均显示内容。Ghostty 执行 pwd 正常，日志显示 DMA-BUF 导出失败后使用 CPU 呈现。Krita 验证到起始页，未启用 OpenGL 画布。其脚本日志仍提示缺少 PyQt5。

最终 APK SHA256 为 `795390770cd7bd8701aa794ac1cbe3d61ed088c80fd503813a3d82656c0bd48c`。缩小强制 Zink 范围后，Vulkan 双读检查再次为 0/78，Surface 两轮菜单和注销页正常。指针测试提交 357 帧，间隔 P95 为 18.63 ms，Surface 重建前后 PixelCopy 图像逐像素相同。

### 0.23.2 Firefox ESR 缩放窗口

对照 DroidDeck effe93d04 的组件打包、firefox-droiddeck.js、droiddeck-desktop 和 test_desktop_firefox_software.py。只在特定 PowerVR 路径设置 MOZ_ACCELERATED=0，其他路径交给 Firefox 选择。未复制进程隔离变更。此处 KWin 使用 Zink，Qt Quick 使用 Vulkan，Firefox 使用独立的 WebRender。

DBY2-W00，2100 × 1380，100%。日用 Plasma 会话内用 session-candidate 单独启动 firefox-esr -no-remote -profile 临时目录，设置 MOZ_ENABLE_WAYLAND=1 和 Turnip ICD。先查看 about:support#graphics，再用本地页面记录 resize 事件（复测页见 tests/firefox-resize.html）。窗口右侧边缘位于物理 x=2256 时执行 `adb shell input touchscreen swipe 2256 1090 2640 1090 1800`。换窗口位置需要相应调整坐标。记录相邻事件间隔，停顿超过 800 ms 重置。此数据无法直接换算显示帧率。

| 临时配置 | 合成 | WebGL | 一次拖动 |
|---|---|---|---|
| 自动选择 | WebRender Software | llvmpipe | 8 个间隔共 1688 ms |
| GALLIUM_DRIVER=zink、MESA_LOADER_DRIVER_OVERRIDE=zink、LIBGL_KOPPER_DRI2=true、MOZ_ACCELERATED=1 | WebRender Software | Zink / Turnip Adreno 660 | 8 个间隔共 1445 ms |
| 再启用 gfx.webrender.all 和 layers.acceleration.force-enabled | 窗口持续透明 | 未确认 | 无法测试 |

调试启动出现 D-Bus 连接警告。测试没有使用日常 Firefox 配置，未对各环节做耗时归因。拖动改变尺寸时客户端反复布局、绘制和提交新缓冲，KWin 还需重新合成。软件绘制可能是瓶颈之一。未把实验覆盖写入日用环境。

## Krita 大画布缩放与可选 Qt 6 版

DBY2-W00，Plasma 6.8.4。对照上表 DroidDeck effe93d04 的 droiddeck-session、droiddeck-desktop、KWin 补丁和显示路径。DroidDeck 为桌面导出 Zink 和 Kopper，Qt 优先 Wayland，XCB 备用。此处只给独立 Krita 进程指定 XCB、Turnip ICD、Zink、LIBGL_KOPPER_DRI2=true、LIBGL_KOPPER_DISABLE=true 和 MESA_VK_WSI_DEBUG=sw。沿用 X11Session 的 DISPLAY 和 Xauthority、KWin 的按需 XWayland、既有触点与帧同步。Krita 日志证实 GL 画布使用 Turnip Adreno 660。呈现仍可能有软件复制。

- 5.3.5 Qt 5 Wayland 软件画布在 3508 × 2480 上出现触摸延迟。强制 Zink 后临时 QWindow 的 makeCurrent 失败，KisOpenGLModeProber 触发断言。XCB 默认交换链创建失败，改用上述呈现选项后缩放通过。
- 6.0.5 Qt 6 原生 Wayland 能创建上下文，自动选择 10 位时窗口黑屏，指定 8 位时透明。XCB 能显示画布并响应捏合。保留原来的 Krita 5 和默认文件关联，方便验证 M-Pencil 压感、倾斜和快捷键。Qt 6 版不含 PyQt6 脚本支持。
- 在现有 Sid 桌面内以 celestia 身份执行仓库的 `bash tools/install-krita6.sh`，从菜单打开 **Krita 6 (GPU)**。安装器校验 Debian ARM64 的 Krita、krita-data、Qt 6 QuaZip，仅解包到用户目录，不修改 APT。可传入包含三个原名 deb 的离线目录。依赖当前镜像已有的库，镜像站可能清理旧包。配置、笔刷和缓存分别放在 ~/.config、~/.local/share、~/.cache 的 estoile-krita6 目录下。首次启动需等待资源库建立。回退直接打开原 Krita。
- 调试版先保存并退出桌面。运行 `adb shell am instrument -w -e mode six org.celestia.estoile/.KritaPinchTest`，通过 gio launch 执行用户菜单文件，核对渲染器，模拟双指缩放并在中途旋转，松手 300 ms 后开始截图。换用 `-e mode large` 对照原 Krita。不带参数保留原 640 × 640 回归。脚本会退出测试桌面。截图只检查画布响应，不代表持续帧率。
- 同尺寸、同一触摸脚本下，5.3.5 软件画布的截图宽度为 2188 → 2192 → 2212，未通过收缩断言。6.0.5 GPU 两轮分别为 1368 → 776 → 1400 和 1368 → 772 → 1400。窗口初始大小不同，不能据此推算加速倍数。

## 0.30.2 · Firefox ESR 标题栏与滚动

2026-12-20，DBY2-W00，2100 × 1380，100%。复查 DroidDeck effe93d04 的 desktop-kde/seeds.txt、组件 runtime.sh、SessionFiles.kt、droiddeck-session、droiddeck-desktop、firefox-droiddeck.js 和 test_desktop_firefox_software.py。启动环境经会话传给桌面和 D-Bus，默认偏好随资产部署，特定 PowerVR 路径才显式关闭加速。上游还减少内容进程、改变隔离和界面缩放。本次只采用发行版默认偏好的部署方式。保留现有安全设置、用户缩放和默认 Wayland 关联。NativeGuest 的文件所有权兼容、KWin 的 Zink 和外层提交同步保持不变。

原 Firefox 自绘标题栏在 XWayland 截图里三个按钮仅剩底色。GTK 主题、图标加载及绘制中具体哪一步失败尚未定位。Debian 的 browser/defaults/syspref 指向 /etc/firefox-esr。PlasmaProfile 首次写入独立的 estoile-firefox.js，browser.tabs.inTitlebar=0 让 KWin 接管装饰与拖边。个人偏好优先。菜单额外提供 XWayland 入口，仅该进程设置 GDK_BACKEND、MOZ_ENABLE_WAYLAND、MOZ_X11_EGL 和 MOZ_USE_XINPUT2。切换前彻底退出 Firefox。两个入口共享个人配置。强制开启 WebRender 和图层加速的 Zink 组合在 Wayland 和 X11 都观察到持续透明，未采用。

在独立临时目录运行 firefox-esr -no-remote -profile，打开 tests/firefox-scroll.html。对照组使用发行版标题栏默认值，实验组在临时 user.js 添加 user_pref("browser.tabs.inTitlebar", 0);。X11 组使用新增桌面入口同样的环境。每轮 4.5 秒，去掉前 0.5 秒。页面停止后按 0.23.2 的 adb 命令拖右边缘。可在另一轮用 dumpsys SurfaceFlinger --latency 读取当前 WaylandActivity 的 BLAST Surface，取第二列相邻有效时间差。计数是网页事件或回调，不能等同于最终显示帧率。

| 1280 × 955 网页视口 | 三轮动画回调/秒（一组） | 拖边期间 resize 间隔数 / 时间 |
| --- | --- | --- |
| Wayland 原标题栏 | 45.2、35.1、31.4 | 14 / 1816 ms |
| Wayland KWin 标题栏 | 35.4、42.8、46.1 | 46 / 1792 ms，重复 48 / 1758 ms |
| XWayland KWin 标题栏 | 59.2、59.4、59.4 | 27 / 1726 ms |

其他默认组曾达到 48.7、53.3、58.6 次/秒。上述三组各一次 Android Surface 短采样分别约 49、50、52 次提交/秒，均有约 33 ms 的 P95 间隔，包含整个桌面。拖边响应改善较明确，尚不能断言所有网页更流畅。优先保留 Wayland，XWayland 供重滚动用户实测。签名 APK 覆盖安装后从日用底栏打开 Firefox，三个按钮可见，窗口右缘从约 2380 拖至 2630 再拖回，最大化和还原均正常。未操作个人网页或改写个人偏好。

## 0.30.3 · 嵌套工作区倍率

对照 DroidDeck effe93d04 的 droiddeck-desktop、tools/desktop-kde/build-kwin.sh、0001-respect-nested-desktop-scale.patch 和 waylandcomp 输出。上游以 DROIDDECK_NESTED_SCALE 启用补丁，区分外层呈现倍率与内层工作区倍率，重算光标、触摸和图层。此处保留 Debian KWin 6.8.4 的原生 WaylandOutput::applyConfigure。它将整数逻辑尺寸乘 m_pendingScale；applyChanges 不接管比例。Android 设置是启动时的倍率来源，未引入另一套 KWin 补丁。

MainActivity 保存百分比，缺少该值时沿用 large68。SessionEngine 在会话中固定倍率与输出尺寸，KWinSession 传给宿主及笔输入映射。nested68.h 以 120 为单位发布 wp_fractional_scale_v1，server.c 发送整数 xdg_toplevel.configure 并从实际窗口几何获取输入缩放。纹理和 DMA-BUF 仍须严格同尺寸。以 2100 × 1380 的 175% 为例，逻辑高度为 789，乘回倍率得 1380.75，KWin 舍入为 1381。宿主在创建纹理前也按此值分配；保留用户选择的名义分辨率。100% 和已有 125% 选择保留。

执行 `./gradlew --offline :app:compileReleaseKotlin` 后运行 `bash tests/scale-modes.sh`。在 DBY2-W00 的 7 × 6 个组合核对协议舍入及不超过 1 像素的尺寸误差，同时验证浏览器启动器覆盖、回退和本地偏好保留。

## 0.30.3 · Bilibili 滚动

同一台设备，2100 × 1380，100%，Firefox ESR 最大化。Android 的 SurfaceFlinger --latency 只统计桌面提交。原窗口三次录得 P95 约 42、33、33 ms。XWayland 三次约 33、25、33 ms，但用户确认没有体感改善，保留底栏 Wayland。X11 与 Wayland 测试期间可见 GL_EXT_shader_texture_lod 报错，未确认与卡顿有因果关系。

另用 scrcpy 录短片比较内容位移。仅在可录制的公开页面使用，避开私人数据。启动录制约两秒后执行相同的往返滑动。保留单独的测试记录，不要将录屏提交入库。

```sh
scrcpy --no-audio --no-control --no-playback --max-size=960 --max-fps=60 --time-limit=7 --record=scroll.mkv &
rec=$!
sleep 2
adb shell 'input touchscreen swipe 1100 1520 1100 530 1800; input touchscreen swipe 1100 530 1100 1520 1800'
wait "$rec"
python3 tests/scroll-motion.py scroll.mkv
```

按相邻帧中心区域的灰度差估算垂直位移，包含录制开销、动态推荐和页面动画。日用配置中 XWayland 在 3.57 秒检测到 86 次，Wayland 在 3.58 秒检测到 103 次。新建临时配置测试时，两轮默认 Wayland 获得 112 和 86 次位移，间隔 P95 约 75 和 97 ms。按 DroidDeck 桌面图形变量只对 Firefox 入口设置 Zink、Kopper，同时设置 widget.wayland.vsync.enabled=false，获得 116 和 154 次，P95 约 67 和 50 ms。样本不足以推断所有网站的流畅度。没有开启强制硬件 WebRender、关闭浏览器安全隔离或改变其他应用的驱动。

实验默认关闭。开启后，KWinSession 在建立 D-Bus 和重建 KService 索引前把 /run/estoile/firefox 放在 XDG_DATA_DIRS 首位，复用 Debian 桌面入口及 URL 参数。关闭后不再提供这个目录，且只移除内容匹配的受管 ESR 默认值。保留自定义启动器和个人首选项。浏览器已运行时需要彻底退出才能切换环境。

### Speedometer 3.1

使用 [BrowserBench Speedometer 3.1](https://browserbench.org/Speedometer3.1/) 的 Start Test 完整运行 580 项。测试程序和网页滚动实验是两套独立指标。0.30.2 设备上使用临时配置模拟开关；底栏等效的 Firefox ESR 二进制，2100 × 1380、100%，窗口请求 2100 × 1330，不录屏。每次完全退出 Firefox，避免复用已有进程。用 `bash tests/firefox-speedometer.sh stock`、`combo`、`timer` 分别复测。复测前关闭 0.30.3 的实验开关，重新进入 Plasma，以免受系统默认偏好影响。

| 运行顺序 | 变量 | 网页报告得分 |
| --- | --- | --- |
| 1 | Wayland 默认值 | 5.72 ± 0.23 |
| 2 | Firefox 单独使用 Zink 与 Kopper，停用 widget.wayland.vsync.enabled | 6.01 ± 0.33 |
| 3 | 仅停用 widget.wayland.vsync.enabled | 5.96 ± 0.26 |

各一轮，页面报告的误差区间重叠。组合模式与仅改调度的点估计仅差 0.05 分，无法把收益归因于 Zink。此测试不能代替真实网页滚动、音视频、输入和窗口缩放体验。保留 Wayland 原有默认值，组合模式仅供手动试用。

0.30.3 同签名覆盖安装后在 root 设置页依次选择 175%、250%、200%、150%、125%、100%。每档重新启动，确认 KWin、Plasma 进程和不同尺寸的桌面面板。最终恢复 2100 × 1380、100%。未逐档复测笔和实体键鼠。从原底栏入口启动 Firefox，检查进程环境确认 GALLIUM_DRIVER=zink，检查 /etc/firefox-esr/estoile-vsync.js 中的默认值。未强制覆盖个人首选项。
最后在该日用进程中打开 Bilibili 首页，同一手势测得 3.63 秒内 115 次画面位移，间隔中位数 32.5 ms、P95 约 67 ms。长帧仍存在。

## 0.30.4 · 原生分辨率与 Firefox 实际合成

参考 DroidDeck effe93d04 的 ModeSettingsDialog、SessionPrefs、SessionDisplay、SessionActivity、SessionState.outputSize、SessionService 和 SessionDisplayTest。MATCH_SCREEN 取面板尺寸。Estoile 仅面向横屏 DBY2-W00，在 PlasmaProfile 增加 2800 宽度，继续以屏幕比例计算偶数高度。保留 2100 默认值、无效设置回退、SessionEngine 的模式舍入和 WaylandActivity 的输入映射。无需更换 KWin 补丁、显存分配、同步或 Bitmap 回退路径。

真机从登录页选择 2800 × 1840，100%，进入 Plasma，点击底栏 Firefox。实验开关开启。在 about:support 的 Graphics 栏确认 Display0 为 2800x1840@60Hz、Window Protocol 为 wayland。WebGL 1 为 Mesa zink Vulkan 1.3 Turnip Adreno 660。Compositing 为 WebRender (Software)。Decision Log 中 HW_COMPOSITING 被平台阻止，WEBRENDER 为 FEATURE_FAILURE_SOFTWARE_GL，DMABUF 为 FEATURE_FAILURE_NO_DRM_DEVICE。后者属于 Firefox 自己的能力检测，KWin 到 Android 的 DMA-BUF 交接仍是单独的路径。未定位具体检测条件或各段耗时。测试后恢复 2100 × 1380、100%，保留实验开关。原生模式其余倍率只测尺寸计算。

### 浏览器替换实测 · 0.30.4

对照 DroidDeck effe93d04 的 runtime.sh、firefox-droiddeck.js、droiddeck-desktop、droiddeck-desktop-gpu、NativeGuest 的 signals.c / files.c 和 test_desktop_{firefox_software,chromium_apps}.py。普通 Chromium 应用沿用自身入口，未见已验证的通用浏览器硬件合成方案。沿用 Wayland、Zink、Kopper，保留本项目的进程隔离设置。未引入游戏包装、额外关闭沙箱或改变默认应用。

DBY2-W00 原生分辨率档 150%，从 Ghostty 使用 Debian 20261218T140000Z arm64 快照索引校验后，以 dpkg-deb -x 解到临时目录。两个候选使用独立空配置和实验模式同款 Zink 环境。未与旧版在相同分辨率做性能对比。

- firefox 162.0.1-1 运行 usr/lib/firefox/firefox -no-remote -profile 临时目录 about:support#graphics，widget.wayland.vsync.enabled=false。WebGL 为 Zink / Turnip Adreno 660，Compositing 仍为 WebRender (Software)，Decision Log 为 FEATURE_FAILURE_SOFTWARE_GL。
- 另开空配置，设置 gfx.webrender.all 和 layers.acceleration.force-enabled 为 true，gfx.webrender.compositor 和 widget.dmabuf.enabled 为 false，MESA_VK_WSI_DEBUG=sw。窗口仅显示 KWin 标题栏，内容透明。此组合不能作为日用配置，未单独归因。
- chromium 与 chromium-common 156.0.8078.149-1，补充 libxnvctrl0。运行 usr/lib/chromium/chromium --ozone-platform=wayland --user-data-dir=临时目录 --no-first-run --no-default-browser-check chrome://gpu。drmGetDevices2 返回 Permission denied，随后 No usable sandbox，未进入 GPU 诊断页。未安装系统级 SUID helper，未验证其他 Chromium 发行版。

强制合成测试退出前的日志尾部反复出现 Shared memory PlatformHandle is not safe to map 及子进程 signal 11。另用 DroidDeck 的 MOZ_SHM_NO_SEALS=1 在独立临时配置中复测约 25 秒，仍然透明。第二轮日志尾部有 Sandbox: Couldn't list /dev 和 GL_EXT_shader_texture_lod 扩展检查报错。两次时长不同，只检查了末尾十行，不能推断崩溃消失或着色器检查就是故障原因。未将该环境变量加入日用启动器。

### Chromium 156 二次验证与本地 Speedometer 3.1

补充更正上一轮对 DroidDeck effe93d04 的判断。droiddeck-desktop-gpu 保留普通桌面入口，但 linuxfs/preload/net.c 和 binfmt.c 在 exec 和 spawn 路径还会调用 webhelper.c 的 dd_webhelper_argv。它在主进程旁或上一级查找 chrome-sandbox，可能追加关闭沙箱的选项，并在有 DISPLAY 且未指定 Ozone 后端时选择 X11。子进程、同目录内部启动和 Electron Node 模式有例外。AppImage 还有独立启动逻辑。test_webhelper_preload.py 和 test_desktop_chromium_apps.py 共 24 项通过，只验证参数与入口。Estoile 未移植全局注入。

DBY2-W00，Debian ARM64 Chromium 156.0.8078.149-1。私有临时目录解包 chromium、chromium-common、chromium-sandbox 和 libxnvctrl0。原版 chrome-sandbox 权限 4755，实际 UID 10314，启动报 SUID helper 属主不合要求。Android 应用身份无法靠来宾里显示的 root 获得该权限。另一个独立失败发生在 process_singleton_posix.cc，NativeGuest 默认 TMPDIR 带完整系统代次路径，拼接 org.chromium.Chromium.XXXXXX/SingletonSocket 后过长。仅对测试进程指定应用私有 cache 作为 TMPDIR 后通过该步骤。

经用户同意，以下 Chromium 测试临时关闭浏览器沙箱，关闭平板 Wi-Fi，限制域名解析和代理，仅使用独立空配置、内置诊断和本地测试页。未测试互联网、账号、视频解码或日常网页安全性。没有把这些选项加入日用启动器。测试时显式选择 Zink 和 Kopper，ANGLE 测试允许 GPU 光栅化并忽略图形黑名单。先检查 chrome://gpu 的 Compositing，再看 Rasterization 和实际窗口。不能凭 Vulkan 或 WebGL 已启用判断最终合成。

| Ozone / ANGLE | 诊断和输出 |
|---|---|
| X11 默认 | 出现钱包提示，取消后未看到正常页面 |
| Wayland / Vulkan | GaneshVulkan，Turnip Adreno 660，硬件光栅化、软件合成。wayland_surface_factory.cc 报该组合不兼容，Skia 创建 Vulkan surface 失败 |
| Wayland / OpenGL | GaneshGL，Zink / Turnip，硬件光栅化、软件合成 |
| X11 / Vulkan | Mesa 报 No DRI3 support detected，Skia 共享上下文初始化失败，窗口黑屏 |
| X11 / OpenGL | Mesa 同样提示缺少 DRI3，获取垂直同步参数失败，未显示可用的 GPU 诊断页 |

#### 离线复测

WebKit/Speedometer 的 release/3.1 分支，测试归档对应 1386415be8fef2f6b6bbdbe1828872471c5d802a。主机 Python 3.12+，使用 USB ADB。测试当时通过 python3 -m http.server 仅监听回环地址。下列脚本增加了归档校验和退出清理，单独验证了首页和 main.mjs，并检查错误归档会被拒绝。

```sh
curl -fL https://codeload.github.com/WebKit/Speedometer/tar.gz/refs/heads/release/3.1 -o build/speedometer31.tgz
adb reverse --no-rebind tcp:18371 tcp:18371
python3 tests/speedometer-local.py build/speedometer31.tgz
# 测完按 Ctrl+C 关闭本地服务，再撤销转发
adb reverse --remove tcp:18371
```

浏览器单独打开 http://127.0.0.1:18371/?startAutomatically 。核对版本 3.1、默认 580 项、结果页和服务日志。准备测试时请使用独立配置，关闭其他浏览器和录屏，记录显示模式、后端、顺序和沙箱状态。

本轮 0.30.4，平板 2800 × 1840 档、150%，最大化，临时空配置。先运行 Chromium 156 Wayland + ANGLE Vulkan，7.36 ± 0.34。关闭后运行 Firefox ESR 153.9.0 Wayland + Zink 和独立刷新实验，5.69 ± 0.23。两次均完成 580 项。单轮点估计差约 29%，沙箱状态、浏览器提示条和实际内容区、热状态、运行顺序均可能影响结果。不能推断网页滚动帧率或认为 Vulkan 带来了同等收益。
