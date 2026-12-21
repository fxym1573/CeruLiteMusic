# Ceru Lite

轻量级 Android 音乐播放器，基于 Jetpack Compose + Media3 构建。以「插件化音源」为核心：本地音乐管理与在线音源通过统一能力接口接入，支持逐字歌词、边听边缓存、多版本音质下载与歌单备份。

- 包名：`com.cerulite.music`
- 当前版本：`1.0`（`versionCode = 1`）
- 最低系统：Android 7.0（API 24）
- 仓库：`fxym1573/CeruLiteMusic`（私有）

## 功能特性

- **本地音乐**：扫描本机音频、按歌曲/歌手/专辑/文件夹浏览，支持搜索、排序、播放全部与随机播放。
- **在线音源**：通过 JS 插件接入在线曲库，支持搜索、榜单、热搜词、热门歌单、在线歌单分类与评论。
- **音源类型**：导入时可指定 `自动识别 / 聆澜音源 / LX 音源 / MusicFree`，类型会实际影响解析与运行时适配。
- **统一能力口**：榜单、热搜、热门歌单、排行榜、下载音质、歌词等能力由 `DiscoveryCapability` / `LyricCapability` 统一契约分发，插件负责数据处理，App 只消费结果。
- **逐字歌词**：插件返回逐字则用插件的；否则回退到内置酷我逐字客户端，优先用歌曲自带 rid 直连，其次按「歌名 + 歌手」多候选搜索并按元数据/歌词相似度选优。
- **播放**：Media3 ExoPlayer，支持列表循环 / 单曲循环、播放队列、播放历史、睡眠定时、桌面歌词、播放器主题与歌词显示方式（逐字优先 / 逐行优先）。
- **边听边缓存**：基于 Media3 `SimpleCache`，可配置缓存目录与大小上限，按音质分段统计占用。
- **音质与下载**：读取音频参数识别音质等级，按插件提供的档位选择下载；支持加密音频（QMC / CENC）解密播放。
- **歌单与备份**：自建歌单、平台歌单导入（链接/编号）、加密歌单文件（`.cmpl` / `.cpl`）、自动/手动备份与恢复。
- **设置**：音源优先级与启停、线路检测、音源更新检测、下载目录、软件缓存清理、日志查看等。
- **应用内更新**：检查 GitHub Releases → 版本比较 → 更新说明 → 镜像测速选线路 → 下载 APK → 请求安装权限并拉起安装（见「更新机制」）。

## 技术栈

- Kotlin + Jetpack Compose（Material 3）
- AndroidX Media3（ExoPlayer / MediaSession）
- 协程（Coroutines / Flow）+ LiveData
- WebView JavaScript Bridge 运行 JS 音源插件
- HttpURLConnection（网络请求，无 OkHttp 依赖）
- Coil（封面）、jaudiotagger（音频标签）
- Gradle Kotlin DSL（AGP + Compose Compiler + Hot Swan）

## 目录结构

```
app/src/main/java/com/cerulite/music/
├── MainActivity.kt            # 入口 Activity
├── data/                      # 数据层与音源插件
│   ├── JsPluginRepository.kt  # 插件管理、能力契约与分发（DiscoveryCapability / LyricCapability）
│   ├── JsPluginRuntime.kt     # WebView JS 运行时、Bridge、依赖 polyfill
│   ├── KuwoLyricsClient.kt    # 内置酷我逐字歌词客户端
│   ├── PlatformLyricsDecoder.kt / LyricsParser.kt  # 歌词解码
│   ├── MusicRepository.kt / ScanFoldersRepository.kt  # 本地曲库与扫描
│   ├── PlaylistStore.kt / BackupManager.kt         # 歌单与备份
│   ├── DownloadExecutor.kt / PlayerSettings.kt     # 下载与设置
│   └── plugin/v3/             # V3 插件协议实现（沙箱、服务、缓存、投递）
├── player/                    # 播放层
│   ├── PlaybackService.kt / PlayerRepository.kt    # 播放服务与状态管理
│   ├── PlaybackCache.kt / V3AudioCache             # 边听边缓存
│   ├── DecryptingDataSource.kt / *Decryptor.kt     # 加密音频解密
│   └── DesktopLyricsService.kt / SleepTimer.kt     # 桌面歌词 / 定时
├── ui/                        # Compose UI
│   ├── CeruLiteApp.kt         # 应用导航骨架
│   ├── screens/               # 各功能页面
│   ├── components/            # 通用组件（含 AppUpdateDialog）
│   └── theme/                 # 主题
├── update/                    # 应用更新
│   ├── UpdateChecker.kt       # GitHub Releases API + 版本比较 + APK 选择
│   ├── MirrorSelector.kt      # 下载镜像测速选线路
│   ├── ApkDownloader.kt       # APK 下载（MediaStore / FileProvider）
│   └── ApkInstaller.kt        # 安装权限与 intent
└── util/                      # 日志、平台名、时间工具
```

## 音源插件

音源通过 JS 插件导入，支持网络 URL 与本地文件，类型分为 `AUTO / LINGLAN / LX / MUSICFREE`。三类协议各有适配层，但对上层统一暴露能力接口：

- `DiscoveryCapability`：`rankBoards()` 榜单列表、`rankList()` 榜单详情、`hotKeywords()` 热搜、`hotPlaylists()` 热门歌单、`qualitySizes()` 下载音质档位。
- `LyricCapability`：`fetch()` 歌词，插件有逐字则用插件的，无则走内置酷我逐字回退。
- MusicFree 订阅会聚合为**一个**插件（成员以 `mf_0..n` 标识），支持其 CommonJS 模块导出与依赖 polyfill。
- V3 插件通过 WebView 沙箱运行，host 名 `CeruMusicAndroid`、JS bridge `CeruMusicJs`（协议兼容标识符，保持不变）。

## 存储路径

所有外部存储位于 `Download/CeruLiteMusic/`：

| 子目录 | 用途 |
| --- | --- |
| `music/` | 下载的歌曲 |
| `cache/` | 边听边缓存（封面、歌词、Media3 片段） |
| `log/` | 应用日志 |
| `Update/` | 应用更新下载的 APK |

> 说明：`[by:CeruMusic]` 歌单标记、`CeruMusic-PlaylistSecretKey` 加密密钥、插件 host 与 JS bridge、User-Agent 中的 `CeruMusic` 前缀均为兼容标识符，与旧版本数据/插件互通，不属于显示名。

## 构建

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

安装到设备（如 MuMu 模拟器 `127.0.0.1:16384`）：

```bash
adb connect 127.0.0.1:16384
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 更新机制

「我的 → 关于 Ceru Lite」点击触发检查更新，流程：

1. `UpdateChecker` 请求 `https://api.github.com/repos/fxym1573/CeruLiteMusic/releases/latest`，按 tag 比较版本、提取更新说明、按设备 ABI 选择 APK asset。
2. `MirrorSelector` 并发探测直连 + 14 个 gh-proxy 镜像（HEAD 优先、Range 降级，共享 6s 超时），按 RTT 排序供选择。
3. `ApkDownloader` 下载到 `Download/CeruLiteMusic/Update/`，回调进度并支持取消。
4. `ApkInstaller` 检查「安装未知来源」权限，必要时跳转系统设置，随后拉起安装器。

> 注意：仓库为**私有**，匿名调用 GitHub releases API 会返回 404。要启用应用内更新，需为更新请求配置访问令牌，或把版本信息/releases 放到可公开读取的位置。

## 说明

- 本项目为个人使用/学习用途，音源插件由用户自行导入，项目不内置任何第三方音源配置。
- 插件脚本 `qingmusic-v3-plugin.js` 仅本地保留，不随仓库发布。
