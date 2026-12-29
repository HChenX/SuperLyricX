<div align="center">

# SuperLyricX

**新一代系统级通用歌词引擎与发布中枢**

无需逐个 Hook 音乐软件，仅需在 LSPosed 中勾选「系统框架」，即可自动匹配歌词、听歌识曲、校准时间偏移，并统一发布至各类状态栏 / 灵动岛歌词接收端。

[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](./LICENSE)
[![Plugin API](https://img.shields.io/badge/Plugin%20API-LGPL--2.1-green.svg)](./plugin-api/LICENSE)
[![JitPack](https://jitpack.io/v/HChenX/SuperLyricX.svg)](https://jitpack.io/#HChenX/SuperLyricX)
[![Android](https://img.shields.io/badge/Android-11%2B-3DDC84.svg)](https://developer.android.com)
[![Xposed API](https://img.shields.io/badge/LSPosed%20API-101%2B-orange.svg)](https://github.com/libxposed/api)
[![Telegram](https://img.shields.io/badge/Telegram-交流群-26A5E4.svg)](https://t.me/HChenX_Chat)

</div>

---

## 核心特性

- **系统级无侵入**：默认仅作用于「系统框架（`system`）」，无需勾选一堆音乐软件，也不受音乐 App 频繁更新失效的影响。
- **在线歌词与听歌识曲**：自动根据系统媒体信息在线匹配歌词与翻译；信息缺失或识别不准时，可自动截取系统播放音频进行听歌识曲（内置指纹识别，亦支持配置 AudD 密钥）。
- **智能偏移校准**：结合音频特征与多窗口校验，自动修正歌词提前或滞后问题，并在首页实时展示校准状态。
- **双协议统一发布**：原生提供 **SuperLyricApi 3.x** 与 **4.0** 服务接口，开箱即用适配支持 SuperLyricApi 的状态栏歌词、灵动岛等接收端，并保留音乐 App 原生接入的优先权。
- **应用黑名单**：一键屏蔽 B 站、抖音等视频或非音乐软件，防止误触发听歌识曲，修改后无需重启即时生效。
- **`.slxp` 插件扩展与内置商店**：面向 Apple Music、Spotify 等特殊场景提供轻量 `.slxp` 插件体系，内置插件商店，启用或停用插件时自动管理所需作用域。

---

## 快速使用

1. 安装 **SuperLyricX** APK（要求 Android 11 及以上，以及支持 libxposed API 101+ 的 LSPosed 框架）。
2. 在 LSPosed 管理器中启用模块，**仅需勾选「系统框架」**，然后重启手机。
3. 打开 SuperLyricX，确认首页系统服务状态正常；如不想某些视频应用触发识别，可在「应用黑名单」中勾选屏蔽。
4. 播放音乐即可在已接入 SuperLyricApi 的歌词显示端看到实时歌词。

---

## 插件生态与开发

当部分音乐软件无法通过常规元数据或网络准确获取歌词时，可通过插件按需扩展：

| 项目 | 说明 |
| --- | --- |
| [SuperLyricX-Plugins/submission](https://github.com/SuperLyricX-Plugins/submission) | 社区插件商店索引与开发者入驻申请（免 PR 自动同步） |
| [SuperLyricX-Plugin-Template](https://github.com/HChenX/SuperLyricX-Plugin-Template) | 官方 `.slxp` 插件开发模板（内置 HookTool 4.0 与打包任务） |
| [plugin-api](./plugin-api) | 插件开发 SDK，通过 JitPack 引入即可开发 |

在插件项目的 `build.gradle.kts` 中引入插件 API：

```kotlin
dependencies {
    compileOnly("com.github.HChenX:SuperLyricX:1.0.0")
}
```

> **提示**：第三方插件包含外部可执行代码，请在安装前自行核查插件源码仓库并区分风险。

---

## 交流与反馈

- **Telegram 交流群**：[@HChenX_Chat](https://t.me/HChenX_Chat)
- **Telegram 发布频道**：[@HChen_Module](https://t.me/HChen_Module)
- **问题反馈**：[GitHub Issues](https://github.com/HChenX/SuperLyricX/issues)

---

## 致谢

感谢以下优秀的开源项目对本项目的支持：

- [libxposed](https://github.com/libxposed/api) — 现代 Xposed API
- [HookTool](https://github.com/HChenX/HookTool) & [SuperLyricApi](https://github.com/HChenX/SuperLyricApi) — Hook 工具链与歌词传输协议
- [Miuix](https://github.com/compose-miuix-ui/miuix) — Compose UI 组件库
- [DexKit](https://github.com/LuckyPray/DexKit) — 高性能 DEX 检索工具
- [accompanist-lyrics-core](https://github.com/6xingyv/accompanist-lyrics-core) — 歌词解析核心

---

## 开源协议

- **SuperLyricX 本体**采用 [GNU General Public License v3.0 (or later)](./LICENSE) 协议开源。
- **`:plugin-api` 子模块**采用 [GNU Lesser General Public License v2.1 (or later)](./plugin-api/LICENSE) 协议开源，插件开发者可自由选择任意开源协议发布自己的插件。
