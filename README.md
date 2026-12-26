<p align="center">
  <img src="docs/images/logo.svg" width="96" alt="myclash 三色纸飞机">
</p>

<h1 align="center">myclash for Android</h1>

<p align="center">
  基于 Mihomo 的原生 Android 代理客户端。导入自己的订阅，在手机上测速、切换节点，按应用管理代理。
</p>

<p align="center">
  <strong>Android 8.0+</strong> · <code>arm64-v8a</code> · <code>x86_64</code> · Kotlin &amp; Jetpack Compose · <a href="core/src/main/golang/go.mod">Mihomo v1.19.36</a>
</p>

<p align="center">
  <a href="#快速上手">快速上手</a> ·
  <a href="#接入方式">接入方式</a> ·
  <a href="#本地构建">本地构建</a> ·
  <a href="#开发与测试">开发与测试</a> ·
  <a href="docs/release.md">签名与发布</a>
</p>

<p align="center">
  <img src="docs/images/first-launch.png" width="36%" alt="首次启动时的订阅导入入口和默认接入范围">
  &nbsp;&nbsp;
  <img src="docs/images/overview.png" width="35%" alt="导入测试配置后的概览页，展示连接开关、路由模式和实时流量">
</p>

<p align="center"><sub>Android 模拟器截图 · 首次启动与导入本地测试配置后的概览页</sub></p>

## 快速上手

myclash 不提供节点或订阅服务。请准备一份可信的 Clash / Mihomo 配置，支持 HTTPS 订阅地址和本地 YAML 文件。

1. 在「概览」点 **「+ 导入订阅」**，粘贴 HTTPS 地址，或通过系统文件选择器打开 `.yaml` / `.yml` 文件。
2. 进入 **「节点」**，无需开启连接就能点「分组测速」。按延迟排序后，在支持手动选择的策略组里挑选出口。测速会通过节点发送少量请求，测得的是响应延迟。
3. 回到 **「概览」**，保留默认的「VPN 模式」和「规则」，点电源按钮，按系统提示授权。
4. 打开要使用代理的应用发起请求，再到 **「概览 → 活动连接」** 查看连接和出站链路。遇到问题时查看「运行日志」。

> [!NOTE]
> 当前版本已完成模拟器回归与临时证书签名演练，仍待真机验收。想在自己的设备上试用，可以[从源码构建调试包](#本地构建)。演练包使用独立包名和临时证书，不能用于正式升级。

## 接入方式

**接入范围**决定哪些应用的流量进入 myclash，**路由模式**决定这些流量如何转发。

| 使用场景 | 接入方式 | 如何设置 |
| --- | --- | --- |
| 希望手机上的应用共用一套规则 | VPN 模式 | 允许 Android 建立 VPN，默认绕过局域网和私有地址 |
| 只代理某些应用，或让某些应用绕过代理 | VPN 模式 | 在「设置 → 分应用代理」选择「仅代理选中应用」或「绕过选中应用」 |
| 只给 Termux、浏览器等支持手动代理的工具使用 | 本地端口 | 在目标工具中填写 `127.0.0.1:7890`，支持 HTTP 和 SOCKS5，无需 VPN 授权 |

两种接入方式都支持**规则**、**全局**和**直连**。规则模式按配置分流，全局模式使用全局策略组，直连模式直接访问目标。即使首页显示已连接，具体请求仍可能按规则直连。

<details>
<summary>在 Termux 中使用本地代理</summary>

开启「本地端口」后，在「设置 → 端口与终端」复制当前端口对应的命令。使用默认端口时，可在当前终端执行以下命令。

```sh
export http_proxy=http://127.0.0.1:7890
export https_proxy=http://127.0.0.1:7890
export all_proxy=socks5h://127.0.0.1:7890
```

这些变量只对读取它们的命令行工具生效。停止使用时运行 `unset http_proxy https_proxy all_proxy`。如需修改端口，请先断开连接。

</details>

## 日常使用

- 在「节点」里**搜索和收藏常用出口**，之后可以直接从概览页切换。分组测速最多同时测试 6 个节点，可随时取消。
- 在「订阅」里**切换配置**，手动刷新远程订阅或开启每日更新。通过 `clash://` 或 `clashmeta://` 链接导入时，先确认来源域名。
- 在首页查看最近 60 秒或 5 分钟的**实时流量**。点「统计详情」可查看近 24 小时、7 天和 30 天的趋势及应用排行。
- 将 myclash 添加到 Android **快捷设置**面板，或通过通知栏查看实时速率、切换路由模式和断开连接。
- 在「设置」里选择**浅色、深色或跟随系统**，也可以调整界面密度、字号和动态效果。

## 配置与隐私

- 远程订阅及其重定向地址须使用 HTTPS。单份配置上限为 **8 MiB**。本地文件通过系统选择器读取，无需授予整个存储空间的读写权限。
- 应用从[允许的 YAML 字段](core/src/main/golang/profile/sanitize.go)重建运行配置。订阅中的 `external-controller`、`listeners` 和 `tun` 等设置不会直接生效。本地混合端口只监听 `127.0.0.1`。
- 订阅配置在设备上加密保存，密钥由 Android Keystore 保护。配置库校验失败时进入只读保护，避免覆盖原有数据。
- 提交问题时，请附上设备型号、Android 版本、接入方式和复现步骤。分享日志或截图前，请移除订阅链接、令牌、节点地址和账号信息。

## 本地构建

在 macOS 或 Linux 上使用仓库自带的 Gradle Wrapper。构建过程中会自动编译 Go 内核与 JNI 桥接库。

| 工具 | 版本 |
| --- | --- |
| JDK / Go | JDK 21、Go 1.26 |
| Android SDK | Platform 35、Build Tools 35.0.1、Platform Tools |
| 原生工具链 | NDK `29.0.14206865`、CMake `3.22.1` |
| 测试与发布脚本 | Python 3.10+ |

将 `JAVA_HOME` 指向 JDK 21，通过 `ANDROID_HOME` 或项目根目录 `local.properties` 中的 `sdk.dir` 指定 Android SDK。在仓库根目录运行以下命令生成调试包。

```bash
./gradlew :app:assembleDebug
```

生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。连接已授权的测试设备后，运行 `adb devices` 确认目标设备，再安装调试包。

```bash
SERIAL=emulator-5554  # 替换为 adb devices 中的目标设备序列号
adb -s "$SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug 使用 Android 默认调试签名。要在 Android Studio 或 Gradle 中签名 Release，请将[签名模板](signing.properties.example)复制到项目外的 `~/.config/myclash-android/signing.properties` 并填写。未配置时，Gradle 仍生成未签名的 Release。分架构 APK、通用 APK 与 AAB 的构建和验签见[签名打包](docs/release.md#签名打包)。

## 开发与测试

界面运行在主进程。VPN、本地代理和 Mihomo 内核运行在 `:background` 进程，两者通过 AIDL 通信。前台按页面请求数据，息屏后暂停应用层定时采样，唤醒或断开时补算累计流量。

| 模块 | 职责 |
| --- | --- |
| [`:app`](app/) | Compose 界面、导航、订阅导入和快捷设置磁贴 |
| [`:service`](service/) | 连接状态机、VPN 与本地端口服务、网络监听和跨进程通信 |
| [`:core`](core/) | Mihomo 集成、JNI 桥接、配置解析与订阅存储 |
| [`:common`](common/) | 共享数据模型、流量统计和密钥管理 |

### 本地检查

```bash
./gradlew testDebugUnitTest :app:lintRelease
(cd core/src/main/golang && go test -race ./...)
scripts/test-dns-race.sh
python3 -m unittest discover -s scripts
```

### 连接生命周期回归测试

使用已解锁的空白模拟器，确保虚拟 Wi-Fi 和移动网络可用。以下命令会安装调试包、临时授权 VPN、切换网络并模拟息屏和唤醒。请勿在日常设备执行。

```bash
SERIAL=emulator-5554  # 替换为 adb devices 中的模拟器序列号
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest

python3 scripts/verify_device.py --serial "$SERIAL" --install --grant-test-vpn --lifecycle
```

脚本会检查连接、切网、撤权和资源释放。首次运行需要空白环境。若已安装调试包，确认没有个人订阅且处于断开状态后，再加上 `--reuse`。

### 千节点压力与长连接测试

在同一台测试模拟器上运行以下命令，使用 1,000 个本地测试节点和 200 条回环连接，完成首页滚动、息屏唤醒和 30 分钟保活测试。

```bash
python3 scripts/verify_device.py --serial "$SERIAL" --reuse --grant-test-vpn \
  --benchmark --seconds 30 --soak 1800
```

只测首页时，把 `--soak 1800` 换成 `--ui-only`。日志默认保存在 `app/build/verification/`。完整的真机复测步骤见[设备验证指南](docs/release.md#专用真机)。

<details>
<summary>单独测量 Go 内核的千节点导入与预览性能</summary>

每轮使用独立进程，避免全局内核状态和日志订阅影响后续测量。

```bash
(
  cd core/src/main/golang || exit 1
  for i in 1 2 3 4 5 6 7; do
    GOMAXPROCS=2 go test -run '^$' -bench '^BenchmarkCatalogImportAndPreview1000$' \
      -benchmem -benchtime=1x -count=1 ./engine || exit 1
  done
)
```

</details>

## 项目文档

- [运行时架构](docs/runtime.md) · 连接状态、页面订阅、网络切换与资源释放
- [设备验证与发布流程](docs/release.md) · 真机复测、签名配置、打包和验签
- [发布前验证报告](docs/release-verification.md) · 首页帧耗时、后台 CPU、切网结果与已知限制
- [千节点与长连接基线](docs/verification.md) · 大规模订阅、跨进程传输和内存测量
- [界面设计](docs/design.md) · [离线交互原型](docs/myclash.html) 使用示例数据，下载后可在浏览器中打开

## 致谢

代理内核由 [Mihomo](https://github.com/MetaCubeX/mihomo) 提供。Android 网络接入和双进程架构参考了 [ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)。
