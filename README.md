<p align="center">
  <a href="README.md">简体中文</a> | <a href="README.en.md">English</a>
</p>

# KamiSpeed - 耳神速

开源安卓免 Root 游戏变速器，支持 **0.1x ~ 50.0x** 实时变速与 **0x 暂停**，兼容 Android 11 ~ 16。

<p align="center">
  <img src="assets/screenshot-v1.0.png" width="320" alt="KamiSpeed 截图">
</p>

## 功能

- **免 Root 独立容器**：游戏运行在隔离的 `:guest` 沙盒进程中，不改系统、不刷机，兼容主流渠道 SDK 登录。
- **0.1x ~ 50.0x 变速 & 0x 暂停**：时间轴连续不回跳，提供 Native / Native+Java / Native+H5 三档模式，自动适配真机与模拟器架构。
- **单游配置 & 存档备份**：每款游戏独立记忆默认倍率、自动开启、引擎模式与环境伪装，支持沙盒存档 ZIP 一键备份与恢复。
- **升级版游戏内悬浮窗**：分段滑杆、一键暂停、自定义快捷倍率、防误触锁、闲置自动贴边半透明、音量键快捷键，自动记忆上次位置与展开/收起状态。
- **现代化界面**：Material 3 深浅色 / 主题色 / 中英切换，内置首次权限体检、厂商防杀后台指引与引擎诊断。

## 下载

- **项目主页**：[https://mimikami.github.io/KamiSpeed/](https://mimikami.github.io/KamiSpeed/)
- **历史版本**：[Releases](https://github.com/Mimikami/KamiSpeed/releases)

## 快速上手

1. 安装 APK，首次打开按顶部体检卡授予悬浮窗、通知与忽略电池优化权限。
2. 点击「＋ 添加」将游戏加入大厅，可点齿轮为每款游戏单独设置默认倍率与模式。
3. 点击「启动」进入游戏，悬浮窗首次默认展开，后续自动记忆位置与展开/收起状态。
4. 游戏内可通过滑杆、快捷倍率、暂停键或音量键实时调速。

## 构建

环境：JDK 17、Android SDK (API 35)、NDK 27、CMake 3.22.1。

```bash
./gradlew :app:assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。

## License

[GPL-3.0](LICENSE) —— 使用、修改、分发本项目源码必须保留版权与作者信息，衍生作品须以相同许可证开源。Copyright © 2026 Mimikami.
