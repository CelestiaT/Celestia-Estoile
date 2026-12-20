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
