# Virtual GlanceBox

**Unofficial Android companion for Glance Box 1 · Agent 小屏 2.0.1**

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

**Virtual GlanceBox（Agent 小屏）是面向 [Glance Box 1](https://glance.show/zh-CN/) 配套软件的非官方开源 Android 客户端及 Windows 中转程序。** 本项目由社区独立开发，与 Glance 开发方 hnewcity 无隶属、赞助或背书关系。Glance 的名称、商标和相关知识产权归各自权利人所有。

用电脑上已有的 [Glance](https://glance.show/zh-CN/) 管理 Android 手机小组件的工作画面、待机画面和轮播。电脑端 AgentScreen 在本机读取 Glance 当前选中的主题与会话，手机端用 Canvas 绘制，桌面上也能播放短动画。连接走局域网或经典蓝牙，不需要接入云服务或购买实体屏。

[离线使用说明](docs/guide.html) · [桌面实录](docs/widget-demo.mp4) · [20 个主题预览](docs/themes.png) · [电脑端参数和协议](companion/README.md)

[GitHub Releases](https://github.com/Songdi-Deng/virtual-glancebox/releases) 提供 Windows 配套程序、Android APK、SHA-256 校验值及许可文件。安装后的中文名称为「Agent 小屏」。

<img src="docs/widget-wide.png" width="580" alt="Android 宽版小组件的浮标主题和三项演示会话">

## 兼容性

| 组件 | 支持范围 |
| --- | --- |
| Glance | [Glance Box 1 配套桌面应用](https://glance.show/zh-CN/)，Windows 版 **0.4.0** 已验证 |
| AgentScreen 电脑端 | Windows x64 |
| AgentScreen 手机端 | Android 8.0（API 26）及以上 |

其他 Glance 版本尚未完整验证。由于项目依赖 Glance 的本地状态接口与显示配置格式，Glance 更新后可能需要适配。本项目针对 glance.show 的 Agent 监控应用。

## 开始使用

1. 在 Windows x64 上启动原来的 Glance，打开 `release/AgentScreen.exe`。若提示正在运行旧版，选「是」可保留配对并切到 2.0。最小化后继续在托盘同步，关闭窗口将停止服务。
2. 在 Android 8.0 或更高版本上安装 `release/AgentScreen.apk`。本项目同一签名的 1.0.1 或 2.0.0 可直接覆盖安装。手机和电脑接入同一 Wi-Fi，在 App 点「扫码配对」扫描电脑上的二维码。已配对时可在「设置 → 重新扫码配对」扫描。无需填写 IP。
3. 在 App 点「添加到桌面」，或从系统小组件列表拖出「Agent 小屏」。长按拉宽可同时显示多个任务，点击 App 中的画面可常亮显示。需要批准或回答问题时，回到电脑操作。
4. 在 Glance 的「我的小屏」中展开「手机小组件」，选工作画面、待机画面和轮播。首次使用若列表里没有它，在 AgentScreen 左下角点「添加到 Glance」，然后重新进入「我的小屏」。

**Glance 显示手机硬件离线时，仍可切换主题。** 这条记录只用来保存软件小屏的显示偏好。手机连接状态请看 AgentScreen 右上角。请勿给这条记录配网、刷固件或重置硬件。无需通过「配对另一块小屏」添加手机。

### 选连接方式

| 场景 | 操作 |
| --- | --- |
| 同一 Wi-Fi 或有线电脑 | 确认局域网允许设备互访。电脑自动选择网卡，手机扫码即连。默认 TCP 端口为 58768。 |
| 公司网络超时 | 在 Windows 和 Android 系统蓝牙设置中完成配对。在 AgentScreen 点击「开启蓝牙」，手机重新扫码。Wi-Fi 失败后点「改用蓝牙」，按提示允许附近设备。 |
| 经常切换网络 | 扫描双通道二维码后，在手机「设置 → 连接方式」选「Wi-Fi 优先，失败时用蓝牙」。蓝牙连接时，自动模式约每分钟再试一次 Wi-Fi。 |
| 设备地址变化 | 仅手机 IP 变化时无需操作。电脑换 IP 后会自动更新二维码，再扫一次即可。 |

手机无相机时可以粘贴完整配对串。已连接时二维码会自动隐藏，点「显示二维码」即可重新查看。二维码和配对串都包含访问凭据，请勿分享。无需关闭防火墙、开放 Glance 的本机接口或做公网端口映射。

## 能控制哪些内容

- 10 个工作主题和 10 个待机主题可以分别选择，也支持跟随 Glance 当前轮播画面。默认工作画面是萤火虫，待机画面是鱼缸。关闭「在小屏上显示 Agent」可直接预览待机，并停止发送会话。
- 本项目独立绘制主题，和硬件固件在细节与帧率上有差异。支持电脑返回的 CPU、内存、任务统计、电池和已开启的额度数据。电脑亮度、固件更新、硬件配网不控制手机。
- 桌面动画由启动器播放短循环。在省电模式或部分启动器中，动画可能变慢或暂停。可在 App 设置中切换桌面动画、隐私和提醒。手机重启或强制停止后，请重新打开 App 恢复同步。
- 手机和实体屏使用独立设置。在配套程序左下角选择「从 Glance 移除手机小组件」，可恢复跟随第一块实体屏。没有实体屏时使用默认主题。

## 数据和隐私

本机兼容性验证使用 Windows 版 Glance 0.4.0。添加或移除显示记录会修改当前用户的 Glance 配置文件。程序先将原文件用 Windows DPAPI 加密备份到 `%LOCALAPPDATA%\AgentScreen\glance-before-change.dpapi`，保留其他配置和实体屏配对。平时只读本机状态及显示偏好，不改原版可执行文件。未来版本若修改内部接口，配套程序可能需要同步更新。

手机只获取精简的会话状态、来源、进度、用时、标题、项目简称、必要的原因和当前主题所需的统计。打开电脑端「隐私模式」后，项目、标题与原因不会发往手机。手机的隐藏选项仅控制小组件和通知中的文字。电脑端重置配对会使所有旧二维码失效。手机端「忘记此电脑」只移除该手机的记录。两种连接都校验扫码获得的证书指纹和令牌，Windows 凭据由 DPAPI 保护，手机端以 Android Keystore 中的密钥加密保存。

## 构建和验证

源代码在 `app/` 和 `companion/`。Windows 下使用 JDK 17、Android SDK Platform 35、Build Tools 35.0.0、Gradle 8.11.1 和 Go 1.26 或更新版本。先配置 `JAVA_HOME` 和 `ANDROID_HOME`。首次构建需要下载依赖。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleRelease
.\tools\Sign-Android.ps1
.\companion\build.ps1
.\tools\Package.ps1
```

本机可以先执行 `. .\.local\env.ps1`，再用 `gradle.bat --offline` 代替 `.\gradlew.bat`。发布目录是 `release/`，无需解压。`dist/` 留存 1.0.1。Windows 程序未使用商业代码签名。Android 发布签名默认保存在 `%LOCALAPPDATA%\AgentScreenBuild\signing`，口令使用当前 Windows 用户的 DPAPI 保护。后续升级请沿用同一密钥。不要随安装包分发签名材料。

### 可选设备测试

仅在专用测试模拟器上运行以下调试安装，避免覆盖正式签名的手机 App。将 `emulator-5554` 换成目标模拟器的序列号。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb.exe -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb.exe -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb.exe -s emulator-5554 shell am instrument -w show.agent.screen.test/show.agent.screen.DeviceChecks
```

本次用 Android 8 和 15 模拟器检查安装、扫码、主题切换和桌面组件。另用两个 Android 15 模拟器测试 RFCOMM 通信及自动切换，在本机 Windows 蓝牙适配器上验证服务注册与释放。模拟器网络测试使用回环端口转发，不能据此判断公司 Wi-Fi 是否允许设备互访，具体手机和 Windows 的实体无线连接仍需实机验证。预览使用虚构任务。本阶段不包含手表 App。

## 开源协议

本项目自行开发的源码与原创文档采用 [MIT License](LICENSE)（SPDX 标识 `MIT`）。任何人均可在保留版权与许可声明的条件下使用、修改、复制、分发及商用本项目，也欢迎通过 Issue 和 Pull Request 参与开发。

第三方材料和依赖继续遵循各自的许可证，Glance 原版软件、固件、品牌标识及其受保护的美术素材等权利属于各自权利人。项目的 MIT 协议仅授权本项目有权许可的内容。第三方许可见 [DM Sans](app/src/main/assets/DM-Sans-OFL.txt)、[ZXing](app/src/main/assets/ZXing-LICENSE.txt) 和 [Windows 组件](companion/THIRD_PARTY_NOTICES.txt)。
