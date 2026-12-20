# 桌面音频输出 · 0.30.1

已装 0.30.0 的设备只需退出桌面并覆盖安装同签名 APK。沿用原 Sid 镜像和 HOME。通过 Android 的媒体输出选择蓝牙耳机，进入 Plasma 后在系统托盘调整 Linux 应用或输出端音量。两级音量独立，任一侧静音都无声。蓝牙耳机断开时 Android 可能切回扬声器，需要私密播放时请先暂停或把扬声器音量调至零。

## 参考与取舍

本地 DroidDeck effe93d04。SessionService.startAudio 启动 PulseAudioComponent，向 guest 传入 PULSE_SERVER。PulseAudioComponent 使用 Unix 本地协议、DirectAudio 原生输出、标准模式重试、普通 AAudio 备用输出和空闲挂起。模块由 tools/components/recipes/audio.sh 与 tools/aaudio-sink/build.sh 准备。tools/directaudio/sink 中的线程处理混音和 AAudio 回调，watchdog 负责断流重开，必要时退出后由宿主重启。上游还提供 DeviceControlsComponent、android-volume.h 的媒体音量同步、麦克风输入、游戏直连中继，以及 droiddeck-pipewire 的录制和镜像路径。

- Estoile 原有 libpulse、Plasma PA 面板和 PipeWire 包，未启动可到达的 Android 音频服务。现由 KWinSession 在 D-Bus 启动前创建 DesktopAudio，KWin、D-Bus 和应用继承 PULSE_SERVER=unix:/run/estoile/pulse/native。对应的宿主目录是当前槽的私有 run/estoile/pulse，权限 0700。NativeGuest 已处理 Unix 路径和 SCM_CREDENTIALS。仅加载 Unix 本地协议，禁用共享内存和 TCP。Flatpak 仍由各应用的 pulseaudio 权限决定是否转交套接字。
- Android 直接运行 APK 的 ARM64 Bionic 主程序。原生库随 APK 安装，模块入口在私有工作目录重新链接。工作线程独占当前音频进程、探针和清理，pactl 检查真实输出。优先 DirectAudio 低延迟，其次标准模式，再尝试普通 AAudio，连续启动失败限制五次。音频失败不终止桌面。正常路径空闲 5 秒挂起，普通 AAudio 备用路径按上游禁用自动挂起。退出时停止服务并清理套接字，切换 Android 应用继续保留会话。
- 本轮聚焦播放。沿用 Android 媒体路由，不申请录音权限，不控制系统全局音量，不启动游戏中继、额外 PipeWire 服务或投屏组件。未验证麦克风、仅支持 ALSA 或 PipeWire 的应用、Flatpak 实际播放和蓝牙热切换。

## 构建输入

在项目根目录准备仓库和已校验的 PA13 源码，Gradle 的 prepareAudio 自动运行 tools/audio.sh。已存在的 DroidDeck 目录可直接复用。

```sh
git clone https://github.com/Droid-Deck/DroidDeck.git DroidDeck
git -C DroidDeck checkout effe93d04
mkdir -p build/audio
curl -fL https://codeload.github.com/pulseaudio/pulseaudio/tar.gz/refs/tags/v13.0 -o build/audio/pa.tar.gz
export NDK=/path/to/android-ndk
./gradlew --offline :app:assembleRelease
python3 tests/audio.py app/build/outputs/apk/release/app-release-unsigned.apk
```

本机没有 NDK，实际验证使用另一条构建路径。未设置 NDK 时将已有 DroidDeck-0.7.11.apk 放在 build/audio/reference.apk，按摘要锁定其 pulseaudio.tzst，仅复用 module-directaudio-native-sink 和 module-aaudio-sink。两模块源文件在上游 0.7.11 与 effe93d04 间无差异。旧包的 module-suspend-on-idle 依赖 glibc 和 PA17，不能与 Android PA13 混用。由工程 ARM64 工具链以无 glibc 依赖的方式从 PA13 重编。tests/audio.py 对最终 APK 检查架构、模块及依赖。

DroidDeck 的 PulseAudioComponent 为本项目宿主生命周期实现的参考，项目遵循 GPLv3。DirectAudio 原生输出源自 The412Banner 的引擎，输出模块采用 LGPL-2.1-or-later。参阅 DroidDeck/tools/directaudio/sink/COPYING、PA13 的 LICENSE 与 LGPL。基础 PulseAudio、libltdl、libsndfile 等预编译库的完整来源及重建限制见 DroidDeck/tools/provenance。当前包供个人设备测试，公开二进制前需补齐对应源码及许可核对。

## 回归

先确认 Android 媒体路由与音量。Ghostty 中用普通 mpv 自动选择音频后端，测试音峰值约 -30 dBFS。

```sh
printenv PULSE_SERVER
ffmpeg -loglevel error -f lavfi -i sine=frequency=523:duration=4 -af volume=0.25 -ar 48000 -ac 2 /tmp/estoile-523.wav
mpv /tmp/estoile-523.wav
```

ADB 查看 logcat -s EstoileAudio、/proc/net/unix 和 dumpsys media.audio_flinger。2026-12-20 DBY2-W00 实测从空闲恢复，mpv 报告 pulse、48000 Hz、stereo、s16。AudioFlinger 同一音频进程的活动轨道帧计数递增，路由为 HUAWEI FreeArc A2DP。用户确认耳机声音正常。播放结束后约 5 秒释放活动轨道，退出 Plasma 后无残留音频进程，重新进入有单个 DirectAudio 输出。主机回归还运行了 DroidDeck 的 test_directaudio_watchdog 和 test_android_volume，未在设备上强制触发备用模式。
