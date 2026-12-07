# ScreenRecorder

基于 **Java 21 + JavaFX 21 + FFmpeg** 的屏幕录制应用，提供深浅色主题、系统原生窗口边框、硬件编码、音频混音、素材库和内置预览／裁剪。

> Windows、Linux 和 macOS 共用 Java 源码。独立 JAR 按系统与架构发行，内置对应版本的 FFmpeg 和 ffprobe。Windows x64 安装包和 Linux x86_64 AppImage 另带 Java 运行时及原生助手。macOS 和 Linux ARM64 的录制兼容性仍需在对应设备上验证。

## 目录

- [1.0.18 更新](#1018-更新)
- [功能与限制](#功能与限制)
- [平台支持状态](#平台支持状态)
- [开发与运行](#开发与运行)
- [原生引擎与辅助程序](#原生引擎与辅助程序)
- [测试](#测试)
- [打包](#打包)
- [Linux / AppImage](#linux--appimagewindows-与-linux-共用源码)
- [项目结构](#项目结构)
- [数据与日志](#数据与日志)
- [常见问题](#常见问题)
- [许可与发行](#许可与发行)

## 1.0.18 更新

- 长时录制约每 20 分钟在关键帧处分段，由同一个 FFmpeg 进程持续采集画面和声音。每段封存后释放该段的封装索引。
- 停止录制后按采集时间戳合并，直接复制音视频流。合并期间需要为最终文件预留磁盘空间。异常结束时尝试保存可恢复的分段，合并失败时保留分段目录。
- Windows 内置 FFmpeg 9.0.2 已启用分段封装器。Windows、Linux 和 macOS 共用分段逻辑。GIF 或缺少分段封装器／拼接解封装器的自选 FFmpeg 继续直接写文件。

### 1.0.17

- 移除主窗口顶部闪烁的“录制中”提示栏；录制时主按钮改为“停止并保存”，保存期间显示状态并防止重复操作。
- 自定义码率仅显示在当前选中值中，不再添加到下拉菜单；修复非预设码率显示空白的问题。
- “设置 → 关于”新增“更改缓存目录”：将配置、日志和引擎缓存迁移到空文件夹，复制并校验后切换路径、清理原目录，重启后继续使用新位置。
- 迁移期间显示进度条、百分比和统计、复制、校验、切换、清理阶段；录制、保存、FFmpeg 下载和迁移中的阻止提示分别说明具体原因。新增文案均支持中英文。

## 功能与限制

### 画面录制

- 显示器、桌面、自定义区域和指定窗口录制，支持多显示器区域选择。
- Windows 优先使用 GPU Desktop Duplication（`ddagrab`），兼容回退为 GDI（`gdigrab`）。
- 定制 `desktop_coords` 补丁根据物理桌面坐标选择 DXGI 输出，避免将 JavaFX 显示器序号误作 DXGI 输出序号。
- **GPU 捕获矩形必须完全位于当前 DXGI 适配器可访问的单个输出内。** 跨显示器／整个虚拟桌面等不满足条件的捕获会回退到 GDI。
- **窗口录制是窗口所在的可见桌面矩形**，不是后台或逐进程捕获。遮挡、移动、缩放或最小化会影响画面。
- 可配置帧率、分辨率、倒计时、光标和独立录制边框。
- 支持自动码率或显式 **1–200 Mbps** 码率；具体格式和编码能力取决于实际 FFmpeg 构建。
- Windows 编码器包括 NVENC、AMF、Quick Sync，以及 x264/x265 软件编码；硬件编码会通过实际试编码验证，驱动不可用时不会仅凭编译列表认定支持。

### 音频

- Windows 麦克风通过 **DirectShow** 枚举和采集。
- 从 **1.0.12** 起，Windows 系统声音优先使用 **WASAPI loopback**：直接显示已启用的耳机、扬声器、显示器音频等播放端点，不要求启用立体声混音或安装虚拟声卡。
- 系统声音默认使用「播放设备声音」，采集所选耳机、扬声器等输出设备的混合音频。
- Windows Build 20348 或以上（例如 Windows 11）可切换到「特定程序声音」，选择正在运行的程序，采集该进程及其子进程的音频。启动新程序后可点击「刷新音频设备」更新列表。
- Linux 的「特定程序声音」需要 PulseAudio 或 PipeWire-Pulse 服务。AppImage 自带 `pactl` 和 `parec`，从源码运行时可通过 `pulseaudio-utils` 提供这两个工具。让目标程序开始播放后刷新列表，再选择程序。录制会采集该程序在录制开始时已有的播放流。
- 麦克风与系统声音独立选择、独立增益，混合为单轨；可设置单声道。
- 插拔设备后使用录制页的 **刷新音频设备**。录制中不支持自动迁移到新输出设备；更换输出后应停止、刷新、重新选择并开始新录制。
- 若没有枚举到 WASAPI 输出端点，保留原有 DirectShow 回环输入作为兼容回退。普通麦克风不应当作系统播放声音来源。
- FFmpeg 输入顺序保持音频在前、桌面视频在后，避免此前验证过的桌面／音频初始化卡顿问题。

### 界面与预览

- 深浅色主题、自定义强调色、快捷键、系统托盘及窗口尺寸保存。
- 录制悬浮栏提供计时、暂停／恢复、停止和确认丢弃。
- 计时满一小时后由 `分:秒` 切换为 `时:分:秒`，不存在 `99:59` 显示上限。
- 设置中的 **不将录制悬浮栏录入视频** 默认勾选，下次录制生效。
  - Windows 使用 `SetWindowDisplayAffinity` 原生窗口排除，需要 Windows 10 2004+ 和兼容采集方式。
  - Windows 若排除调用失败，本次悬浮栏会隐藏，可从主窗口或托盘停止；API 成功也不代表所有采集后端都保证兼容。
  - Linux/macOS 尚未实现此项排除能力。Linux 不再因默认勾选排除选项而隐藏悬浮栏；控制条可能进入成片，不希望录入时请关闭“录制时显示悬浮栏”。
- 素材库、基于 FFmpeg 的有界流式音视频预览、拖动定位、独立前后跳转及全屏预览；不依赖 JavaFX Media。
- 原文件 FFprobe 元数据读取；裁剪／导出支持相应的无损或重编码路径，导出位置由设置控制。

## 平台支持状态

| 功能 | Windows x64 | Linux x86_64 | macOS |
|---|---|---|---|
| JavaFX 主体与设置 | 已完成本机 UI／录制回归 | 已完成本地 X11 界面验证 | 可复用，需本机验证 |
| 屏幕采集 | 定制 `ddagrab` / `gdigrab` | X11 `x11grab` 已实测；Wayland Portal + PipeWire 待桌面验收 | 存在 AVFoundation 路径，未完成发行验证 |
| 麦克风 | DirectShow | PulseAudio / PipeWire-Pulse | AVFoundation 路径 |
| 系统播放声音 | WASAPI 播放设备回环及进程回环，保留兼容输入回退 | PulseAudio／PipeWire-Pulse 播放设备监视源及程序播放流 | 现有路径依赖 BlackHole 等虚拟回环设备 |
| 悬浮栏捕获排除 | Windows 原生桥接，依赖系统及后端 | 未实现；可关闭悬浮栏 | 未实现 |
| 托盘 | AWT SystemTray | GTK/AppIndicator 助手；依赖桌面托盘协议支持 | 需本机验证 |
| 随包原生引擎／发行流程 | `ffmpeg/win` 与 Windows 安装脚本 | `ffmpeg/linux` 与 AppImage 构建脚本 | Intel／Apple 芯片独立 JAR |

**Linux 特别说明：** WASAPI、DirectShow、Windows DLL/EXE 不用于 Linux。X11 和 Wayland 使用不同采集路径；AppImage 内置应用运行组件，但不能替代系统图形会话、桌面门户、音频服务、glibc 或显卡驱动。详见 [Linux / AppImage](#linux--appimagewindows-与-linux-共用源码)。

### 平台隔离与 Windows 回归范围

本轮 Linux 适配保留 Windows 专属实现，不替换 Windows 原生组件：

- Windows 引擎及辅助程序仍位于 `ffmpeg/win`，Linux 独立使用 `ffmpeg/linux`；Maven 仅复制当前平台的引擎。
- Windows 保留 AWT 托盘、原有区域选择窗口、透明圆角主窗口、全屏倒计时样式和 Win32 悬浮栏捕获排除。
- Linux 使用 GTK/AppIndicator 托盘、区域选择弹出层、普通无装饰直角主窗口和紧凑倒计时卡片。

**主窗口改为系统原生边框：** 最大化、最小化、还原、标题栏拖动与边缘缩放由操作系统处理；Linux GTK 存在异常恢复尺寸时进行限定补偿。录制覆盖层仍使用专用无边框窗口。

1.0.15 的窗口回归验证覆盖了 Windows 原生系统菜单、最大化、最小化、还原和工作区边界。Linux 在 Xvfb/Openbox 上验证了标题、图标、最大化、最小化后恢复、原位还原、标题栏拖动和右侧缩放。1.0.16 的 AppImage 通过了引擎版本与 GStreamer 自检。真实 Wayland 桌面、其他窗口管理器、旧版 glibc 及干净机器安装升级仍需测试。

## 开发与运行

### 技术栈

| 组件 | 当前配置 |
|---|---|
| Java | 21，编译目标 `release 21` |
| JavaFX | 21.0.2：controls、graphics、base、swing；没有 javafx-media 依赖 |
| Jackson | 2.17.2 |
| JUnit | 5.10.2 |
| Maven | 3.8+ |
| 随包 FFmpeg | Windows：定制 9.0.2 GPL shared；Linux：定制 8.0.1 GPL，x264/x265 软件编码 |
| Windows 原生辅助程序 | C/C++，Win32 JNI 桥接与 WASAPI loopback |
| Linux 原生辅助程序 | C，Portal/PipeWire 接入、X11 窗口枚举与 GTK/AppIndicator 托盘 |

### 快速开始（Windows）

安装 JDK 21 和 Maven，确认 `JAVA_HOME`、`java -version`、`mvn -version` 正确，然后在仓库根目录执行：

```powershell
git clone https://github.com/Ganyu-1202/ScreenRecorder.git
cd ScreenRecorder
mvn clean compile
mvn javafx:run
```

仓库已经包含完整 `ffmpeg/win/`。从含 `pom.xml` 的项目根目录启动时会使用项目引擎；**用户在设置中显式指定的 FFmpeg 路径仍优先**。项目引擎可供 Windows 开发启动直接使用。当前开发启动的“自带引擎”判定仍有已知限制：可能将项目目录中的引擎误判为外部引擎并触发后台下载；完整安装包正常识别内置引擎时不走这条回退路径。

应用仍保留缓存引擎、PATH 查找及下载／本地安装路径作为回退；这些不是当前离线安装包的正常运行前提。通用 FFmpeg 不一定包含本项目的定制 GPU 参数和原生辅助程序。

### IDE

导入 Maven 项目，使用入口：

- JavaFX 入口：`org.firefly.screenrec.ScreenRecorderApp`
- 可执行 JAR／安装包入口：`org.firefly.screenrec.Launcher`

优先使用 Maven 自动管理 JavaFX 依赖与平台分类器。手动配置模块路径时需准备与平台匹配的 JavaFX SDK，并补齐 Jackson 等类路径依赖；不要再添加本项目没有使用的 `javafx.media`。

## 原生引擎与辅助程序

**请整体保留并跟踪 `ffmpeg/win/`，不要只复制 ffmpeg.exe。** 当前目录包含：

- `ffmpeg.exe`、`ffprobe.exe` 和配套 shared DLL；
- `wasapi-loopback.exe`：枚举 Windows 播放端点和程序，将所选端点或程序的音频通过本地命名管道交给 FFmpeg；
- `screenrec-capture.dll`：在应用进程内调用 Win32 窗口捕获排除 API；
- 许可证、构建配方、FFmpeg 补丁及原生文件 SHA-256 清单 `checksums.json`。

FFmpeg 含 `tools/ddagrab-desktop.patch` 与 `tools/gdigrab-cursor.patch`；后者**没有被证明能消除 GDI 实际桌面光标闪烁**。可用的单输出 GPU 路径是当前避免该问题的方案。

Maven 可将项目引擎复制到构建目录的 `ffmpeg/`，供本地开发使用。`fatjar` 会把指定平台的引擎及同目录的依赖写入 JAR。Windows 安装包和 Linux AppImage 将项目引擎作为原生文件随包分发。

重新编译辅助程序需 Windows x64 MinGW-w64 工具链：

```powershell
# 设置 JAVA_HOME 为 JDK 根目录；Gcc/Cxx 可以传入完整可执行文件路径
.\tools\build-capture-exclusion.ps1 -Gcc gcc
.\tools\build-wasapi.ps1 -Cxx g++
```

源码位于 `native/windows/`。脚本会更新对应二进制校验值。定制 FFmpeg 的构建脚本为 `tools/build-custom-ffmpeg.sh`，使用 MSYS2 和本地依赖缓存；其中路径和工具链配置需要根据构建机器调整，不是通用的一键跨平台构建脚本。

## 测试

```powershell
mvn test

# Windows 本机原生集成测试：提供完整项目引擎路径
mvn test "-Dpreview.ffmpeg=D:/path/to/ScreenRecorder/ffmpeg/win/ffmpeg.exe"
```

未配置 `preview.ffmpeg` 时，部分原生集成测试会跳过。真实桌面采集测试需要可用的图形会话和适配的显示器布局；不要把普通单元测试通过等同于所有平台音画录制验证通过。

当前 WASAPI 已验证播放端点枚举、耳机静音时连续音频输出、FFmpeg 解码，以及短时 GPU 视频＋回环音频封装。**实际播放音质、反复暂停／恢复、长时间音画同步、设备拔出和其他电脑兼容性仍需进一步验证。**

## 打包

### 1.0.18 发行产物

| 文件 | 平台 | 随包组件 |
| --- | --- | --- |
| `ScreenRecorder-1.0.18-<平台>-<架构>.jar` | Windows x64，Linux x64／ARM64，macOS Intel／Apple 芯片 | 内置对应平台的 JavaFX、FFmpeg 和 ffprobe。需要 Java 21。 |
| `ScreenRecorder-1.0.18.exe` | Windows x64 | 自包含 EXE 安装包，附带 Java 21 运行时、JavaFX、FFmpeg 和原生助手。 |
| `ScreenRecorder-1.0.18.msi` | Windows x64 | 自包含 MSI 安装包，内含与 EXE 相同的应用和运行组件。 |
| `ScreenRecorder-1.0.18-x86_64.AppImage` | Linux x86_64 | Java 21 运行时、JavaFX、FFmpeg、原生助手、GStreamer、PipeWire 客户端模块及 `pactl`、`parec`。 |

本地发行产物汇总到 `target/release-1.0.18/`，附 `SHA256SUMS.txt` 文件校验清单。Maven 项目版本同时用于应用的「关于」页和打包脚本的默认版本。

Windows 回归 56 项通过、10 项按条件跳过，另排除两组会操作鼠标的测试。Linux Xvfb 录制相关测试 10 项通过。两端均验证了实际录屏进程持续运行并跨段保存。五个 JAR 已检查版本、入口、JavaFX 与 FFmpeg／ffprobe 的二进制架构。Windows 和 Linux x64 JAR 已验证内置引擎解包和运行。AppImage 通过内置引擎、GStreamer 采集管线和 Xvfb／Openbox 窗口交互验证。61 分 40 秒的 60 fps 带声素材通过默认 20 分钟切段的时间戳验证。macOS、Linux ARM64 尚未在对应设备上运行；Windows 安装包未签名。

Windows 内置 FFmpeg 的 avformat 库已重建以启用分段封装。各平台 JAR 使用 1.0.18 源码重新编译，Windows EXE／MSI 和 Linux AppImage 由对应构建脚本生成。

### 可执行 JAR

按运行机器的系统和 Java 架构选择文件。

| 系统与架构 | JAR 文件名 | 构建时的 `javafx.platform` |
| --- | --- | --- |
| Windows x64 | `ScreenRecorder-1.0.18-windows-x64.jar` | `win` |
| Linux x64 | `ScreenRecorder-1.0.18-linux-x64.jar` | `linux` |
| Linux ARM64 | `ScreenRecorder-1.0.18-linux-arm64.jar` | `linux-aarch64` |
| macOS Intel | `ScreenRecorder-1.0.18-macos-x64.jar` | `mac` |
| macOS Apple 芯片 | `ScreenRecorder-1.0.18-macos-arm64.jar` | `mac-aarch64` |

安装对应架构的 Java 21 即可启动。首次使用随包引擎时，应用会将 FFmpeg、ffprobe 和该包所带的依赖解压到 `~/.screenrecorder/embedded-ffmpeg/`。以下以 Windows x64 文件名为例。

```text
java -version
java -jar ScreenRecorder-1.0.18-windows-x64.jar
```

独立 JAR 仍使用宿主系统的图形和音频服务。Windows x64 随包提供 WASAPI 和悬浮栏排除助手。Linux 上按程序录音仍需 `pactl` 和 `parec`，Wayland 录屏还需对应架构的 `portal-capture`、GStreamer 和可用的桌面门户及 PipeWire。Linux x64 AppImage 已包含这些应用组件。macOS 使用 AVFoundation，并需在系统设置中授权屏幕录制及所需的麦克风权限。

Windows x64 JAR 使用项目 FFmpeg 9.0.2。Linux x64 JAR 使用项目 FFmpeg 8.0.1，并附带编解码器及引擎共享库。Linux ARM64 JAR 使用 BtbN 的 FFmpeg 8.1 构建。两个 macOS JAR 使用 `ffmpeg-static` 的 `b6.1.1` 发行文件。引擎来源及许可证随 JAR 保存。Apple 芯片版、Intel Mac 版和 Linux ARM64 版已核对内置二进制的架构，录制功能仍需在对应系统上实测。

从源码构建时，确保引擎目录包含目标架构的 FFmpeg、ffprobe 和所需库。Windows x64 默认使用 `ffmpeg/win/`，跨平台打包时按上表设置 `-Djavafx.platform`，并通过 `-Dscreenrec.engine.directory` 指定已准备好的引擎目录。每个目标使用单独的构建目录。Linux ARM64 构建使用 `-Pfatjar,linux-arm64`，以选用提供 ARM64 原生库的 JavaFX 21.0.11。

```powershell
mvn -Pfatjar clean package
mvn -Pfatjar "-Djavafx.platform=mac-aarch64" "-Dscreenrec.engine.directory=C:/path/to/macos-arm64-engine" "-Dscreenrec.build.directory=target/jars/macos-arm64" -DskipTests package
```

默认构建产物为 `target/ScreenRecorder.jar`。分发时使用包含系统及架构的名称，便于选用正确的 JavaFX 原生库。

### Windows 自包含安装包

```powershell
mvn -Pfatjar clean package
.\tools\build-installer.ps1 -Version 1.0.18

# 或明确指定其他构建目录的 JAR
.\tools\build-installer.ps1 -Version 1.0.18 -JarPath D:\path\to\ScreenRecorder.jar
```

当前脚本使用 `jlink` 裁剪运行时并通过 `jpackage` 同时生成 EXE、MSI 安装包及应用镜像，携带 Java、JavaFX、FFmpeg 和两个原生辅助程序，正常运行无须用户另装 Java／FFmpeg。

**打包前提与限制：**

- 安装完整 **JDK 21**（包含 `jlink`、`jpackage`）与 **Maven 3.9+**，设置 `JAVA_HOME` 和 `PATH`。脚本优先使用 `JAVA_HOME/bin/jpackage.exe`，否则在 PATH 查找。
- 安装 **WiX Toolset 3.11.x**，将 `candle.exe`、`light.exe` 所在目录加入 PATH；也可解压到 `tools/packaging-cache/wix/`。WiX 4/5 不能直接替代这套 JDK 21 打包工具要求的 WiX 3。
- 可选：将完整 Temurin JDK 解压到 `tools/packaging-cache/temurin-jdk/<JDK目录>/`，用于裁剪随包运行时；未提供时使用当前 `jpackage` 所属 JDK。构建缓存不纳入版本控制。
- 安装包为 per-machine，安装／升级通常需要系统授权；正常录制不要求管理员权限。
- 使用固定升级 UUID；安装与升级验证时应确认保留用户设置和录制文件。
- 输出在 `target/installer-<时间戳>/image/` 和 `output/`。
- 当前安装包未签名，尚未完成干净虚拟机和所有设备场景验证。

### Linux / macOS

Linux 已提供自包含 AppImage 构建流程，产物为 `target/ScreenRecorder-1.0.18-x86_64.AppImage`，详见 [Linux / AppImage](#linux--appimagewindows-与-linux-共用源码)。正常使用无需另外安装 Java 或 FFmpeg，但仍依赖兼容的系统基础服务。

Linux `.deb`/`.rpm`、macOS `.dmg`/`.app` 尚未提供。macOS JAR 已包含匹配架构的 JavaFX 和 FFmpeg，运行时需要对应架构的 Java 21。

## 项目结构

```text
ScreenRecorder/
├── pom.xml
├── README.md
├── LICENSE
├── ffmpeg/win/                       # 版本控制内的完整 Windows 原生运行组件
├── ffmpeg/linux/                     # Linux FFmpeg、辅助程序、许可证及校验清单
├── native/windows/                   # 捕获排除 JNI 与 WASAPI C/C++ 源码
├── native/linux/                     # Portal、X11 窗口枚举与 AppIndicator C 源码
├── .github/workflows/linux-appimage.yml # Linux AppImage CI 配方
├── tools/
│   ├── build-linux-ffmpeg.sh
│   ├── build-appimage.sh
│   ├── bundle-linux-libs.py
│   ├── build-installer.ps1
│   ├── build-capture-exclusion.ps1
│   ├── build-wasapi.ps1
│   ├── build-custom-ffmpeg.sh
│   ├── ddagrab-desktop.patch
│   ├── gdigrab-cursor.patch
│   └── packaging-cache/              # 忽略：本地工具链、源代码及构建缓存
├── src/main/java/org/firefly/screenrec/
│   ├── Launcher.java
│   ├── ScreenRecorderApp.java
│   ├── core/                         # 录制、音频、设置、媒体、屏幕信息
│   ├── ui/                           # 页面、组件、悬浮栏、主题、托盘
│   └── util/
├── src/main/resources/org/firefly/screenrec/
│   ├── css/
│   └── icons/
├── src/test/java/org/firefly/screenrec/
└── target/                           # 忽略：Maven 与安装包产物
```

核心录制逻辑尽量独立于界面，但并非严格零 JavaFX 依赖：可观察录制状态、显示器几何和截图等使用 JavaFX 类型。

## 数据与日志

以下是默认位置。可以在「设置 → 关于」点击「更改缓存目录」，选择一个空文件夹，迁移全部配置、日志和引擎缓存；迁移完成后立即使用新目录，并清理原数据目录。录制或引擎下载期间不能迁移。新位置记录在用户主目录的 `~/.screenrecorder-location` 文件中，重启后会继续使用；无需在原数据目录保留文件。若旧文件被其他程序占用，界面会报告未清理的目录，新目录中的数据仍然保留。录制输出在数据目录之外时，其位置保持不变。

| 路径 | 用途 |
|---|---|
| `~/.screenrecorder/settings.json` | 用户配置 |
| `~/.screenrecorder/logs/session.log` | 启动、设备枚举、录制命令与性能日志 |
| `~/.screenrecorder/encoder-cache.properties` | 硬件编码器探测缓存 |
| `~/.screenrecorder/ffmpeg/` | 旧有／回退下载引擎，不是随包引擎位置 |

Windows 的 `~` 对应 `%USERPROFILE%`。默认录制输出为 `~/Videos/ScreenRecorder`，若 `Videos` 不存在则回退到 `~/ScreenRecorder`；可在设置中修改。

```powershell
# Windows 实时跟踪日志
Get-Content "$env:USERPROFILE\.screenrecorder\logs\session.log" -Wait
```

```bash
# Linux / macOS
tail -f ~/.screenrecorder/logs/session.log
```

请优先使用软件停止录制。不要为解除文件占用而直接终止电脑上所有 FFmpeg 进程；其他应用也可能使用 FFmpeg。

## 常见问题

### 耳机／扬声器有声音，但成片无声

在录制页打开系统声音开关，并选择 Windows 当前实际使用的播放设备。刷新后重新选择；更换输出设备不会自动切换已有录制。检查日志中的 `WASAPI playback endpoint`、`WASAPI error` 和录制音频输入。不要把耳麦麦克风误作耳机播放输出。

### 更改缓存目录时提示等待下载

应用仍保留自动下载 FFmpeg 的回退逻辑。出现“正在下载 FFmpeg 录制引擎”时，后台下载尚未结束；网络异常会自动重试，下载期间禁止迁移以免移动正在写入的文件。这不表示目录迁移已开始。完整安装包正常识别内置引擎时无需联网下载；查看启动日志中的实际 FFmpeg 路径可判断使用了哪个引擎。

### 系统声音列表为空

确认播放设备已连接且在 Windows 中启用，点击刷新。确认 `wasapi-loopback.exe` 与实际使用的 FFmpeg 位于同一目录，未被防病毒软件隔离。显式设置的外部 FFmpeg 目录可能缺少辅助程序。旧版仅依赖 DirectShow 回环输入，不能用旧版能力判断新版 WASAPI 支持情况。

### 麦克风没有设备或没有声音

检查连接、驱动、设备启用状态及 Windows 允许桌面应用访问麦克风的权限，然后刷新。能枚举出设备不保证它没有被静音或能实际采到声音。日志记录设备名称和分类，便于排查。

### 悬浮栏仍出现在成片／录制时没有悬浮栏

确认“录制时显示悬浮栏”和“不将录制悬浮栏录入视频”的设置。Windows 排除依赖系统版本和采集后端；调用失败时程序会隐藏悬浮栏，日志记录原因。Linux 未实现捕获排除，默认排除选项不会隐藏控制条；不希望控制条进入成片时请关闭显示选项。兼容性需以短录制实际成片验证，不能仅凭 API 返回成功认定。

### GPU 区域捕获失败或实际鼠标闪烁

跨输出、跨适配器或通用 FFmpeg 缺少 `desktop_coords` 时，可能回退为 GDI。当前 GDI 实际鼠标闪烁仍未解决；尽量使用可用的单输出 GPU 捕获。GPU 捕获与硬件编码是不同概念，GPU 采集也可以搭配 x264 软件编码。

### 启动／设备名称乱码

检查日志中的实际引擎路径。程序会跳过无法解析的 PATH 项，但不会修改系统 PATH。某些设备名称在原生工具输出中可能含替换字符，需要进一步核对原始名称、输出编码与驱动，不能仅据乱码断言是系统问题。

### MP4 无法播放或缺少 moov atom

正常停止通过 FFmpeg stdin 的 `q` 完成刷新和封装。异常退出可能留下不完整 MP4；MKV 对部分中断场景更有韧性，但不是绝对不会损坏。检查停止日志并保留异常文件用于诊断。

## 许可与发行

仓库 `LICENSE` 包含 **GNU GPL Version 3** 文本；主项目授权以仓库许可证及相关声明为准，本文不另行改变授权范围或指定“或更新版本”。

FFmpeg、x264/x265、Java/JavaFX 及其他第三方组件保留各自许可。当前定制 FFmpeg 是包含 GPL 组件的构建。

**公开分发原生二进制前仍需完善许可合规：** 提供精确对应构建的完整源代码、第三方对应源码、修改补丁、必要构建材料及许可证／声明；只附上游链接、补丁和许可证文本不等于已经履行全部义务。源码构建缓存被 Git 忽略，也不等于已为二进制接收者提供对应源码。代码签名和公开发行合规仍需单独完成。

## Linux / AppImage（Windows 与 Linux 共用源码）

### 直接运行

构建产物为 `target/ScreenRecorder-1.0.18-x86_64.AppImage`：

```bash
chmod +x ScreenRecorder-1.0.18-x86_64.AppImage
./ScreenRecorder-1.0.18-x86_64.AppImage
# 不支持 FUSE 的环境：
./ScreenRecorder-1.0.18-x86_64.AppImage --appimage-extract-and-run
# 查看内置引擎版本，无需系统 FFmpeg / Java：
./ScreenRecorder-1.0.18-x86_64.AppImage --appimage-extract-and-run --engine-version
```

AppImage 内置 Java 21 runtime、JavaFX 原生库、项目专用 FFmpeg / ffprobe、
X11 窗口助手、Wayland Portal 助手、GTK/AppIndicator 托盘助手及客户端库、GStreamer 必要插件、PipeWire 客户端模块、
PulseAudio 的 `pactl`、`parec` 与递归解析的共享库。系统仍需提供兼容的桌面会话、音频服务和基础系统库。
Windows 的 `ffmpeg/win` 和 Windows 原生后端保持独立；Linux 引擎位于 `ffmpeg/linux`。
AppImage 优先使用只读挂载目录内的引擎，录制及设置仍写入用户目录。

### X11 / Wayland 的行为差异

* **X11**：FFmpeg `x11grab`；全屏、显示器、鼠标拖选区域、可见窗口矩形；窗口枚举使用内置 Xlib 助手。
  区域选择为每块显示器创建独立弹出层，避免窗口管理器自动移位／裁剪后导致选择层重叠；已验证两块显示器分别拖选、Enter 确认及物理坐标回传。
  一次区域选择限于一块显示器，不支持跨两屏连续拖选。
* **Wayland**：强制 ScreenCast Portal + PipeWire，不能误用 XWayland 的 `DISPLAY`，也不需要 root / KMS 权限。
  每次录制由系统弹出屏幕 / 窗口授权选择框，授权成功后启动编码。
  当前一次选择一个屏幕或窗口；“全屏”在 Wayland 下指系统选择的一块屏幕，并非跨屏拼接。
  区域录制使用相对于授权屏幕的**物理像素坐标裁剪**，目前通过坐标表单选择，不使用不可靠的 JavaFX Robot 截取 Wayland 桌面。
  所选区域必须落在授权屏幕范围内。窗口类型是否可选由桌面的 Portal 后端决定。
* 音频使用 PulseAudio 协议，兼容 PulseAudio 或 PipeWire-Pulse；支持麦克风与输出监视源混音。
* 编码、停止封装、预览、媒体库及编辑继续使用原有共用实现。默认提供 x264/x265 软件编码。
  可在构建时添加硬件 SDK 编译参数；不能将显卡驱动装进 AppImage。
* Wayland 不允许应用全局枚举窗口、任意读取屏幕、强制窗口位置或排除自己的浮窗。
  浮动控制条可能进入录制画面，可在设置中关闭；全局快捷键、托盘可用性取决于桌面环境。
  因此不能宣称所有 Windows 特有的窗口排除/桌面行为完全等价。
* Linux 托盘使用独立 GTK/AppIndicator 助手，避免 AWT XEmbed 在 GNOME 上的图标异常；
  助手及客户端库随 AppImage 打包。桌面仍需支持 StatusNotifier/AppIndicator 托盘协议。
* Linux 主窗口使用系统原生装饰窗口，移除自绘标题栏和手写缩放边缘，避免与窗口管理器状态冲突。
  标题栏行为遵循当前系统/窗口管理器；已通过实际鼠标输入验证非最大化窗口拖动和右侧边缘缩放。
* Linux 倒计时使用目标屏幕/窗口/区域中心的紧凑卡片，避免全屏无边框窗口被窗口管理器移位。
  Windows 保留原有全屏倒计时与浮窗录制排除。

操作系统必须提供运行中的图形会话、D-Bus、匹配桌面的 xdg-desktop-portal ScreenCast 后端、
PipeWire 服务（Wayland）、PulseAudio 或 PipeWire-Pulse 服务（音频）以及系统驱动。
这些是桌面基础服务，不是需要用户另装的应用编码依赖；将它们打包进 AppImage 不能替代桌面服务。
JavaFX 21 Linux UI 使用 X11，Wayland 桌面还需提供 XWayland（录制数据仍来自原生 PipeWire）。

### 从源码构建（x86_64）

推荐在 Ubuntu 22.04 构建以降低 glibc 基线；本地 Ubuntu 24.04 构建的二进制不能保证在更旧系统运行。
构建机器需要 Java **JDK** 21、Maven、编译工具及开发头文件：

```bash
sudo apt-get install build-essential pkg-config nasm libx264-dev libx265-dev \
  libpulse-dev libxcb1-dev libxcb-shm0-dev libxcb-xfixes0-dev libglib2.0-dev libx11-dev \
  gstreamer1.0-tools gstreamer1.0-plugins-base gstreamer1.0-pipewire pulseaudio-utils libgtk-3-dev libayatana-appindicator3-1
./tools/build-linux-ffmpeg.sh
# 固定或校验 FFmpeg 源码包：FFMPEG_VERSION=8.0.1 FFMPEG_SOURCE_SHA256=... ./tools/build-linux-ffmpeg.sh
# 从可信来源获取 appimagetool，设置其路径（不会自动执行未知系统工具下载）：
APPIMAGETOOL=/absolute/path/to/appimagetool ./tools/build-appimage.sh
mvn test
# X11 实际抓屏、MP4 停止封装测试（可用 xvfb-run 包装）
mvn -Dscreenrec.linux.integration=true test
```

`tools/build-linux-ffmpeg.sh` 从 FFmpeg 8.0.1 源码构建定制引擎，开启 XCB 抓屏、PulseAudio、x264/x265；
不复用系统的 FFmpeg 可执行文件。FFmpeg 自身库静态链接，外部依赖由 AppImage 脚本自动收集。
打包过程不打包 glibc 和显卡驱动；FFmpeg 配置、校验值及许可证保存在项目引擎目录。
分发时也需要满足 FFmpeg/x264/x265 等 GPL 组件的对应源码提供义务；仅附带许可证不等于完成全部义务。
CI 配方见 `.github/workflows/linux-appimage.yml`，Wayland 授权流程仍需 GNOME/KDE/其他目标桌面人工验收。


### 1.0.16 程序声音与选择界面

Windows 与 Linux 新增「特定程序声音」。程序选择下拉框可按名称片段实时筛选，系统声音的两项单选使用跟随深浅主题和强调色的圆环。

### 1.0.15 窗口行为修复

主窗口统一使用系统原生标题栏和边框，由 Windows、Linux 窗口管理器、macOS 管理最大化、最小化、还原、拖动和缩放；不再以手动修改窗口尺寸模拟最大化。标题使用 `app.name`，图标使用项目 `screen-recorder-*.png` 资源；Windows 启动器/安装包使用同系列 ICO，AppImage 使用同系列 PNG。录制状态提示保留在应用内容区。

Linux 另有 GTK 还原边界兼容处理：仅当系统已退出最大化、但窗口仍停留在最大化尺寸时恢复此前正常几何。Windows 原生窗口和 Linux X11/Openbox 有运行验证；**macOS、真实 Wayland 桌面及不同 Linux 窗口管理器仍需实机回归**，不能将跨平台源码修复视为所有系统均已验收。录制边框、倒计时、悬浮控制条仍保持专用无边框窗口，不适用主窗口装饰。

### 自行构建 Windows EXE / MSI（x64）

在 Windows PowerShell 中进入仓库根目录，准备上述 JDK、Maven、WiX 3 和完整 `ffmpeg/win/`（包含 DLL、辅助程序、许可证）。不要用 Linux JAR 生成 Windows 安装包。

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21" # 改为实际 JDK 路径
$env:Path = "$env:JAVA_HOME\bin;C:\Program Files (x86)\WiX Toolset v3.11\bin;$env:Path"
java -version
mvn -version
jpackage --version
candle -?

mvn "-Pwin,fatjar" clean package
if ($LASTEXITCODE -ne 0) { throw "Maven build failed" }
.\tools\build-installer.ps1 -Version 1.0.18
```

脚本一次生成：

- `target/installer-<时间戳>/output/ScreenRecorder-1.0.18.exe`：EXE 安装包。
- `target/installer-<时间戳>/output/ScreenRecorder-1.0.18.msi`：MSI 安装包。
- `target/installer-<时间戳>/image/ScreenRecorder/ScreenRecorder.exe`：免安装应用目录的启动器；分发时必须带上整个 `ScreenRecorder/` 目录，而不是只复制 EXE。

安装包未签名，SmartScreen 提示不表示构建失败。构建不会自动安装或上传发布。若 PowerShell 阻止项目脚本执行，可单次使用 `powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\build-installer.ps1 -Version 1.0.18`。

### 自行构建 Linux AppImage（x86_64）

须在 **Linux x86_64** 上执行（Windows 可用 WSL Ubuntu 24.04）。建议把仓库放在 Linux 自有目录，如 `~/Projects/ScreenRecorder`，避免 `/mnt/c`、`/mnt/d` 的权限/时间戳问题。AppImage 不能用 Windows `jpackage` 交叉构建。

Ubuntu 24.04 构建依赖：

```bash
sudo apt-get update
sudo apt-get install -y openjdk-21-jdk maven python3 curl pkg-config squashfs-tools   gstreamer1.0-tools gstreamer1.0-plugins-base gstreamer1.0-plugins-good   gstreamer1.0-pipewire pulseaudio-utils libayatana-appindicator3-1   libgtk-3-0t64 libfuse2t64 libsndio7.0 libx264-164 libx265-199

export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH"
java -version
mvn -version
```

准备完整项目 `ffmpeg/linux/`，包括 `ffmpeg`、`ffprobe`、`portal-capture`、`x11-windows`、`tray-indicator` 和许可证（必要时按 `tools/build-linux-ffmpeg.sh` 重建）。准备可信的官方 [appimagetool x86_64](https://github.com/AppImage/appimagetool/releases)，核验下载版本和校验值后放在 `tools/packaging-cache/appimagetool-x86_64.AppImage`。也可用 `APPIMAGETOOL=/绝对路径/appimagetool` 指定。建议固定工具版本及 SHA-256，避免持续发布版本漂移。

```bash
chmod +x tools/packaging-cache/appimagetool-x86_64.AppImage
chmod +x ffmpeg/linux/{ffmpeg,ffprobe,portal-capture,x11-windows,tray-indicator}

# Linux 引擎及普通测试；需要桌面环境的测试另行执行
mvn -Plinux test

# 脚本自行构建 Linux fat JAR、jlink 运行时，并捆绑动态库
VERSION=1.0.18 bash tools/build-appimage.sh

# 检查产物和捆绑引擎，不依赖宿主机安装 Java/FFmpeg
(cd target && sha256sum -c ScreenRecorder-1.0.18-x86_64.AppImage.sha256)
target/ScreenRecorder-1.0.18-x86_64.AppImage --appimage-extract-and-run --engine-version
target/ScreenRecorder-1.0.18-x86_64.AppImage --appimage-extract-and-run --capture-self-test
```

产物：`target/ScreenRecorder-1.0.18-x86_64.AppImage` 及 `.sha256`。有 FUSE 时可直接运行；没有 FUSE（例如部分 WSL 环境）使用 `--appimage-extract-and-run`。基于 Ubuntu 24.04 构建的产物不保证支持更老的 glibc 系统；须在计划支持的最老发行版构建并实测。公共分发 GPL 引擎时，须提供精确对应的源码及第三方许可证，不能只附上游首页链接。

可选的隔离 X11 窗口回归（不会操作现有桌面窗口）：

```bash
sudo apt-get install -y xvfb openbox wmctrl xdotool x11-utils
env -u WAYLAND_DISPLAY GDK_BACKEND=x11 xvfb-run -a -s '-screen 0 1920x1080x24'   sh -c 'openbox >/tmp/screenrec-openbox.log 2>&1 & sleep 2; python3 tools/test-linux-window.py target/ScreenRecorder-1.0.18-x86_64.AppImage --appimage-extract-and-run'
```
