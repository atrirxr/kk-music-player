# kk player

一个基于 Kotlin 的 Android 音乐播放器，支持本地音乐与 WebDAV 云音乐播放。采用 Material 3 设计，搭载 ExoPlayer / Media3 播放引擎，提供后台播放、商籁（Sonnet）/ 绘光（Lumière）动态歌词 PV 与液态玻璃界面。

- 仓库：[atrirxr/kk-music-player](https://github.com/atrirxr/kk-music-player)
- 下载：[最新 Release](https://github.com/atrirxr/kk-music-player/releases/latest)

## 功能

- **本地音乐** — 通过 MediaStore 扫描设备音频文件（使用 `content://` Uri 播放），按艺术家+专辑排列
- **WebDAV 云音乐** — OkHttp 原生 PROPFIND 实现（兼容 Alist），支持目录浏览、流式播放、封面预缓存、按歌手/专辑排序、断开即清除会话与加密凭据
- **本地/云端歌词** — 同目录 sidecar 支持 `.lrc`、`.vtt`、`.ttml`、`.qrc`、`.yrc`、`.krc`、`.fia` 以及翻译歌词 `.t.lrc` / `.t.vtt`，兼容 `track.lrc` 与 `track.mp3.lrc` 命名；同一首歌有多个格式时按设置页“本地歌词格式优先级”选用（`.fia` 始终最优先）。解码支持 UTF-8/UTF-16 BOM、GB18030 回退、Kugou KRC（`krc1` XOR + zlib）与换行归一。
- **内嵌歌词多轨** — 按需 HTTP Range 读取标签，无需下载整首歌曲；支持 MP3 ID3v2 `USLT` / `TXXX`（含 UTF-16 双 BOM、v2.2/v2.4、多 USLT 原文/翻译识别）、FLAC Vorbis `LYRICS`、MP4/M4A `©lyr`；支持 LX Music `[awlrc:...]` 权威逐字容器，无歌词时不再误标“纯音乐”
- **歌词解析** — 本地 sidecar 与内嵌歌词依次经来源选择后交给统一解析器：LRC、增强 LRC（逐词时间）、VTT、TTML（逐词/逐行估算、翻译、罗马音、合唱标记）、QRC、YRC、KRC、AWLRC 与 Folia `.fia` 文档；同时间戳原文/译文自动分离并保留逐字时间轴
- **双语歌词** — 相同（含 1ms 内）时间戳的多行自动合并为原文与译文（兼容分块排列或 `.12`/`.120` 精度差异，并自动分离罗马音）：动态歌词舞台只呈现原文（保留逐字时间轴），标题下方小歌词默认优先显示译文（其次罗马音）。设置页“小歌词无译文时显示原文”开关（默认开启）控制当前行无译文时是否回退显示该行原文，关闭则无译文时自动隐藏小歌词
- **商籁歌词 PV** — 移植自 Folia 商籁可视化歌词（`ui/sonnet/`），支持 LRC（多时间标签、偏移、逐词时间）与内嵌歌词；7 种分镜排版、镜头跟随与节奏呼吸、MG 几何/粒子装饰、转场与片尾字幕海报，无歌词时回落为 La Folia 五线谱动画
- **绘光歌词 PV** — 移植自 Folia 绘光（`ui/lumiere/`）的核心精简版：光场（多束体积光 × 烟雾丁达尔、光源眩光、焦散与干涉条纹；Android 13+ 用 AGSL 逐像素渲染，更低版本降级为低分辨率 CPU 光场）、10 族共 30 个光位、浮尘与前景散景、歌词窗口（横排 / 竖排 / 纵横交错三种排版、逐字点亮、受光变亮、光晕与四芒闪点、崩解与聚拢、当前行保护框）、镜头光位交接、段落转场（熄灯 / 闪白 / 拉焦）与运镜；设置页「歌词动效」可在商籁与绘光之间切换，回到歌词页立即生效
- **液态玻璃界面** — 高透折射玻璃底栏、标签切换透镜、玻璃滑块、空闲椭圆折叠与滚动隐藏；三层景深雪花背景，省电模式或关闭开关时自动降级；歌曲列表中当前播放歌曲最右侧显示动态 Glass orb 标识
- **后台播放与通知栏** — Media3 `MediaSessionService` 实现，支持系统媒体控制与 Android 13+ 通知权限
- **底栏封面入口** — 底部导航栏第 4 位实时显示当前歌曲封面，点击进入播放/歌词二级界面
- **歌词页手势** — 歌词页不显示顶部返回按钮与短横杠，在歌词舞台中间区域右滑即可返回列表（系统返回手势仍可用）
- **主题色定制** — 设置页提供 16 种快捷色盘与自定义取色，替换默认红色强调色（图标、开关、滑块、选中态等）
- **设置页分组** — 设置项按「播放 / 歌词 / 界面 / 关于」分组；新增通知栏播放控制开关（关闭后隐藏媒体卡片，不影响后台播放）、播放模式按钮显隐（播放页顺序 / 随机圆形玻璃按钮）、隐藏顶部状态栏（下滑临时呼出）

## 开源项目与代码来源说明

本项目的部分界面与可视化代码移植、改编自其它开源项目。完整说明与许可证全文见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) 及 [`licenses/`](licenses/)，相关源文件头部也保留了来源、版权与许可注释。

| 项目 | 作者 / 版权 | 许可 | 本项目使用方式 |
|------|-------------|------|----------------|
| [shahadot786/android-music-player](https://github.com/shahadot786/android-music-player) | shahadot786 and contributors | Apache-2.0 | 基础项目：沿用本地音乐、Media3 后台播放等架构并重构为 Kotlin |
| [Folia](https://github.com/chthollyphile/folia-major) | chthollyphile and Folia contributors | AGPL-3.0（[全文](licenses/Folia-AGPL-3.0.txt)） | `ui/sonnet/` 商籁动态歌词 PV 由 `src/components/visualizer/sonnet/` 移植为 Kotlin/Canvas；`data/lyrics/` 本地歌曲歌词解析管线由 `src/utils/lyrics/` 与 `src/services/localMusicService.ts` 移植，并新增上述双语分离与移动端适配 |
| [meetube / MeeTube](https://github.com/yashoncode/meetube) | Copyright (C) 2026-present yashoncode | GPL-3.0（[全文](licenses/meetube-GPL-3.0.txt)） | `ui/glass/` 液态玻璃容器、折射底栏、导航透镜、滑块、折叠/隐藏与雪花背景由 Java 移植为 Kotlin |
| [Kyant backdrop](https://github.com/Kyant0/backdrop) v2.0.0 | © 2025 Kyant | Apache-2.0 | `GlassView.kt` 中圆角矩形折射、色散与镜面高光 AGSL 着色器 |

> 根目录 `LICENSE` 为 Apache-2.0，不改变上述第三方部分的许可。再次分发源码或 APK 时，请保留 `THIRD_PARTY_NOTICES.md`、源文件头注释与 `licenses/` 中的许可证全文，并遵守 AGPL-3.0 / GPL-3.0 的相应要求。

其余通过 Gradle 引入的依赖（AndroidX、Media3、OkHttp、Glide、Palette、WaveformSeekBar 等）遵循各自许可，详见 `THIRD_PARTY_NOTICES.md`。

## 技术栈

| 组件 | 方案 |
|------|------|
| 语言 | Kotlin 2.0（Coroutines + ViewModel + LiveData） |
| 最低 SDK | 24 (Android 7.0) |
| 目标 SDK | 35 (compileSdk 36) |
| 播放引擎 | Media3 ExoPlayer / MediaSession 1.10.1 |
| 云协议 | WebDAV（OkHttp PROPFIND + Range，兼容 Alist） |
| 图片加载 | Glide + glide-transformations |
| 波形控件 | WaveformSeekBar |
| UI | Material 3、ViewBinding、液态玻璃（`GlassView` / `GlassSource` / `NavLens` / `GlassSlider` / `LiquidRod` / `NavFold`） |

设置页提供“液态玻璃”开关：关闭后或系统开启省电模式时自动降级为普通毛玻璃效果。

设置页还提供“雪花背景”开关（默认开启）：三层景深雪花直接绘制到窗口且不进入玻璃模糊采样层，约 30fps，省电模式、关闭系统动画或切到后台时自动暂停。

底部导航栏支持两类收起/展开方式：
- **滚动收起、回滚展开**（参考 `NavHider`）：音乐列表向下滚动累计超过 24dp 记为一次下滑，第二次下滑时底栏滑出屏幕下缘，继续下滑滚动不会被拦截；向上回滚或回到顶部时底栏自然滑回。在底栏上主动下滑同样需连续两次才会收起。播放歌词页无列表滚动，底栏隐藏后上滑任意位置即可拉回。
- **空闲自动椭圆收缩**（参考 `NavFold`）：无操作达到设定时长后收缩为最右侧的 88×61dp 椭圆玻璃外框并显示当前封面；点击椭圆或上滑即可展开。时长可在设置页滑动档位选择（1 / 3 / 5 / 10 / 20 / 30 / 60 秒或“不收缩”，默认 5 秒）。

## 安全设计

- WebDAV 密码通过 **Android Keystore (AES-GCM)** 加密后保存在 `SharedPreferences`，自动迁移旧的明文配置，且不会写入云备份。
- 自签名 HTTPS 证书默认**不信任**；如确有需要，可在云音乐登录页勾选“信任自签名 HTTPS 证书（仅当前服务器）”，只对当前服务器域名生效。
- `Authorization` 请求头只注入到当前 WebDAV 服务器主机；跨域重定向（如 Alist 跳转 CDN）时 OkHttp 自动剥离认证头。
- Intent 仅传递队列来源标识（本地起始歌曲 ID / 云端目录路径与起始文件 URL），不传输整份歌曲列表，避免 `TransactionTooLargeException`。
- 签名文件、密钥配置、`local.properties` 与本地缓存均已加入 `.gitignore`，不会随仓库发布。

## 云音乐配置

连接地址格式：`http://服务器IP:端口/dav`（HTTPS 亦可）

推荐使用 [Alist](https://alist.nn.ma/)，默认 WebDAV 路径为 `http://192.168.1.100:5244/dav`。

支持的音频格式：`mp3, wav, flac, ogg, aac, wma, m4a, opus`

## 构建与签名

### 前置要求
- JDK 17
- Android SDK 36

### 命令

```bash
# Debug APK
./gradlew assembleDebug

# 运行 JVM 单元测试（含 MockWebServer WebDAV 与内嵌歌词测试）
./gradlew testDebugUnitTest

# Android Lint 检查
./gradlew lintDebug

# Release APK（开启 R8 与资源压缩）
./gradlew assembleRelease
```

### Release 签名配置

签名密码不再硬编码在 `build.gradle` 中。在项目根目录创建 `keystore.properties`（已加入 `.gitignore`）：

```properties
storeFile=app/release.jks
storePassword=你的密钥库密码
keyAlias=release
keyPassword=你的密钥密码
```

若缺少该文件，Release 构建仍可执行（不附加正式签名）。若旧签名密码曾在公开文档中出现过，建议更换密钥或密码。

## 项目结构

```
app/src/main/kotlin/com/ran/kk_music_player/
├── MainActivity.kt                  # 主入口，底部导航 + 封面入口
├── PlayerActivity.kt                # 全屏播放器（观察 MediaSession 状态）
├── data/
│   ├── model/Song.kt                # 歌曲数据模型
│   ├── local/LocalMusicRepository.kt# MediaStore 本地曲库仓库
│   ├── lyrics/                      # 本地/云端歌词仓库、sidecar 查找、解码、多格式解析与内嵌歌词提取
│   ├── webdav/                      # WebDAV 客户端、路径工具、会话、队列快照、凭证加密
│   └── cover/                       # 云端封面提取与专辑去重缓存
├── playback/
│   ├── MusicService.kt              # 后台播放服务 (MediaSessionService)
│   ├── PlayerViewModel.kt           # 共享播放状态与进度
│   ├── MediaItemFactory.kt          # 构建带 MediaMetadata 的播放项
│   └── PlaybackPrefs.kt             # 播放模式持久化
└── ui/
    ├── music/MusicFragment.kt       # 本地音乐列表
    ├── cloud/CloudFragment.kt       # 云音乐登录/浏览/封面预载与排序
    ├── settings/SettingsFragment.kt # 设置与关于
    ├── adapter/                     # RecyclerView 适配器
    ├── sonnet/                      # 商籁歌词 PV（移植自 Folia，AGPL-3.0）
    ├── lumiere/                     # 绘光歌词 PV（移植自 Folia，AGPL-3.0）
    ├── theme/                       # 主题强调色
    └── glass/                       # 液态玻璃 UI（移植自 meetube，GPL-3.0）
```

## 版本

当前版本：v2.6 | `applicationId`: `com.ran.kk_music_player`

### v2.6

- 移植 Folia 绘光（Lumière）可视化歌词的核心精简版（`ui/lumiere/`）：体积光 × 烟雾光场（Android 13+ AGSL 逐像素渲染，低版本降级为低分辨率 CPU 光场）、10 族共 30 个光位、浮尘与前景散景、歌词窗口（横排 / 竖排 / 纵横交错、逐字点亮、受光变亮、光晕与四芒闪点、崩解与聚拢、当前行保护框）、镜头光位交接、段落转场与运镜；设置页「歌词动效」可在商籁与绘光之间切换
- 新增主题色定制：设置页提供 16 种快捷色盘与自定义取色，替换默认红色强调色
- 设置页按「播放 / 歌词 / 界面 / 关于」重新分组；新增通知栏播放控制开关、播放模式按钮显隐开关与隐藏顶部状态栏开关
- 底部导航栏自动收缩时长改为滑动档位（1 / 3 / 5 / 10 / 20 / 30 / 60 秒或“不收缩”）
- 修复 Android 13+ 首次启动时通知权限与本地音乐权限弹窗并发导致音频权限弹窗被关闭的问题
- 歌词舞台画布不再被原歌词区域裁剪，线条、几何、粒子与转场可延伸至状态栏与底部控制区

### v2.5

- 移植 Folia 本地歌曲歌词解析管线：同目录 sidecar 支持 `.lrc`、`.vtt`、`.ttml`、`.qrc`、`.yrc`、`.krc`、`.fia` 与翻译歌词 `.t.lrc` / `.t.vtt`，兼容 `track.lrc` 与 `track.mp3.lrc` 命名；设置页新增“本地歌词格式优先级”，同名多格式按用户顺序选用（`.fia` 始终最优先）
- 歌词文件解码支持 UTF-8/UTF-16 BOM、GB18030 回退、Kugou KRC（`krc1` XOR + zlib）与换行归一；解析支持 LRC、增强 LRC、VTT、TTML、QRC、YRC、KRC、AWLRC 与 `.fia` 文档，支持逐字时间、原文/译文/罗马音分离及 LX Music `[awlrc:...]` 权威容器；内嵌歌词支持多 USLT/TXXX 原文与翻译识别
- 修复歌词页标题下译文时有时无：相同时间戳（含分块排列、`.12`/`.120` 精度差异）的多行自动合并为原文与译文，`[offset:]` 同步平移原文与翻译轨
- 设置页新增“小歌词无译文时显示原文”开关（默认开启）：当前行无译文时回退显示该行原文，关闭则仅显示译文
- 底部导航栏改为第二次下滑才收起；自动收缩时长改为在设置页自定义（1–60 秒，默认 5 秒）
- 歌曲列表中当前播放歌曲最右侧显示动态 Glass orb 标识（本地与云端列表均支持）

### v2.4

- 修复音乐列表底栏滑出后继续向下滚动被手势拦截瞬间停住的问题：列表页不再抢占上滑手势，底栏隐藏后继续滚动保持原生惯性，向上回滚或回到顶部时底栏平滑滑回
- 底栏隐藏状态下不再拦截其不可见区域的点击，滑回动画增加防重入处理，改善连续滚动手感
- 歌词页移除顶部返回按钮与短横杠，新增歌词舞台中间区域右滑返回列表（系统返回手势仍可用）

### v2.3

- 新增 WebDAV 云歌曲内嵌歌词提取（MP3 ID3v2 `USLT`/`TXXX`、FLAC Vorbis、MP4 `©lyr`），按 Range 读取标签
- 双语歌词分离：动态歌词只显示原文，标题下方小歌词只显示译文
- 修复歌词缓存时长、无歌词误标“纯音乐”、云队列顺序与歌手/文件大小错位、断开会话残留、连接误判、路径拼接与云列表顶栏重叠等问题
- 补充 README、`THIRD_PARTY_NOTICES.md`、上游许可证全文与源码文件头署名
