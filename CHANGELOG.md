# Eta Duo 更新日志

## v0.0.8-beta（versionCode 8）

### 修复
- **应用内更新下载提示 403**：原 `downloadLinks` 指向 Eta-Duo 仓库的发行附件，该仓库 release 附件启用了热链保护（脚本/缺失 Referer 一律 403）。已将更新配置直链切换为 `MoYun-Releases` 仓库的可用发行附件；同时下载器补充浏览器 `User-Agent` + `Referer: https://gitee.com/` 请求头，并对 403 给出友好提示与「浏览器下载」回退入口。
- **取消下载后「关闭」按钮无响应**：更新下载弹窗的状态机缺陷——取消后停留在 `CANCELLED` 态，而「关闭」动作仍调用 `cancel()`（状态不变），弹窗判定 `dlState != IDLE` 恒成立导致无法关闭。新增 `reset()`（回到 `IDLE` 真正关闭弹窗），并重构弹窗状态机：下载中仅「取消下载」、完成后「安装/关闭」、失败后「重试/关闭(或浏览器下载)」、取消后「关闭」均可正常关闭。

## v0.0.6-beta（versionCode 6）

### 修复
- **Agent Runtime 服务绑定失败（核心）**：`AgentRuntimeWire` 原先硬编码 ComponentName 包名为代码 namespace `io.github.mangi.eta`，而实际安装包名是 `com.eta.duo.dlam`，导致 `bindService` 永远解析不到服务。改为使用 `BuildConfig.APPLICATION_ID`。
- **侧栏拖动时拼图图标泄漏/与悬浮 Dock 重叠**：侧栏横向位移时 PaneDock 的 Skills 项进入可见区并与悬浮 Dock 重叠。给 PaneDock 底部加 `Dock 安全区(80dp)` 避让，并在首页右上角新增 Skills 入口按钮。
- **语音识别/TTS 不检测设备服务**：新增 `SpeechDeviceDetection`，列出设备上的 RecognitionService、默认识别服务、离线 on-device 语言模型、TTS 引擎及默认项，分别挂到语音识别页与语音合成页。
- **日志记录不完整**：新增 `DuoActivityLifecycleLogger`（对齐 MoYun Weather 的 ActivityLifecycleLogger），在 Application 初始化，补齐 Activity 生命周期/导航日志；DuoLogger 含环形缓冲、文件分段轮转、崩溃处理器、导出/分享。

### 新增
- **Linux 环境扩展**：在 Alpine/proot 环境配置中新增 rsync、adb(android-tools)、Syncthing、图形环境（X11 + TigerVNC + XFCE4，可选择是否下载）四组工具包配置，并接入「Linux 环境 → 可选工具」列表（中英文案）。
- **构建内存适配**：4GB 构建机上将 Gradle/Kotlin daemon 堆限制在内存内（-Xmx2048m/1024m），单 worker 避免编译/R8 并发抢内存；本版临时关闭 R8 混淆与资源压缩以产出可用签名包。

### 说明
- 正式签名：MoYun (DLAM) 证书。
- 本版因 4GB 沙箱内存限制临时关闭 R8（`isMinifyEnabled=false`/`isShrinkResources=false`），包体略大但功能完整；待充足构建机再开启混淆。

## v0.0.5-beta（versionCode 5）

### 修复
- **本地模型导入未生效**：模型页改为系统多选文档选择器，按 `.gguf` 过滤后拷贝进模型目录并触发重扫。
- **浅色模式看不清**：液态玻璃（duoGlass）背景色随明暗主题切换，修复无 HazeState 兜底时一律深色导致浅色模式黑块/文字发暗的问题。
- **悬浮底栏遮挡内容**：统一新增 Dock 安全区（80dp）；聊天输入区按 `IME ∪ 导航栏+Dock` 取最大值避让，设置/模型/网页直聊/日志等一级页底部均保留 Dock 空间。
- **模型能搜索但无法下载**：修复下载完成后误调 `cancel()` 删除已下载文件的根因；改用 `dismissCompleted()`；修复服务端忽略 Range 返回 200 时续传写坏文件、total 重复计数、rename 失败等问题。
- **网页直聊无品牌 Logo**：为 13 个模型入口配置真实品牌图标（Kimi/DeepSeek/豆包/通义/智谱/元宝/文心/百川/ChatGPT/Claude/Gemini/Grok/小艺），无图标时退化为通用图标。
- **去除原版更新检测**：设置页不再查询 GitHub `Mangi-11/Eta`，统一走墨云统一更新服务。

### 新增
- **底栏一级化**：直聊/模型/本地模型/日志改为一级 Tab（单实例、清栈导航），二级页与一级页头部/返回逻辑区分。
- **应用内更新下载**：支持 Gitee Release 直链与蓝奏云直链，应用内带进度条动画下载，完成后通过 FileProvider 唤起系统安装器，无需跳转浏览器；不可信地址拒绝下载。
- **历史公告入口**：设置「关于」新增「历史公告」，查看墨云统一更新服务推送的全部公告。
- **日志页独立化**：日志从弹窗升级为一级页面。

### 说明
- 正式签名：MoYun (DLAM) 证书，release 启用 R8 混淆与资源缩减。
- 本机（CI）无 Android 工具链，构建需在 JDK 25 + Android SDK 37 环境执行 `./gradlew assembleRelease`。
