# Third-Party Notices / 第三方代码与许可说明

kk player 是在既有开源项目基础上重构、移植并新增功能而成的。本文件说明本仓库中使用或改编的其它项目代码、作者、许可协议及对应文件。各上游代码的版权与许可仍归原作者所有；本仓库根目录的 Apache-2.0 `LICENSE` 不改变下列第三方部分的许可要求。

## 1. 基础项目（上游）

- **shahadot786/android-music-player** — © shahadot786 and contributors
  - 来源：https://github.com/shahadot786/android-music-player
  - 许可：**Apache License 2.0**（见仓库根目录 `LICENSE`）
  - 使用方式：kk player 基于该项目的 Android 音乐播放器架构与早期 Java 代码二次开发，保留了 MediaStore 本地曲库、WebDAV 云音乐、Media3 `MediaSessionService` 后台播放、波形进度条和 Material 3 界面等基础思路。当前版本的 Kotlin 重构、液态玻璃 UI、商籁歌词 PV、云盘标签与内嵌歌词解析、凭据加密、队列与封面缓存等均为后续新增或改写。
  - 相关代码：`app/src/main/kotlin/com/ran/kk_music_player/` 下主界面、播放服务、数据层与列表适配器等。

## 2. Folia 商籁 / 绘光可视化歌词与本地歌词解析

- **Folia** — © chthollyphile and Folia contributors
  - 来源：https://github.com/chthollyphile/folia-major
  - 原始位置：`src/components/visualizer/sonnet/`、`src/components/visualizer/lumiere/`（TypeScript / PixiJS / GLSL）、`src/utils/lyrics/`、`src/services/localMusicService.ts`
  - 许可：**GNU Affero General Public License v3.0 (AGPL-3.0)**，许可证全文见 [`licenses/Folia-AGPL-3.0.txt`](licenses/Folia-AGPL-3.0.txt)
  - 使用方式：商籁部分移植为 Kotlin / Android Canvas 原生渲染引擎，包括节目编译、分镜排版、字体排版、字形运动、镜头跟踪、几何/粒子装饰、转场、片尾字幕海报与 La Folia 五线谱纯音乐动画；绘光部分移植为 Kotlin + AGSL / Canvas 的核心精简版，包括光场（体积光 × 烟雾、眩光、焦散、干涉条纹）、光位数据（10 族共 30 个光位）、浮尘、歌词窗口（三种排版、逐字点亮、受光变亮、光晕与四芒闪点、崩解与聚拢、当前行保护框）、镜头切块与光位选择、段落转场与运镜；本地歌词部分移植格式优先级、歌词文件解码（GB18030 / KRC 解密）、sidecar 查找、LRC / 增强 LRC / VTT / TTML / QRC / YRC / KRC / AWLRC / `.fia` 解析、内嵌多轨归一与来源选择，并针对移动端歌词解析、WebDAV 内嵌歌词和双语原文/译文分离做了修改。绘光未移植线稿、星空开场、十字爆闪、背景歌词碎片、bloom 与径迹。
  - 涉及文件：`app/src/main/kotlin/com/ran/kk_music_player/ui/sonnet/`
    - `SonnetMath.kt`
    - `SonnetProgram.kt`
    - `SonnetSceneModel.kt`
    - `SonnetTypography.kt`
    - `SonnetLyricsView.kt`
  - 涉及文件：`app/src/main/kotlin/com/ran/kk_music_player/ui/lumiere/`
    - `LumiereRig.kt`、`LumiereCatalog.kt`、`LumiereRigs*.kt`
    - `LumiereLightField.kt`、`LumiereProgram.kt`、`LumiereScene.kt`
    - `LumiereWindow.kt`、`LumiereLyricsView.kt`
  - 涉及文件：`app/src/main/kotlin/com/ran/kk_music_player/data/lyrics/`
    - `LyricFormatOrder.kt`、`LyricFileDecoding.kt`、`LyricFormatDetection.kt`
    - `LyricParserCore.kt`、`TtmlLyricParser.kt`、`AwlrcContainer.kt`、`FoliaLyricDocument.kt`
    - `LocalSongLyrics.kt`、`SidecarLyricLocator.kt`、`EmbeddedLyricsExtractor.kt`、`LyricsRepository.kt`
  - 各文件头部也保留了来源、版权与许可注释。

## 3. meetube / MeeTube 液态玻璃与雪花效果

- **meetube / MeeTube** — Copyright (C) 2026-present yashoncode
  - 来源：https://github.com/yashoncode/meetube
  - 许可：**GNU General Public License v3.0 (GPL-3.0)**，许可证全文见 [`licenses/meetube-GPL-3.0.txt`](licenses/meetube-GPL-3.0.txt)
  - 使用方式：将其 Java 液态玻璃组件移植并改写为 Kotlin，用于本应用的透明折射底栏、胶囊导航、滑块、空闲折叠、滚动隐藏和三层景深雪花背景；具体实现结合了 kk player 的界面尺寸与交互做了调整。另直接复用其 Glass orb 加载动画（`avd_glass_orb.xml`）作为歌曲列表中当前播放歌曲的标识。
  - 涉及文件：`app/src/main/kotlin/com/ran/kk_music_player/ui/glass/`
    - `Glass.kt`（全局开关与省电模式降级）
    - `GlassSource.kt`（RenderNode 采样内容层）
    - `GlassView.kt`（液态玻璃容器、渲染与折射/高光）
    - `GlassSlider.kt`（弹簧液态玻璃滑块）
    - `LiquidNavBar.kt`（`NavStyle.LIQUID` 底栏样式）
    - `LiquidRod.kt`（实心透明折射玻璃棒及 AGSL 着色器）
    - `NavLens.kt`（标签切换玻璃透镜运动）
    - `NavFold.kt`（空闲椭圆折叠与参考 `NavHider` 的滚动收起/展开）
    - `MotionTokens.kt`（运动曲线与弹簧插值）
    - `HomeEffectView.kt`（由 `HomeEffect` 迁移的雪花背景）
  - 另涉及文件：`app/src/main/res/drawable/avd_glass_orb.xml`（Glass orb 动画资源，来自 meetube `res/drawable/avd_glass_orb.xml`）与 `app/src/main/kotlin/com/ran/kk_music_player/ui/adapter/NowPlayingIndicator.kt`（当前播放标识绑定）
  - 各文件头部也保留了来源、版权与许可注释。

## 4. Kyant backdrop 折射着色器

- **Kyant backdrop v2.0.0** — © 2025 Kyant
  - 来源：https://github.com/Kyant0/backdrop
  - 许可：**Apache License 2.0**
  - 使用方式：`GlassView.kt` 中圆角矩形边缘透镜折射、七通道色散与镜面高光 AGSL 着色器移植自该项目（经由 meetube 的 vendor 实现参考）。
  - 相关文件：`app/src/main/kotlin/com/ran/kk_music_player/ui/glass/GlassView.kt`

## 5. 第三方依赖库

以下依赖通过 Gradle 引入，未修改其源码，分别遵循各自的开源许可：

| 依赖 | 用途 | 许可 |
|------|------|------|
| AndroidX AppCompat / Activity / ConstraintLayout / Lifecycle | Android 基础组件与生命周期 | Apache-2.0 |
| Material Components for Android | Material 3 组件 | Apache-2.0 |
| AndroidX Media3（ExoPlayer / MediaSession / OkHttp DataSource） | 音频播放、后台媒体会话与流式数据源 | Apache-2.0 |
| OkHttp（含 MockWebServer，测试） | WebDAV HTTP 客户端 | Apache-2.0 |
| Glide / glide-transformations | 图片加载与模糊变换 | BSD-2-Clause / Apache-2.0 |
| AndroidX Palette | 封面主题色提取 | Apache-2.0 |
| WaveformSeekBar（com.github.alexei-frolo） | 波形进度条 | 以依赖仓库声明为准 |
| Kotlin Coroutines | 异步与并发 | Apache-2.0 |
| JUnit 4 / kxml2 | 单元测试与 XML 解析 | EPL-1.0 / BSD |

## 6. 使用与分发提示

- 若向他人分发包含上述移植代码的源码或 APK，请同时保留本文件、各源文件头部注释以及 `licenses/` 下的 AGPL-3.0 与 GPL-3.0 许可证全文，并遵守对应许可证（尤其是 AGPL-3.0 与 GPL-3.0 的源码提供与相同方式共享要求）。
- 本仓库中由 kk player 作者独立新增的代码（如 WebDAV Range 歌词提取、内嵌歌词解析、双语分离逻辑、凭据加密与云队列修复等）未复制自其它项目；如与上游代码共同构成衍生作品，其分发仍需服从相应上游许可。
- 如发现署名遗漏或希望调整，请通过仓库 Issue 联系维护者补充更正。
