# M4 · 统一 Linux 系统与软件包管理

2026-12-19，基于 Celestia-Estoile `56c2c93`、DroidDeck `effe93d04`，交叉检查相邻工作树 `d7898360e`。**已确认采用固定 Debian Sid 快照，Experimental 仅允许受控 Plasma 子集。** 第 1 至 7 节为实施方案。第 8 至 13 节为分阶段记录，当前日用状态见[第 14 节](#14-m4f-日用桌面)。

## 1. 已确定的目标

- 先完成 M4，再恢复 Android 文件共享、双向剪贴板、中文输入、沉浸全屏、音频与长期稳定性工作。保留现有触控、键鼠、手写笔、应用键盘和 Plasma Keyboard 行为。
- 面向 Snapdragon 888 / Adreno 660、横屏、ARM64、免 Android root、免 PRoot。只维护 Plasma 6.8 桌面，首个候选以 6.8.4 为兼容目标。移除 6.3 桌面。收尾时淘汰独立 Debian 13 终端及其单独文件系统。
- 用户在 Ghostty 的 celestia/Zsh 会话直接运行 `sudo apt update`、`sudo apt install 包名`、`sudo apt remove 包名`，安装后能从同一桌面启动应用，重新打开桌面后仍可用。KWrite 保留为默认编辑器。常规安装无需电脑、ADB 或重装 APK。
- 只有一个活动系统和一个普通用户家目录。升级时允许离线候选和上一个可恢复版本。恢复工具不提供第二套日常发行版。M4 首版支持 APT 命令行，不承诺 Discover、Snap、Flatpak、容器、systemd 系统会话或任意第三方仓库。

## 2. 现场证据与故障边界

| 环境 | 平板盘点 | 处理 |
|---|---|---|
| Plasma 6.8 | `files/m3/plasma68` 约 3.62 GiB，含约 311 MiB 的 home。dpkg 仅 78 条记录 | 保留为迁移来源和第一次切换的回退点。禁止用它试升级 |
| Plasma 6.3 | `files/m3/plasma-v1` 链接到 `plasma-v1.installing`，目标约 2.24 GiB，含约 70 MiB 的 home。dpkg 885 条记录 | 先下线入口和旧安装链，导出资料后独立清理。不能按 .installing 后缀判为垃圾 |
| 独立终端 | `files/trixie` 约 163 MiB，dpkg 84 条记录，家目录实际在 `files/home/celestia` | 开发期用于对照 PTY、APT 和 NativeGuest。收尾迁出资料、移除入口及旧根 |
| 空间 | 平板采样约 25.18 GiB 可用。宿主约 46 GiB 可用 | 适合并行原型。每次部署重算，包括解包、索引、下载、HOME 副本、回退和余量，不把今天的数据写成固定门槛 |

[6.3 安装器](tools/install-plasma.sh) 已用 NativeGuest 执行实际 APT 事务、配置系统账号并做审计。保留其经验和测试。6.8 的 [底包](tools/install-plasma68.sh) 和 [应用](tools/install-apps68.sh) 直接解开 data.tar，另跑一部分缓存生成命令。缺少完整的包归属、安装脚本、依赖、触发器、conffiles 和 alternatives 状态。旧终端的 APT 维护入口只操作 trixie。

本地 `build/k68/apt.txt` 和签名索引对应 [797 条桌面记录](desktop/plasma68.lock) 加 [284 条应用记录](desktop/apps68.lock)。1,081 个候选中有 974 个来自 unstable，107 个来自 experimental。26 个与 trixie-slim 的 78 个包同名，按名称并集为 1,133 个，仅用于盘点。举例，数据库底包 libc6 为 2.41，展开文件来自 2.44-6。索引中有 63 个被选中的包在 Depends 或 Pre-Depends 中声明 libc6 下限为 2.42、2.43 或 2.44，包括 Krita、Firefox ESR 和 libavcodec63。当前桌面仍指向 trixie 源。单改 sources、补写 status 或在运行中的桌面补跑 dpkg 均不能可靠恢复。

复核方法：固定当前 commit、APK 底包和签名索引，对 [APT 模拟](tools/desktop-check.sh) 的 Inst 行按来源计数，用 [清单解析器](tools/plasma-manifest.py) 的 Filename 匹配索引字段，并与底包 var/lib/dpkg/status 的 Package 集合求交。保存索引及签名、输入版本和 SHA256。刷新线上索引前另存缓存，避免丢失可重放基线。

## 3. DroidDeck 全路径对照

| 环节 | 上游依据 | 本项目取舍 |
|---|---|---|
| 镜像与桌面 | [Ubuntu 构建](DroidDeck/tools/ubuntu/build.sh)、[setup](DroidDeck/tools/ubuntu/setup.sh)、[桌面差分](DroidDeck/tools/ubuntu/desktop-pack.py) 先配置运行时再安装桌面，按相同基线生成差分 | 复用真实安装、签名、版本配对和差异清单。只有一种桌面，首版直接发布完整系统，降低两套 dpkg 状态拼接风险 |
| 定制包 | [build-debs](DroidDeck/tools/ubuntu/build-debs.sh)、[保护清单](DroidDeck/tools/ubuntu/protected-runtime.txt) 使用定制版本、依赖元包、divert、pin 和 hold | 为兼容文件明确所有者，按 ABI 保护关键集合。单独的 hold 不能解决文件冲突或显式卸载 |
| 另一套包管理 | [Arch 桌面](DroidDeck/tools/desktop-kde/README.md) 从包闭包生成本地记录、同版本仓库和交易钩子 | 借鉴精确版本和用户包分离。Debian 需要执行 maintainer scripts，不能把手工生成 pacman 记录的做法直接改写成生成 dpkg 数据库 |
| 普通用户到维护命令 | [apt](DroidDeck/tools/ubuntu/overlay-runtime/usr/local/bin/apt)、[sudo](DroidDeck/tools/ubuntu/overlay-runtime/usr/local/bin/sudo)、[NativeGuest](DroidDeck/tools/nativeguest/README.md) | Ubuntu README 描述 PRoot 后备。本仓库版本 sudo 已有 DDNATV_BECOME=root 路径，相邻旧版没有该分支。仅采用 NativeGuest 这条路径，失败时明确报错，不回退 PRoot |
| 系统调用与身份 | [env.c](runtime/nativeguest/hook/env.c)、[exec.c](runtime/nativeguest/hook/exec.c)、[hardlinks.c](runtime/nativeguest/hook/hardlinks.c)、[privileged.c](runtime/nativeguest/hook/privileged.c) | 保留本地 identity、setup、fileops、sockets 差异。复测一次性身份切换、解释器、硬链接、权限和文件锁。当前 sync/syncfs 为空实现，不能依赖它们保证掉电持久性 |
| 记录与恢复 | [APT 配置](DroidDeck/tools/ubuntu/apt/apt.conf.d/50droiddeck)、[remember](DroidDeck/tools/ubuntu/overlay-runtime/usr/share/droiddeck/apt/remember)、[restore](DroidDeck/tools/ubuntu/overlay-runtime/usr/share/droiddeck/apt/restore) | 保留系统手动包基线、用户差集、恢复代号与有限重试。变更后验证成功再发布记录。第三方源、密钥和本地包分别清点，禁止不经确认自动扩大信任 |
| Android 生命周期 | [安装维护互斥](DroidDeck/app/src/main/java/com/droiddeck/launcher/runtime/LinuxRuntimeInstaller.java)、[桌面删除](DroidDeck/app/src/main/java/com/droiddeck/launcher/runtime/DesktopRemoval.kt)、[文件移除](DroidDeck/app/src/main/java/com/droiddeck/launcher/runtime/DesktopFileRemoval.kt) | 独占系统切换，显式记录 pending。旧根按清单、链接目标和修改状态清理，不跟随未知链接，不递归清空整个 files/m3 |
| 回归 | [身份测试](DroidDeck/tools/tests/test_native_hook_user_mode.py)、[恢复测试](DroidDeck/tools/tests/test_apt_remember.py)、[本项目工具测试](tests/apps68.sh)、[渲染基线](RENDERING.md) | 增加从真实 Ghostty 经 sudo 到 dpkg、菜单、重启和回滚的闭环。宿主模拟与设备验证分别记录 |

## 4. 发行版与仓库决策

| 候选 | Plasma 6.8 和 ABI | 后续成本 | 建议 |
|---|---|---|---|
| Debian 13 原生稳定源 | 本地索引为 Plasma 6.3.6、Qt 6.8.2 | 安全维护简单，不能满足已确定的桌面版本 | 排除纯稳定源 |
| Debian 13 + 自建回移植 | 需为 Qt、Frameworks、Plasma、图形和应用重建兼容依赖。当前 6.8.4 二进制要求 Qt Core 至少 6.11.2 | 持续维护大量源码、构建与安全修复 | 若要求严格保持 Debian 13 用户空间，这是优先评估的路线 |
| 固定 Debian Sid 快照 + 精选 Experimental | 当前 Sid 索引为 6.7.4，Experimental 提供 6.8.4。可复用多数已验证包。须重新求解完整 Sid 基础环境 | 要维护成套快照、镜像可用性、更新节奏和兼容回归 | **已选定**，构建和验证通过后再迁移用户数据 |
| 实时混用 Trixie、Sid、Experimental | 依赖解析随日期变化 | 易替换 ABI 和启动链 | 排除 |
| Devuan 或 Ubuntu | 需要重新验证包图、服务脚本和输入图形适配 | 现有 Debian 适配与测试迁移量大 | 暂不增加并行维护线 |

原型并行做两项低成本验证：计算 Trixie 回移植的最小源码集合与依赖冲突，构建 Sid 方案的最小可配置根。先提供版本差异、受影响包、下载体积和真实安装日志，再决定发布基线。M4 可以先用当前终端的可丢弃副本验证事务机制。

- 保存匹配日期的 Debian 签名输入和所需 ARM64、all 包。按摘要实际检查可获取性。已缓存的 1,081 包无法覆盖整套 Sid 基础系统和用户未来选择的任意包。
- 构建优先使用隔离 ARM64 构建机，备选为宿主 Podman 加 QEMU。当前主机有 Podman 与项目内 QEMU，尚未验证容器运行、跨架构脚本和打包权限。实际执行 unpack、configure、触发器、ldconfig 与缓存构建；禁启宿主服务并列出所有例外。Android 端仍走 NativeGuest。
- 日常 APT 只启用匹配基线的仓库和按版本精确筛选的项目包。Experimental 在构建期按白名单及其闭包选择，客户端不设为全局目标。项目包走独立 Signed-By，私钥不进 APK。若依赖 [Debian Snapshot](https://snapshot.debian.org/)，先验证目标时间戳可用性与过期策略，禁止全局关闭时间和签名检查。长期优先维护有更新周期的签名仓库，按 [APT 源配置](https://manpages.debian.org/trixie/apt/sources.list.5.en.html) 隔离信任。
- 固定快照内 apt update 只刷新允许的索引。单独跟踪浏览器、TLS、glibc 等更新，遇关键修复优先构建新候选，记录快照日期、已知风险与更新失败。没有持续的安全维护渠道前，限定为开发版。目标是常用包可直接安装，缺包说明原因，不静默混入滚动源。

## 5. 目标架构

```text
Android 应用
├── 启动与恢复管理器 ── 版本清单、兼容检查、维护锁、恢复记录
├── 活动系统 ── Plasma 6.8 / Ghostty / 普通命令 / APT / dpkg
│   ├── celestia → Zsh → 个人程序
│   └── sudo apt → NativeGuest 模拟 root → 同一套 dpkg
├── 独立持久目录 ── 用户资料、版本化配置备份、手动包清单
└── 离线候选或旧版本 ── 仅用于切换、验收和回退
```

### 5.1 文件与启动边界

- 引入统一的系统描述，包含物理根路径、代号、发行源、ABI、包清单摘要、最小 APK 版本、HOME 映射与状态。MainActivity、DebianRuntime、PlasmaProfile、KWinSession、TerminalActivity、维护脚本和仪器测试解析同一描述。删除生产模式里由 preview 布尔值决定发行根的逻辑。
- 建议使用 `files/systems/<id>/root`，在最终物理路径完成候选配置，激活时原子替换 `files/state/active.json`。不要在安装后改名整个根。NativeGuest 会给部分绝对链接加物理前缀，归档、恢复和克隆都需验证链接没有指回旧代或越界。分别验证普通身份和维护身份的路径。
- `files/users/celestia` 经已有 NativeGuest 路径映射作为 /home/celestia。两种身份看到同一份用户资料，模拟 root 的 HOME 单独为 /root。系统代际不共享 /var/lib/dpkg、/etc、/var/lib/apt、/run、D-Bus、锁或着色器缓存。只允许一个能写正式 HOME 的桌面。
- APK 负责宿主显示、输入、运行时引导和恢复。当前每次启动会写 hook、修补 libc、复制 KWin 模块、桌面入口和会话文件。M4 将这些写入改为版本化安装、校验和显式迁移。运行期生成项放到 /run，用户配置只初始化缺项。避免重启后覆盖用户编辑或破坏包校验。

### 5.2 系统包与保护策略

| 集合 | 代表内容 | 变更方式 |
|---|---|---|
| 引导与包管理 | ld.so、libc6、libc-bin、apt、dpkg、NativeGuest、必要 shell 和证书 | 离线候选更新。先验证新 loader 和 libc 在 Android 能运行，防止升级途中下一次 exec 失败 |
| 桌面与图形输入 | KWin、libkwin、Qt/KF 关键 ABI、Zink、Mesa、Turnip、KGSL 同步、手写笔模块、Plasma Keyboard | 锁定相互依赖版本，按一组做显示和输入回归 |
| 项目集成 | DNS、D-Bus、Zsh 默认配置、MIME、Ghostty 5.4 兼容构建、btop、Yazi | 用自有包登记文件、版本、依赖和来源。覆盖发行文件优先使用定制包或有配套撤销的 dpkg-divert |
| 可选应用 | Dolphin、KWrite、Firefox、Gwenview、Krita、Neovim、FFmpeg、mpv 等 | 默认安装，允许卸载和重装，记录用户选择。保留可用终端或独立维护入口 |

建议拆分项目元包 `estoile-runtime`、`estoile-plasma` 和可选应用清单。精确依赖、Protected、pin、hold 及事务检查配合使用。基于实际依赖图生成最小保护集，拒绝删除、降级或替换关键包的计划并列出冲突。不要冻结全部用户软件。定制 btop 同时管理命令入口，禁止未登记地覆盖 /usr/bin/btop。Ghostty、Yazi、Turnip 需核对来源、再分发许可和对应源码。

### 5.3 用户操作和事务

| 操作 | 目标行为 |
|---|---|
| `apt search`、`apt show`、`dpkg -S`、模拟安装 | 普通用户直接使用，命中真实数据库 |
| `sudo apt update` | 检查网络、时间、密钥与索引。失败保留已验证旧索引并显式报告 |
| `sudo apt install`、`remove`、`reinstall`、局部更新 | 保留 PTY 和确认提示，检查可用空间及保护集合，执行事务后审计与刷新 |
| `upgrade`、`full-upgrade`、`autoremove` | 首版只提供预演和变更解释。涉及系统集合时引导至候选更新。后续通过受控测试再逐项放开 |
| 直接调用 dpkg、自定义源与任意维护脚本 | 属于高级维护，不能保证绕过保护后仍可启动。首版不自动启用第三方源或恢复密钥 |

- 通过一次性 DDNATV_BECOME 在子进程切换模拟身份，保留终端尺寸、信号、退出码和必要代理设置，固定 PATH、HOME、locale，清理无关桌面变量。优先实现常用 `sudo apt` 和 `sudo apt-get`，验证后再考虑 DroidDeck 式直接 `apt install` 包装。模拟身份仅提供兼容语义，同一 Android UID 下无法建立可信权限隔离。APT 下载沿用现有模拟 root 限制，普通应用和 maintainer scripts 均需可信。
- 带写操作由会话维护进程协调，覆盖 Android 生命周期、前台状态、退出等待、日志和应用更新互斥。保留 apt/dpkg 原生文件锁。校验最终求解结果和实际交给 dpkg 的操作，覆盖纯删除、依赖替换、并发请求以及 apt-get，不依赖字符串黑名单或仅解析模拟输出。前置钩子的可见范围须在原型中验证。
- NativeGuest 已有系统调用兼容，但 systemd、udev、挂载、内核模块、真实设备与 setuid 不能按常规系统假定。验证服务账号、debconf、链接、权限、postinst、触发器和卸载。对可安全延后启动的服务使用显式策略，对实质依赖系统特权的组件明确标为不支持，禁止统一吞掉脚本错误。
- 成功后检查 dpkg --audit、apt-get check、关键文件和运行时摘要。按需更新 MIME、图标、字体、GSettings、KService、D-Bus 激活目录。以 celestia 身份刷新桌面索引；移除应用后验证入口消失。涉及运行中库时提示重启桌面。
- 将系统手动包基线、用户手动包、主动移除项、本地包来源及摘要、配置差异分别版本化，事务失败不提交新清单。用户程序生成的数据库和 /var/lib 下的数据须另做导出策略。只保存包名不能恢复它们。

## 6. 迁移、异常处理和退出旧环境

1. **盘点与备份**。停止写入后列出三个 HOME、桌面与独立终端的手动包、/root、/usr/local、/opt、/etc 差异和用户应用数据。备份含隐藏文件、权限、链接，校验可恢复性。日志只保留统计和必要路径，不写入密钥或浏览器内容。
2. **确定来源**。以 6.8 HOME 为主，保留 Plasma 配置、快捷键、收藏、MIME、Zsh、Ghostty、Krita、Firefox、手写笔及显示偏好。6.3 和独立终端的资料先分别导入带来源标签的目录，冲突不覆盖。单独识别密钥、历史和浏览器配置。清除候选中的旧 socket、PID 文件和可重建缓存，检查旧物理路径。
3. **先验证副本**。用隔离 HOME 测试新根，不允许两个版本同时打开同一浏览器配置或写同一 HOME。切换前停旧会话，补同步新增资料，保留可回退配置。回滚时保留切换后创建的文档，避免旧应用直接打开已升级的配置库。
4. **记录状态**。下载、校验、配置、候选就绪、试启动、健康确认、正式启用分开记录。检查归档路径、符号和硬链接、容量、散列与签名。从 Android 侧同步关键文件与目录，模拟断电或强停。候选失败保留旧入口，避免启动循环。故障修复不得依赖损坏系统的 libc 或 shell。
5. **区分两类回退**。整套更新用上一个已知可启动根。日常包安装中断先确认无活跃事务，保留日志，审计未配置包并预演修复，确认保护集合后才继续。不能只回退 dpkg 数据库，不能随意删锁或无条件执行 fix-broken。系统无法恢复时从已验证镜像重建并按清单恢复用户包。常规 APT 不承诺任意时点整盘快照。
6. **清理与容量**。预检计算现存数据之外所需的候选展开体积、压缩下载、APT 临时文件、HOME 副本、备份及余量。空间不足暂停，不自动删除旧资料。6.3 的链接和目标分别核对，移除已验证的旧应用文件并保留未知或修改过的文件。独立终端保留到项目收尾。释放旧根前确认备份可还原、无引用且得到数据删除授权。

## 7. 工作顺序与验收

| 阶段 | 实施及交付 | 通过条件 |
|---|---|---|
| M4a 收敛与盘点 | 下线 6.3 的产品入口、发布安装和旧资产依赖；保留可复用的 6.3 事务测试与工具链。建立旧环境清单、导出与试恢复 | 6.8 可单独安装和启动，确认 Gradle、诊断、测试中无意外旧根依赖。独立终端仍可用 |
| M4b 双路线验证 | 计算回移植工作量，构建固定 Sid 原型。用丢弃副本验证最小 APT、模拟身份、签名、PTY 与包管理中断 | 有真实二进制兼容结果、完整源清单和可重复构建记录。确认正式发行基础后才进入产品切换 |
| M4c 完整根 | 真实 dpkg 配置、项目包、兼容补丁、保护清单、签名和只读审计报告 | dpkg --audit 为空，apt-get check 成功，dpkg -S 能定位发行文件和定制入口。检查链接、校验差异及待处理触发器。冷启动 6.8.4 |
| M4d 桌面内 APT | 从 Ghostty 做查询、更新、安装、卸载、重装和缓存刷新 | 无电脑完成一个未预装 CLI 和一个未预装 GUI 的安装及使用，例如 hello、Okular。重启保留，卸载后菜单清理，普通用户身份未改变 |
| M4e 恢复与升级 | 维护互斥、离线候选切换、用户包重放、恢复界面 | 拒绝删除核心、模拟错误签名、断网、空间不足、强停、坏包脚本、并发写入、坏镜像及配置冲突。一次成功升级和一次回退，不丢新文档 |
| M4f 真机迁移 | 迁移 6.8 资料，保留旧备份，完成 6.3 清退 | 现有日常应用、用户包、自定义配置、输入和 GPU 基线通过。普通用户只看到一个桌面 |
| M3 后续 | 文件交换、双向剪贴板、中文输入、横屏全屏、音频、热稳定性 | 用统一系统验收，真实外设测试单独记录 |
| M5 收尾 | 导出独立终端遗留数据，移除独立 Debian 安装、普通和 APT 测试入口，保留同一系统的恢复能力 | 无旧根依赖，全新安装、离线复启、带数据升级和恢复通过 |

回归必须覆盖 100% 与 125% 缩放、菜单和注销页、DMA-BUF 交接后像素变化、Surface 重建、Qt Vulkan 与软件回退、Plasma Keyboard、触屏、M-Pencil、外接鼠标捕获和键盘。沿用 [渲染复测](RENDERING.md) 和 [终端工具实测](tests/apps68.sh)，检查 KWrite、Dolphin、Gwenview、Ghostty、Firefox、Krita、mpv 真实窗口与文件读写。外接 Super 暂缓。建议再跑 10 次冷启动、20 次后台切换及 30 分钟持续操作。自动化通过与用户实测分开记录。

**下一轮首个交付**为旧系统只读清单与可恢复导出原型、6.3 依赖清退清单、候选仓库可用性报告和丢弃根内的 APT 实验。正式替换 6.8 系统与清理真实用户文件均在后续独立步骤。

## 8. M4a 与 M4b 首轮结果

2026-12-19，DBY2-W00，调试版 0.17.0-dev。日用系统继续使用原来的 Plasma 6.8.4 文件树。**尚未开放日用桌面的 APT 写操作。**

### 6.3 清退范围

- MainActivity 只列出已配置的 6.8，WaylandActivity 和 KWinSession 按 plasma 选择 6.8 路径，忽略旧版 preview68 参数。PlasmaProfile 检查真实路径、就绪标志和 plasmashell。单窗口 KWin、Qt Quick 和独立终端仍是开发诊断入口。
- 移除 6.3 桌面的安装、升级、单独 Ghostty 部署及 Zsh 分支。保留 `desktop/plasma.lock` 和 `tools/desktop-check.sh` 的离线基线测试。旧版完整安装事务可在 Git `89e7a8b:tools/install-plasma.sh` 查阅。KWin 诊断仍需要旧版 KWin 库和笔插件，6.8 使用独立插件。共用 Sky、会话配置和布局继续打包。
- 在平板已有数据上覆盖安装。主机离线构建、签名、镜像、QEMU 测试通过。真机 100% Vulkan 两轮菜单及注销确认页共采集 73 帧，lateFrames 为 0。125% 共采集 184 帧，32 帧运动采样中背景变化为 0。帧数不代表 FPS。真实 WaylandActivity 路径采集 346 帧，Android PixelCopy 在操作后和恢复后的对比区域均为 0 个变化像素。全新设备仅安装 6.8 的验证仍待执行。

### 迁移导出

退出所有会话后，在仓库根目录执行以下命令。脚本面向当前三套目录俱全的旧设备。调用者负责确保导出期间不启动会话。备份为明文，含浏览器等私密资料，目录权限 0700，不要上传。长期保留需单独保存，清理 build 会删除它。

```sh
python3 tools/m4-backup.py "$SERIAL"
python3 tools/m4-backup.py --verify "$EXPORT_DIR"
```

将第二行的 EXPORT_DIR 设为第一行输出的目录。三个来源分开保存 HOME、/root、/opt、/usr/local、/etc、dpkg 记录和 APT 状态，排除索引缓存。保留归档权限、时间和链接，试恢复在私有临时目录写入普通文件、检查 SHA-256，最后创建链接，避免跟随客体的绝对链接。重新核验比较归档摘要与清单。此操作未恢复系统所有权、执行配置脚本或合并 HOME。迁移到新前缀还要处理 NativeGuest 的绝对链接。

| 来源 | 归档条目 | dpkg 已安装 | 根据 extended_states 推算的手动包 |
|---|---:|---:|---:|
| 6.8 | 3820 | 78 | 0 |
| 6.3 | 5051 | 885 | 807 |
| 独立终端 | 626 | 84 | 6 |

三个归档均已再次试恢复通过。6.8 手动包统计不含直接展开的桌面和应用。6.3 的手动包包含项目预装，不能全部按用户请求重放。尚未完成 /etc 等目录与发行基线的逐文件差异归属。原始目录全部保留。

### 仓库、兼容性与复现

固定 12 月 18 日签名索引，Sid 和 Experimental 的 Valid-Until 为 12 月 25 日 08:09:25 UTC。保留 build/debian 和 build/k68 下与 [摘要](desktop/m4.sha256) 一致的历史索引以及 build/m4/debs 包缓存。下面的求解只用于复核离线候选，不延长在线仓库的有效期。缺失历史索引时不能靠滚动镜像保证重现。

```sh
export QEMU_AARCH64="$PWD/build/usr/bin/qemu-aarch64"
tools/desktop-check.sh m4
tools/prepare-plasma.sh m4
python3 tools/m4-compare.py
python3 tests/m4.py
tools/m4-trial.sh "$SERIAL" trixie
tools/m4-trial.sh "$SERIAL" sid
```

- 在临时根用 Debian 13 APT 从空 status 解析 Sid 的 Essential、required 和桌面种子。Experimental 仅允许 [87 个包](desktop/m4-experimental.txt)，其中 86 个是 6.8.4，另一个是 plasma-version。两次求解得到相同的 [1130 包清单](desktop/m4-system.lock)，1043 个来自 Sid。全部包已按签名索引核验，复用 1057 个旧缓存，补齐 73 个。下载总量 743.5 MiB，Installed-Size 合计 2913.2 MiB。Ghostty、项目补丁和额外工具另计。
- 与 trixie 对比，106 个包名缺失，1009 个版本不同。按 Experimental 和 qt6-、kf6- 源包名前缀估算，337 个相关二进制包涉及 109 个源包。详见生成的 build/m4/comparison.tsv。该统计用于评估复核范围，尚未解析源码 Build-Depends。Qt Core 6.8.2 → 6.11.2，KCoreAddons 6.13 → 6.32，glibc 2.41 → 2.44。该评估后用户已确认采用固定 Sid。
- 独立临时根使用真实 Android 应用 UID 和 NativeGuest，按 DroidDeck 的 DDNATV_BECOME 路径为单条命令模拟 root。普通身份 10312 → 子进程 0 → 10312。两套根均通过 ADB PTY 和 apt-get check。Debian 13 完整底包成功安装、运行、查询归属和卸载本地 tree 2.3.2，dpkg --audit 为空。tree 来自当前 6.8 缓存，复现前需准备 build/k68/debs/tree.deb。
- [Sid 核心](desktop/m4-core.lock) 解包 83 个包用于 ABI 验证，未伪造已安装记录。Android 拒绝恢复 Perl 硬链接，部署复用 6.8 的 hard-dereference。APT 默认切换下载组失败，复用与 DroidDeck 同样指定模拟 root 的 90estoile。真机 APT 3.3.9、dpkg 1.23.12 可运行。测试包的 postinst 故意失败，确认 half-configured，随后 dpkg --configure -a、运行、purge 和空审计全部通过。每次试验产生独立的 files/m4/trial-*，本轮试验目录已清理。
- Sid 空审计仅覆盖测试包。下一步仍需真实配置基础包和桌面包，处理服务账号、链接、触发器及运行库补丁，测试签名更新、实际强停恢复与 Ghostty 内安装。不能据此批准整系统升级。M4f 前不删除旧数据。

## 9. M4c 第一批交付与可选开发环境

2026-12-19，已确定发行基线为固定 Debian Sid ARM64 快照，保留 Plasma 6.8.4 白名单。现有日用快照继续保留。固定的是系统仓库和二进制接口组合。应用按项目选择 Python venv、Cargo 工程和本地 npm 依赖，使用对应的项目锁文件。以后更新基线时要重新验证本地扩展和编译器。版本固定期间仍需安排安全更新，不能长期靠过期的索引安装新包。

DroidDeck `effe93d04` 的 Ubuntu 构建在原生 ARM64 主机配置基础包、桌面、定制包及保护策略。本项目先在 x86-64 主机通过 QEMU、NativeGuest 和临时私有根运行 ARM64 dpkg，再复制到平板。启动时不需要 QEMU。仅初次解包核心集合时放宽循环预依赖，配置阶段正常检查依赖，执行触发器和证书更新。两次独立构建均配置 83 包，版本一致，dpkg 审计为空，APT 检查通过。两次版本相同不保证镜像逐字节相同。

- 试投放前核对实际 dpkg 状态并转换 167 个绝对链接。先改写全部链接，再校验最终目标，覆盖 alternatives 链式链接。NativeGuest 在 dpkg 替换 ELF 时已处理 glibc，原版加载器和 libc 经独立补丁后逐字节匹配。平板通过 tree 安装、卸载、PTY 和用户身份测试。
- 在保持 1130 个桌面包版本不变的条件下分别模拟下表每组。按签名索引核验新增包的版本、路径和摘要，结果写到 build/m4/{dev,wine,flatpak}.lock。各行独立计算。体积未含下载缓存、用户数据或语言生态缓存。

| 可选组 | 额外包数 | 下载 | 安装估算 |
|---|---:|---:|---:|
| 编译工具、Python、Rust、Node.js | 440 | 170.5 MiB | 820.9 MiB |
| Wine ARM64 | 10 | 187.0 MiB | 1627.0 MiB |
| Flatpak 和 bubblewrap | 9 | 2.1 MiB | 11.3 MiB |

### 应用兼容性边界

1. 优先 Linux ARM64 预编译包，核对动态加载器、库和启动脚本。AppImage 优先测试[解包运行](https://docs.appimage.org/user-guide/troubleshooting/fuse.html)，另验 AppRun、辅助进程、Wayland 及 GPU。x86-64 程序另需指令集兼容方案。
2. DroidDeck 在 droiddeck-session 设置 FLATPAK_BWRAP 及 XDG_DATA_DIRS，droiddeck-bwrap 处理套接字、文件描述符及 .flatpak-info，另有 test_bwrap_socket、test_bwrap_lock、test_bwrap_flatpak_info。0.25.0 已适配[原生启动链路](FLATPAK.md)。模拟能安装不代表具备[标准 Flatpak 的隔离语义](https://docs.flatpak.org/en/latest/sandbox-permissions.html)。额外运行时、应用下载不在表内。
3. Wine 12.0~rc2 的 ARM64 loader 和 libwine 出现在选包结果中。未测试 Windows 应用，也未引入 x86/x64 指令翻译、Proton 或游戏组件。Wine 维持用户自选。
4. Node 脚本原先经 execve 和 posix_spawn 传入宿主绝对路径，npm 解析路径祖先时报 ENOENT。现在仅在客体 /usr/bin/node 和 /usr/bin/env node 解释器下去除客体根前缀，保留相对路径、宿主解释器及外部映射行为。

### 复现

先完成第 8 节的离线求解和缓存准备，构建当前调试版。CORE 指向 m4-build.sh 首行所示目录的 root，TRIAL 是 m4-trial.sh 输出的 trial- 开头的目录名。测试目录仅用于开发，不能作为启动器的活动根。

```sh
export QEMU_AARCH64="$PWD/build/usr/bin/qemu-aarch64"
tools/m4-build.sh
tools/desktop-check.sh m4-addons
tools/prepare-plasma.sh m4-dev
tools/desktop-check.sh m4-sdk
tools/m4-dev-probe.sh "$CORE"
tools/m4-trial.sh "$SERIAL" configured "$CORE"
tools/m4-sdk-trial.sh "$SERIAL" "$TRIAL"
```

主机开发探针仅解包额外二进制验证可执行性。真机使用独立基础根，通过真实 APT 事务安装开发依赖。仍需在完整桌面验证项目兼容包、保护策略、整套图形应用及 Ghostty 内安装、更新和回滚。

### DBY2-W00 实测结果

平板临时根从 83 个核心包开始，先装 18 个 Python 依赖，再装其余工具。最终 dpkg 登记的 579 个包名与版本均匹配独立开发环境求解结果，dpkg --audit 为空，apt-get check 成功。此处和表中 440 个增量包使用的基础系统不同。开发工具不进入默认桌面。原日用系统没有被覆盖。

普通用户 UID 10312 在应用私有 HOME 中通过了以下离线测试。

- Python 3.14.11 创建 venv，导入 ssl、sqlite3，pip 26.3 从本地 wheel 安装并导入 setuptools 84.2.0。
- Node.js 24.24.0 运行 ARM64 脚本，npm 和 npx 12.2.3 能直接运行。npm --offline test 启动相对路径脚本，Python os.posix_spawn 启动 npm。
- GCC 16.2.0 编译、链接并运行 C 程序。Rust 1.99.1 和 Cargo 创建项目，cargo run --offline 成功编译并输出 Hello, world!。

除了脚本参数，Node 还需要客体视角的 getcwd。真机 libuv 为子进程指定 /home/celestia/work 时，glibc 在内部执行目录切换，绕开已有 chdir 钩子。补充 posix_spawn_file_actions_addchdir_np 的绝对路径处理后，npm test 不再报 spawn sh ENOENT。保留相对路径以遵守多个文件操作的顺序。

实际验证按阶段完成。调整脚本时中断了两次测试驱动，已在相同隔离副本继续运行，单独对比完整安装清单并执行最终开发用例。未从空目录重新串跑最终版全部脚本。未验证联网包索引、PyPI、crates.io、npm registry、原生扩展或 Windows 程序。已清理平板试验根及主机一次性解包目录，保留主机核心和缓存。完整 Plasma 的 dpkg 配置、兼容包和切换验收仍属 M4c 后续。

## 10. M4c 完整桌面候选

### 与 DroidDeck 的差异

沿仓库内 DroidDeck 的 effe93d04 版本检查 tools/ubuntu 下的 setup.sh、build.sh、desktop-pack.py 和保护清单，结合第 3 节的启动链。沿用真实 ARM64 APT 事务、policy-rc.d 拒绝启动系统服务、dpkg-divert 保存上游工具和精确版本依赖。这里使用第 9 节的 Sid 核心与白名单 Plasma，构建时先校验锁定包，再经 QEMU 与 NativeGuest 执行维护脚本。NativeGuest 不执行 systemd-sysusers，参照旧桌面的安装流程先用 adduser 创建 messagebus 与 polkitd。celestia 的身份仍由运行时按 Android UID 提供。

- estoile-runtime 负责 NativeGuest、主机名和 APT 策略，estoile-plasma 负责 Turnip、KGSL、手写笔、Wayland 测试程序和桌面资源。两者声明 Protected 和精确依赖。DroidDeck 的 Ubuntu pin、hold 清单不能直接用于 Sid，联网升级保护仍待验证。
- estoile-tools 用 diversion 保留 Debian btop，提供适配版 btop、Yazi、Zsh 默认配置及 Linux 5.4 兼容 Ghostty。原 Ghostty 包单独登记。项目包使用本地 SHA-256 校验，尚无独立签名发布链。
- 调试入口只接受已完成校验的独立候选目录。普通启动器继续使用原目录。候选只在空 HOME 初始化用户默认值，启动时不从 APK 覆盖 dpkg 管理的兼容库。旧系统的 usr 可作为增量来源，复制命中哈希的文件，不与新系统共享可写 inode。

### 复现

先按第 9 节准备 CORE，构建调试 APK 和桌面依赖。DESKTOP 和 PACKAGES 分别取下面两个构建命令首行的绝对路径。仅在退出日用会话且已安装匹配的调试 APK 后执行部署和仪器测试。每次部署要求全新的目录名。

```sh
tools/m4-desktop.sh "$CORE"
tools/m4-packages.sh "$CORE"
tools/m4-integrate.sh "$DESKTOP" "$PACKAGES"
python3 tools/m4-deploy.py "$SERIAL" "$DESKTOP" --reuse "$DESKTOP/old.sha256"
python3 tests/plasma.py "$SERIAL" --candidate "${DESKTOP##*/}"
python3 tests/plasma.py "$SERIAL" --candidate "${DESKTOP##*/}" --scale
python3 tests/plasma.py "$SERIAL" --candidate "${DESKTOP##*/}" --apps
```

### 审计及故障记录

构建端 1,130 个发行版包和 4 个附加包版本全部匹配。dpkg --audit 为空，apt-get check 成功。核对 63,845 条包内 MD5，差异只有加载器与 libc.so.6，两者都与锁定的 Debian 原包独立打补丁后的内容逐字节相同。模拟删除 libkwin6 时，APT 因 estoile-plasma 的精确依赖拒绝求解。所有 1,134 个包目前都是手动安装，尚未区分顶层包和可自动回收的依赖。

首次集成遇到 netbase 生成的 hosts 引发交互询问，消耗了验证脚本的标准输入。现按哈希移出未改动的默认文件，并将 apt-get 输入与验证脚本隔离。另一个问题是 DroidDeck 的 NativeGuest 在 exec.c 与 handoff.c 跳过 update-mime-database。改为在所有包安装后直接调用目标架构工具生成缓存。已在同一个候选目录重跑集成检查，尚待从空目录串行复跑。

DBY2-W00 上增量包约 102 MiB。部署后 70,618 个普通文件通过 SHA-256，链接与权限没有做全量回读。以 session-candidate 模式读取 dpkg-query 的包名版本排序清单，其 SHA-256 与主机构建结果相同。普通用户 UID 10312，登录 shell 为 /usr/bin/zsh，apt-get -s check 通过。

仪器测试需保持亮屏。首次运行中 Android 息屏，KWin 等待点为 __refrigerator，未能在测试时间内提交首帧。解锁后重试，Plasma Shell 确认 Vulkan 和 Turnip Adreno 660，两轮菜单与注销确认截图通过比较。78 帧中未检测到释放前缓冲区被修改。这里的 lateFrames 不衡量帧率或延迟。

125% 缩放测试共 184 帧，33 个指针运动采样帧中固定背景区域变化为 0。应用测试的主机驱动收到 SIGTERM，设备端继续执行，已另行取回本轮截图核对。KWrite 打开 Python 文件，Dolphin 显示 HOME，Gwenview 打开图片，Ghostty 中输入 pwd 得到用户目录，Firefox 显示本地 HTML，Krita 显示启动页。Krita 有 ExecutableAllocator 权限警告，未验证绘画。后加的应用截图差异断言待下轮完整串跑。

现阶段仍是独立候选。后续需在副本上验证 Ghostty 内 APT 事务、安装后的 MIME 与桌面索引刷新、签名及保护策略、用户数据迁移、切换和回滚。不要在原日用目录运行 apt install。

## 11. M4d 桌面内的包管理试验

### 与 DroidDeck 的对照

复核 DroidDeck effe93d04 的 tools/ubuntu/setup.sh、apt/apt.conf.d/50droiddeck、overlay-runtime/usr/local/bin/{apt,apt-get,sudo}、usr/share/droiddeck/apt/{remember,restore}，以及 tools/linuxfs 下的 droiddeck-root、tools/nativeguest/hook 下的 env.c、exec.c、handoff.c 和 test_native_hook_user_mode.py。

- DroidDeck 的命令包装器识别写操作，自动调用 sudo。NativeGuest 的普通用户走一次性 DDNATV_BECOME，其他环境还有 root socket 路径。这里仅支持显式 sudo apt 和 sudo apt-get，保留当前终端，只在维护子进程切换模拟身份。模拟 root 与 celestia 仍共享同一 Android UID，不能用来隔离不可信包。
- 沿用手动包基线及差集。DroidDeck 在 APT 钩子保存清单和源，桌面登录时再尝试恢复。本轮固定为 Debian 签名的本地测试源，不恢复第三方源。仅在维护入口完成事务与审计后更新 /var/lib/estoile/{manual,added}。尚未跟踪主动移除的基础包或恢复用户应用。
- 在原生 APT 和 dpkg 锁之外用 flock 串行执行包装器。APT 升级及自动移除只允许模拟。dpkg 调用前使用 APT 协议 2 检查直接和间接变更，拒绝更换或移除保护清单内的包，包括同版本重装。该策略只适用于走这些配置的 APT，不能拦截任意手动 dpkg 操作。
- NativeGuest 会跳过同名的 update-mime-database。候选包提供指向原工具的别名，需要时由维护进程显式刷新。返回普通用户后执行 kbuildsycoca6。当前没有处理所有图标、D-Bus 激活与字体缓存变化。
- Ghostty 测试只存在于调试 APK。每个阶段都会重启测试会话，检查交互式 Zsh、PTY、身份、手动包变化和 KService 索引，使用 Dolphin 作为索引对照。KCalc 通过 KDE 应用入口启动。测试目录不得指向日用系统。

### 复现步骤

先准备第 10 节的干净独立桌面，构建并安装对应调试 APK。桌面与终端均退出时执行。下列命令在项目根目录运行，DEB 取构建输出末行。主机测试可加 --sdk，需提前完成第 9 节的软件包缓存。

```sh
tools/m4-apt-package.sh "$CORE" "$DESKTOP"
python3 tests/m4-apt-policy.py
tests/m4-apt-host.sh "$DESKTOP" "$DEB"
tools/m4-apt-stage.sh "$SERIAL" "${DESKTOP##*/}" "$DEB"
tests/m4-apt.sh "$SERIAL" "${DESKTOP##*/}"
```

离线仓库使用 Debian 2026-12-18 的原始 InRelease 和 ARM64 Packages.xz，索引包含完整 Sid，设备只放入 hello 和 kcalc 两个归档。索引有效期至 2026-12-25 08:09:25 UTC，保留有效期校验。过期后需要更新受信任的测试输入。此方案用于验证签名和事务，尚未提供长期可用的联网软件源。

### 主机 ARM64 试验结果

- 在完整桌面的 QEMU + NativeGuest 副本完成索引更新、安装、重装、卸载。hello 正常执行，KCalc 的桌面文件随安装出现并在卸载后移除。模拟篡改一份单独的 InRelease，sqv 拒绝签名，原受信索引仍可查询。保护钩子拒绝用锁定的本地归档重装 Bash。另在临时目录从 XML 成功生成 MIME 缓存。
- 另一个完整桌面副本以普通用户执行 sudo apt-get 安装 build-essential、python3-venv、python3-pip、python3-dev、pipx、cargo、rustc、nodejs、npm、libnode-dev、pkg-config 和 libssl-dev。新增 440 个包，无升级或删除。最终 1,575 个已安装包的名称和版本与预期完全一致。
- tests/m4-dev.sh 在该副本验证了 Python 3.14.11、venv、pip 26.3、本地 wheel、Node 24.24.0、npm 与 npx 12.2.3、GCC、Rust 与 Cargo 1.99.1。npm 离线脚本及 C、Rust 编译运行通过。该结果来自分步运行。自动化主机脚本从空副本完整跑过默认用例，尚未把 --sdk 参数从头再串跑。没有联网测试外部语言包管理器。

### DBY2-W00 真机结果

用已审计的独立桌面部署 estoile-apt，验证 /usr/local/bin/sudo 和 guard 的 dpkg 归属。持有维护锁时第二个请求退出码为 75。平板安装与卸载使用本地仓库，均在 Ghostty 的交互式 Zsh 中运行，终端为 /dev/pts/4，普通用户 UID 10312。

1. sudo apt update、apt show hello、sudo apt -y install hello kcalc 成功。新增包清单含两项，hello 可执行，KDE 索引发现 KCalc，经 kioclient 打开并从截图确认计算器窗口。首轮仪器测试额外要求同名 D-Bus 服务，窗口已打开但该断言失败。已移除这一假设。窗口内容仍需人工看截图。
2. 更新调试 APK 后重启同一候选，确认 hello 及 KCalc 索引保留。sudo apt-get -y reinstall hello kcalc 成功，KCalc 再次显示。
3. 又一次重启后 sudo apt-get -y remove hello kcalc 成功。终端截图确认删除两项，KCalc 桌面文件与 KService 索引项消失，Dolphin 对照仍在，两项从手动新增清单移除。未验证已打开的启动器界面是否立即重绘。

此轮未切换日用根、未迁移用户数据。下一步需处理签名快照在线分发和有效期、维护过程与 Android 会话的退出互斥、异常中断后的审计和恢复，以及可独立操作的用户入口。当前仅有调试 APK 可指定候选，不能在原桌面执行这些安装命令。

## 12. M4d 在线快照与 M4e 退出互斥

### 参考与边界

对照 DroidDeck effe93d04 的 tools/ubuntu 下 setup.sh、apt 配置、remember 与 restore，继续追踪 SessionService.stopSession、onDestroy、GuestWorkers.stopGuests 和 killGuests。DroidDeck 把在线源与手动包恢复放在 Ubuntu 环境中，按会话代次停止工作进程。当前项目只有一个嵌套 Wayland 会话，KWinSession.close 直接终止受管进程。这里沿用阻止新请求后再拆除会话的顺序，以 NativeGuest 和 Android 共用的 BSD flock 串行化包装器与退出。不能用 Java FileChannel 的记录锁替代。

- 以 --snapshot 构建的 estoile-apt 使用 [Debian Snapshot](https://snapshot.debian.org/archive/debian/20261218T140000Z/) 的 Sid main ARM64 源。独立配置指定 Signed-By 和独立列表目录，忽略旧离线测试源，不启用滚动 Sid、Experimental 或第三方源。普通 APK 启动路径不变。只有调试版的内部 Activity 可以指定已验证的 M4 候选目录。
- sudo apt update 在新目录下载，保留 APT 自带 TLS、发行签名、有效期和包哈希校验。检查 InRelease 与构建清单 SHA-256 一致并检查 ARM64 包索引存在，再首次发布。重复更新验证相同快照，保留现有读者使用的原目录。原目录损坏需恢复，不会自动替换。安装和重装前重新检查 InRelease 摘要及有效期。快照有效至 2026-12-25 08:09:25 UTC。过期应构建经验证的新版本，不能删除时间校验或切换滚动源。没有独立长期签名发布服务。
- 顶栏返回、Android 12 的 onBackPressed 和切换会话模式前尝试获取 /run/estoile/apt.lock，成功则持有至工作线程清理结束。失败则保留桌面并提示。该机制不覆盖 Android 强停、系统杀进程、KDE 自行注销、关闭终端或绕过包装器的操作。异常中断后的恢复与应用更新互斥仍待实现。

### 复现与结果

从第 10 节已部署的独立根开始。变量含义同第 11 节，DEB 取本次打包输出的最后一行。需安装配套调试 APK，保持亮屏。退出测试只移除专门安装的 hello 与 KCalc。

```sh
tools/m4-apt-package.sh "$CORE" "$DESKTOP" --snapshot
tools/m4-snapshot-stage.sh "$SERIAL" "${DESKTOP##*/}" "$DEB"
tests/m4-apt.sh "$SERIAL" "${DESKTOP##*/}" install
adb -s "$SERIAL" shell am instrument -w -e candidate "${DESKTOP##*/}" org.celestia.estoile/.AptExitTest
python3 tests/m4-snapshot.py
```

- 主机从带时间戳的地址下载 InRelease 和 Packages.xz，均与 desktop/m4.sha256 完全一致。主机模拟测试覆盖首次发布、重复更新、下载失败、缺索引、错误摘要和过期。错误签名由第 11 节的真实 APT 负例覆盖。
- DBY2-W00 在候选桌面关闭时没有 Android DNS 代理。启动会话后，Ghostty 中通过 HTTPS 刷新索引并安装 hello 和 KCalc，实际打开了计算器。首次运行的 apt show 在分页器等待，结束该测试分页器后继续。改为仅在脚本内管道输出，第二轮自动更新、安装和卸载通过。两轮均使用真实 PTY，UID 为 10312。
- 真实 WaylandActivity 测试中，Ghostty 运行 sudo apt-get remove hello kcalc，在确认提示处触发返回按钮与 Android 返回回调，Activity 保持运行。通过 Wayland 发送确认键后，APT 清理及 KService 刷新成功，再按返回关闭，Wayland 套接字消失。退出测试结果为 exit=blocked、after=closed。最后两个测试包均已移除。
- 首次部署分步完成，后续封装为 m4-snapshot-stage.sh。脚本已做源文件匹配和语法检查，尚未从新设备一键串跑。未切换日用系统或迁移用户数据。

## 13. M4e 中断恢复与双副本回退

### 方案与对照

DroidDeck effe93d04 的 LinuxRuntimeInstaller 通过 JOB_LOCK 协调安装与维护。SessionService 检查维护状态，安装器在替换前创建 .new、保留 .old、记录移动资料的路径，recoverInterruptedSwap 恢复中断的目录操作。对照了 RuntimeInstallRollbackTest、RuntimeUserDataCarryTest、RuntimeRemovalTest 和 tools/ubuntu 下的 remember、restore、autostart 配置。DroidDeck 在登录后按手动包清单重装并尝试恢复源。本项目固定 Debian 索引，保留签名源白名单，不自动导入密钥或第三方源。

Sid 调试入口与日用入口独立。新系统在独立目录离线展开，--new-slot 生成新目录名，按普通文件和链接估算空间并额外预留 2 GiB。各副本保留自己的 HOME，切换只更新 Android 私有区的 sid-selection，不搬移用户目录。M4f 前不让两个版本共用 Firefox、KDE 或 Krita 的配置库。回退后新文档保留在创建它的副本，重新进入该副本可以访问。

选择「Sid 桌面 · 试启动与回退」后，Wayland 工作线程在独占会话内用 AtomicFile 记录试启动意图。检查目录名、规范路径、就绪标志、运行时包和调试 APK 内锁定的 11 个关键文件摘要。确认首帧已呈现、Plasma Shell 存活至少 2.5 秒并检查 KWin、Plasma Shell、KDED 和活动管理器的 D-Bus 服务后再记录为活动副本。上次未确认的副本不会自动重试。启动记录格式损坏时仍可手选。出现中断记录时，选择界面显示检查提示。切换不会删除原系统。更换基线或启动组件时须在审计后同步更新 app/src/main/assets/sid-boot.sha256。

### APT 维护

以下命令需要新版 estoile-apt 0.17.0+m4.4。普通桌面与旧的测试副本未自动升级。涉及未知维护脚本、损坏的核心文件或需要补装依赖时优先保留现场并选择另一副本。

- 通过 sudo apt 或 sudo apt-get 安装前检查至少 256 MiB 空闲空间，保留 APT 自身空间检查。这是最低余量，不能保证所有大包都能成功展开。
- 在 APT 将变更交给 dpkg 前检查完整操作并持久化 /var/lib/estoile/pending。保留原有维护锁、原生包管理锁和 dpkg 更新日志。遇到中断，拒绝继续写入。正常完成审计和系统缓存刷新后，将记录移到 last-plan。手动包差异保存在 added 和 removed。
- 先在 Ghostty 执行 `sudo apt recover` 检查状态及模拟修复。仅当用户已检查待运行脚本，且计划只需继续配置时，执行 `sudo apt recover apply`。拒绝安装、替换、移除、保护集变更和清单外的未完成配置。失败时保留记录，不删除锁、不回写旧数据库。该命令无法保证修复任何中断。
- `estoile-replay MANIFEST` 预演手动新增包清单，`estoile-replay MANIFEST apply` 用当前源重新安装。只接受逐行包名，拒绝受保护包与既有包替换，保留 APT 确认提示。需事先将审核过的清单放入目标系统。不会自动迁移主动删除项、外部归档或应用数据库。

### 复现

按第 10、12 节构建与部署。第二次运行 m4-deploy.py 加 --new-slot 和 --reuse，取输出中的 Ready 名称作为 B。仅在调试用新副本运行这些命令。A 为已验证副本，B 与 A 必须不同。用在线包部署 B，用离线包运行主机测试。HOST 为 m4-apt-host.sh 的第一行输出。

```sh
tests/m4-apt-host.sh "$DESKTOP" "$OFFLINE_DEB"
tests/m4-replay.sh "$HOST"
tests/m4-recovery.sh "$HOST"
tests/m4-conffile.sh "$HOST"
tools/m4-snapshot-stage.sh "$SERIAL" "$B" "$ONLINE_DEB"
adb -s "$SERIAL" shell am instrument -w -e a "$A" -e b "$B" org.celestia.estoile/.SlotTest
tests/m4-apt.sh "$SERIAL" "$B" install remove
```

tests/m4-interrupt.sh 只用于空闲设备、已获取签名索引且非活动的可丢弃 B。脚本会在专用 postinst 写入标记后强制停止调试应用，故意留下待恢复状态。参数依次为 SERIAL、B、CORE。随后进入 B 执行上述预演和确认，核对只有 estoile-interrupt-test 需要配置，恢复后用 `sudo apt-get purge estoile-interrupt-test` 清除测试包。每次使用全新的副本。

### 实测与限制

- 主机 ARM64 副本完成真实安装、重装、卸载、错误签名及保护拦截，预演清单后重装 hello 和 KCalc 并核对 added。故障脚本返回 42，重复失败时记录保留，恢复后清空。配置冲突选择 N 保留用户文件，新版本保留为 .dpkg-dist。低空间使用模拟 stat，未填满真机。
- DBY2-W00 独立副本 A 为原 Sid 试验版，B 为同基线新部署的恢复版。B 的普通文件校验通过。运行真实 Ghostty 在线安装，预演重放并清理测试应用。在 B 分别复现配置失败和 Android 强停，后者保留 dpkg 的编号更新文件和 half-configured 状态。通过独立诊断 shell 以 celestia 执行相同的 sudo apt recover 及 apply，核对 installed、审计和清单，移除测试包。首轮配置失败及 Ghostty 安装使用 m4.3，正式强停恢复使用 m4.4。
- 强停前后两轮 A → B → A 均通过真实 WaylandActivity，B 新建的临时文档在回退后内容一致，A 无同名文件。测试通过后仅清除该临时文档。尚未人工验收启动器对话框。此轮更新验证同一 Sid 基线下的维护包升级和副本回退，不代表已验证跨日期的发行版升级、真实断电或完整用户资料迁移。未搭建长期签名发布服务，快照期限见第 12 节。

## 14. M4f 日用桌面

2026-12-19，DBY2-W00，0.18.0-dev。此前章节记录各阶段的历史状态。日用入口读取 files/m4/daily，维护菜单的单次启动不改变该文件。旧版 6.8 仍可单次启动，不支持 APT 写入。6.3 在 files/retired63 留档，不再位于运行目录。独立 Debian 13 终端和图形诊断入口收进维护区，M5 再移除。

### 对照和取舍

复核仓库内 DroidDeck effe93d04 的 LinuxRuntimeInstaller、RuntimeFileTree、SessionService、RuntimeInstallRollbackTest、RuntimeUserDataCarryTest 和 RuntimeRemovalTest，沿用第 13 节对 remember、restore 和登录自启动的对照。其安装器锁定维护工作，按标记迁移用户路径，失败则逆序搬回，保留未能搬回的唯一副本。此处 6.8 从直接解包切换到 dpkg 管理的文件树，源 HOME 保持原位，复制到空闲的 Sid 副本后回读比对。保留原 Sid HOME，独立发布日用指针，避免诊断试启动切换用户文件。只迁移 celestia 的 HOME，排除 .cache 与 .zcompdump，保留配置、历史和应用资料。Android 图形及缩放偏好通过覆盖安装保留。旧系统 root、etc、opt、usr/local 仅备份，不自动覆盖运行时、源、密钥或系统包。旧 6.8 未检测到额外 dpkg 手动包。直接解包的应用由新系统提供。用户自建链接或额外手动包需先复核。

### 操作顺序

仅适用于仍有三套旧目录的调试设备。先关闭应用及所有客体，迁移期间不要打开。确认设备序列号、空间、目标副本、备份位置。宿主工具检查 UID 进程和就绪标志，不能阻止其他人同时从设备启动应用。目标为用第 10 至 13 节流程准备好的非活动 Sid 副本，已安装快照版 estoile-apt。以下命令在仓库根目录执行，EXPORT 为首条命令输出的私有目录。备份包含明文私密数据，清理 build 前要转存。

```sh
python3 tools/m4-backup.py "$SERIAL"
python3 tools/m4-backup.py --verify "$EXPORT"
python3 tools/m4-migrate.py "$SERIAL" "$B" "$EXPORT" stage
adb -s "$SERIAL" shell am instrument -w -e a "$B" -e b "$A" org.celestia.estoile/.SlotTest
M4_CANDIDATE="$B" tests/apps68.sh "$SERIAL"
python3 tests/plasma.py "$SERIAL" --candidate "$B" --apps
python3 tools/m4-migrate.py "$SERIAL" "$B" "$EXPORT" publish
adb -s "$SERIAL" shell am instrument -w -e launcher yes -e panels yes org.celestia.estoile/.FrameTest
python3 tools/m4-migrate.py "$SERIAL" "$B" "$EXPORT" retire63
```

每项仪器测试需返回 INSTRUMENTATION_CODE -1。stage 逐项核对导出清单中的模式和普通文件 SHA-256，保留 home/before-import。若导入中断，保留原系统和所有临时目录，检查 .import-in-progress、home/importing、home/celestia 和 home/before-import，使用新的独立副本重做，切勿直接补写 .ready。publish 要求通过真实会话健康检查，发布前后都不覆盖既有日用标记。日用启动失败从维护区选择旧系统或其他副本。切换不会同步资料。长期回退前分别备份所有改动，离线保存并移走 files/m4/daily 后重开应用可恢复旧版入口。retire63 仅移动旧目录与相对链接，不释放磁盘空间。

### 快照维护

`python3 tools/m4-snapshot-check.py` 使用 DEBIAN_KEYRING 指定的可信密钥环或系统 Debian archive keyring，验证 Sid 与 Experimental 的发行签名、时间、发行套件、ARM64 索引及当前锁定摘要。传入 `--fetch YYYYMMDDTHHMMSSZ` 时将新候选下载到独立 build/snapshot-*，只输出待审查摘要。不得单独更新日用 APT 源。新基线需重新求解依赖、核验受保护组件和运行时补丁，更新锁文件、快照地址、索引目录及启动摘要，在新副本验证应用、APT 和回退后再推广。M4.1 之前，旧快照失效后 update、install、reinstall 受限。当前策略见第 15 节。未提供托管签名服务或自动滚动更新。

### 真机结果与边界

- 旧版 6.8、6.3 与独立终端三个备份均已试恢复。原 6.8 HOME 迁移 559 个非缓存条目，文件权限与内容核验通过。日用为 desktop.75ecdd79，备用为 desktop.fBmjZbKK。按日用 → 备用 → 日用顺序完成启动健康检查和临时文件隔离验证。
- 首次运行 FrameTest 的 launcher 模式时，应用数据目录别名使日用路径检查拒绝有效文件。改为从 canonicalFile 构造路径后，同一测试从 MainActivity 点击日用按钮，确认目标套接字与启动记录，采集 355 帧，指针移动的帧间隔超过 33 ms 的次数为零，隐藏并重建 Surface 前后两张 PixelCopy 的 SHA-256 相同。此数据仅对应这段操作。
- Vulkan 100% / 125% 与 Qt 软件渲染分别采集 76 / 80 / 59 帧。两轮菜单和注销确认页测试均未发现 DMA-BUF 提前改写。KIO 应用测试启动 KWrite、Dolphin、Gwenview、Ghostty、Firefox 和 Krita，采集 333 帧。应用测试中切到 Android 主屏曾暂停客体，回到前台完成。确认 Krita 窗口。PTY 的两个 btop 入口、Neovim 写文件、FFmpeg 编码和 mpv 无窗口解码通过，未测 mpv 视频窗口或音频。
- 125% 下的 KWin 设备枚举、启停、模拟触控和笔压映射以及 Plasma Keyboard 输入通过。PeripheralTest 通过真实 Activity 路径检查捕获稳定，合成键盘、移动、滚轮和中键事件由 QML 接收。尚未在新版本人工验证实体外设、笔迹和长时间使用。
- 原 sudo apt check 报 Invalid operation check，estoile-apt 0.18.0+m4.5 将 check 分发到 apt-get。真机复测依赖检查、安装预演与 dpkg 审计通过。主机验证当前两份签名索引，未在此轮下载新日期的快照。
- 在迁移后的 Sid 通过交互式 Ghostty / Zsh 在线更新索引、安装 hello 和 KCalc。重启会话，确认 hello 可运行、KCalc 在 KDE 缓存中，重装并再次启动。最后卸载，核对文件和菜单缓存消失、added 清单清理、审计为空。测试终端按脚本在成功标记后关闭。
- 调试 APK 的 SHA-256 为 `97be3dbc722620390049ab78a09fe82be39f0cd22240403e016ef4e3be5fa8fa`。APK 只包含引导资源，尚未提供面向全新设备的完整桌面一键安装。后续 M5 移除独立终端前须先重新导出其最新资料。

### 迁移后的备份

退出应用再运行 `python3 tools/m4-backup.py --daily "$SERIAL"`，用 `python3 tools/m4-backup.py --verify "$EXPORT"` 复核。导出当前 celestia HOME（排除 .cache）、etc、dpkg 状态、APT 扩展状态、维护记录和用户软件清单，排除当前快照索引。该备份用于在匹配基线上恢复资料，不包括完整系统、其他副本和 Android 应用偏好。不得用旧 dpkg 状态直接覆盖另一套系统。备份为明文，在清理 build 前须妥善转存。

真机日用导出共 1,276 条，包含 1,135 个已安装包的状态，试恢复通过。与迁移前相比，.zshrc、mimeapps.list、kdeglobals、kwinrc 四项 SHA-256 均一致。

## 15. M4.1 固定快照长期使用

2026-12-19，维护包 `estoile-apt 0.18.0+m4.6`。本节取代第 8 至 14 节有关日用快照到期停用的描述。Android 版本仍为 0.18.0-dev。

### 对照与决策

复核仓库内 DroidDeck effe93d04 的 tools/ubuntu/setup.sh、apt/apt.conf.d/50droiddeck、overlay-runtime 中的 apt、apt-get、sudo、remember、restore 和 overlay-desktop 登录自启动。DroidDeck 为 Ubuntu 在线源正常更新索引，用本地仓库优先级和 hold 保护定制包，普通用户写操作经 NativeGuest 身份切换，更新和安装后记录源及手动包。恢复时尝试重新获取在线索引。此路径没有固定历史发行元数据的到期回归。沿用其普通用户入口与维护子进程分离方式。Celestia 保留单一受控源、APT 锁、预安装保护和独立暂存，避免将时间豁免传播给其他源。

- 仅打包在 /usr/share/estoile/sid.sources 中的 20261218T140000Z 归档使用 Check-Valid-Until: no。离线测试镜像在校验同一份锁定索引后也仅对该条目设置豁免。无全局时间开关，保留 HTTPS、Debian 签名、发行日期、包哈希和受保护包策略。
- Ghostty → sudo → transaction → snapshot → APT。update、install、reinstall 先核对源配置摘要。更新到临时目录，失败清理临时数据。校验锁定的 InRelease 和其中记录的未压缩 ARM64 Packages SHA-256。安装与重装复查本地索引。已有索引异常时停止操作，避免静默替换。主机检查已锁定归档时报告上游到期状态，使用 --fetch 审查新基线时仍拒绝过期元数据。
- 归档必须仍可访问且能通过验证。固定索引可重现当日包版本，无法发现后续安全更新。遇到浏览器等重要安全更新应提前评估新基线，按第 14 节分副本验证。请勿把日用源改为滚动 Sid 或在全局关闭时间校验。该机制不隔离共享 Android UID 下可写入系统文件的恶意程序。

### 复现

```sh
export QEMU_AARCH64=$PWD/build/usr/bin/qemu-aarch64
python3 tests/m4-snapshot.py
tools/m4-apt-package.sh "$CORE" "$DESKTOP" --snapshot
# DEB 取上一条命令最后一行。测试需要已准备好 build/cross。
tests/m4-apt-host.sh "$DESKTOP" "$DEB" --archive
# 在桌面关闭、没有待恢复事务时更新指定副本
tools/m4-snapshot-stage.sh "$SERIAL" "$SLOT" "$DEB"
```

- 主机 ARM64 副本在临时目录使用本地签名镜像。仅在测试进程将实时时钟模拟到 2027-01-01 UTC。独立的默认配置对照组报 expired，归档组更新成功，完成 hello 安装、运行、重装和卸载。更改 InRelease 后 sqv 拒绝签名。脚本级负例覆盖源被改动、索引缺失、内容变化、网络失败、未来日期及新候选过期。
- DBY2-W00 保持实际系统时间。日用 desktop.75ecdd79 从 m4.5 更新至 m4.6。通过交互式 Ghostty 和 Zsh 在线更新索引、安装 hello 与 KCalc，重启后检查命令及菜单缓存、重装和启动，最后卸载。三轮返回成功。再次核对测试包已移除、无待恢复事务、added 为空，sudo apt check 和 dpkg --audit 通过。备用副本未更新。未来时间下的网络可用性未验证。

## M3.7 拼音预装

对照仓库内 DroidDeck `effe93d04` 的 tools/ime、droiddeck-session、droiddeck-steam-ime 和 docs/testing/chinese-input.md。它把拼音引擎和字典随应用分发，由会话启动独立地址的 IBus，禁用面板，通过 smoke.py 检查候选和提交。Android IME 与 X11 回退另行处理。此项目只需要日用 Wayland 桌面，采用 Sid 原生 Fcitx5 和拼音。保留离线安装、会话托管以及实际文字提交验证。

在 M4.1 桌面、固定快照索引已就绪且无桌面和 APT 会话时执行以下命令。

```sh
tools/m4-fcitx-stage.sh "$SERIAL" "$SLOT"
adb -s "$SERIAL" shell am instrument -w org.celestia.estoile/.PinyinTest
```

desktop/m4-fcitx.lock 来自校验过的 build/k68/sid.xz 和此系统上 apt-get 模拟出的依赖闭包。主机下载、两端核对 SHA256，按 APT 文件名缓存后走现有 sudo apt-get 事务。直接安装 fcitx5、fcitx5-pinyin、Qt 6、GTK 3/4 前端及配置工具，跳过推荐包。已有相同快照索引的用户也可在 Ghostty 中运行以下命令，退出再进入桌面生效。

```sh
sudo apt-get --no-install-recommends --no-remove install fcitx5 fcitx5-pinyin fcitx5-frontend-qt6 fcitx5-frontend-gtk3 fcitx5-frontend-gtk4 fcitx5-config-qt
```

KWinSession 检测到受管桌面装有 fcitx5 时，仅为缺少 profile 的用户写入美式键盘与拼音组合。KWin 仍启动 plasma-keyboard，Fcitx5 以前台进程运行，禁用 waylandim 避免争用 KWin 的输入法接口。应用及会话总线激活的程序通过 QT_IM_MODULE 和 GTK_IM_MODULE 加载 fcitx。没有引入 Rime 或 Android 输入法桥接。

DBY2-W00 上的 0.21.0-dev 安装 29 个包，新增约 88.6 MB，未升级或移除已有包。ADB 维护脚本缺少会话 DNS 配置，在线刷新失败，使用已验证的现有快照索引与主机缓存安装。apt check 和 dpkg --audit 通过。两次进入日用桌面，在 Qt Quick TextInput 通过合成按键 Ctrl+空格、nihao、空格、Ctrl+空格、a 得到「你好a」，第二次在息屏后唤醒完成。未验证实体键盘、软键盘和 GTK 应用的用户体验。

### 2026-12-20 · 0.30.0 B.O.W 键盘与输入状态回归

- 外接键盘 Ctrl+→ 在 Ghostty 中通过 `stty -echo -icanon; timeout 90 od -An -tx1 -N6; stty sane` 实测为 `1b 5b 31 3b 35 43`。原默认 Zsh 缺少此绑定，行内出现 `;5C`。按用户 omz-core.zsh 恢复 emacs 键位表的 forward-word / backward-word，保留 zsh-autosuggestions 对 forward-word 的包装。验证时先执行 `echo estoile-arrow-check completed`，再输入 `echo estoile-arr`，连续按 Ctrl+→，应逐词接受灰色建议。B.O.W 实测通过。已有 HOME 的 .zshrc 不会随镜像替换。
- 新窗口无法输入中文时先查 `fcitx5-remote -n` 和当前输入框状态。进程仍在时，ShareInputState=No 会让新窗口独立选择英文。此台设备的个人设置是在 ~/.config/fcitx5/config 的 [Behavior] 下使用 ShareInputState=All 与 ActiveByDefault=True，默认左 Shift 切换。用 `fcitx5-remote -r` 重载并用 `fcitx5-remote -o` 激活当前会话。在 Ghostty 切换，返回 KWrite 输入，实测得到「你好abc中文」。此项不改变其他设备偏好。Ctrl+空格未单独定位，不能通过 Ctrl+→ 的测试推断所有组合键均可用。
