# Android 发布与专项复测

本项目只在本地生成产物。演练包有独立包名和一次性密钥，不能用作正式更新。最近一次实际执行情况见[验证报告](release-verification.md)。

## 准备

使用 JDK 21、Python 3.10+、Go 1.26、Android SDK 35、build-tools 35.0.1、NDK 29.0.14206865、CMake 3.22.1 和 platform-tools。配置 local.properties 中的 sdk.dir 或 ANDROID_HOME。构建需要两个 ABI 的本地工具链，并会下载尚未缓存的依赖。

在 myclash-android 根目录执行。建议签名前用干净工作区，记录源码版本、合并状态、工具链版本和版本号，保留测试日志。

```bash
python3 -m unittest discover -s scripts
(cd core/src/main/golang && go test -race -count=3 ./...)
scripts/test-dns-race.sh
./gradlew --max-workers=2 testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
adb devices -l
```

## 模拟器

使用已解锁、无安全锁的专用空白 AVD，具备可连接的 AndroidWifi 和虚拟移动数据。首次使用下面的命令，后续重装已确认空白的 Debug 包加 `--reuse`。脚本拒绝覆盖非调试安装，不执行清数据。测试配置只把系统设置加入 VPN 白名单。请勿在测试期间用该设备处理其他事务。

```bash
SERIAL=emulator-5554
python3 scripts/verify_device.py --serial "$SERIAL" --install --grant-test-vpn --lifecycle
python3 scripts/verify_device.py --serial "$SERIAL" --reuse --grant-test-vpn --benchmark --seconds 20
```

完整回归包含十个用例，其中切网用例会切换无线网络。仅跑切网可将 `--lifecycle` 改为 `--network-switch`。在线阶段从混合端口通过 10.0.2.2 访问脚本临时监听于宿主机 127.0.0.1 的 HTTP 服务。断网时验证 DNS 被清空、TUN 与前台服务仍在、回环转发可用。恢复后要求新请求成功。该探针不经过 TUN，不验证公网 DNS 或原 TCP 跨网迁移。

## 专用真机

以下是待执行的真机流程。先在每个设备上登记机型、系统、芯片、内存、刷新率、温度、网络环境与系统省电策略。建议至少覆盖一个低内存设备、一个 90/120 Hz 设备以及两个不同厂商的后台管理策略。

1. 使用无个人资料的专用测试机，开启开发者选项和 USB 调试，授权电脑。基准测试会模拟息屏和唤醒，需要无安全锁的专用设备。确保 VPN 未被其他应用占用，未设置始终开启的 VPN。不要在有真实订阅或个人 VPN 授权的设备运行。
2. 用单卡、已开通移动数据且已保存可自动连接 Wi-Fi 的手机，关闭飞行模式。网络切换用 USB ADB。切换可能触发系统移动流量。避免连接其他 Wi-Fi、以太网和热点。将下方序列号换成 `adb devices -l` 中的值。
3. 在同一台设备同一设置下先跑基线，再跑候选版。首次加 `--install`，已有空白调试包重装加 `--install --reuse`。需要相同调试签名，基准 APK 与被测包须接口兼容。跳过、缺失任何阶段或断言失败均视为未通过。

```bash
SERIAL='替换成测试机序列号'
python3 scripts/verify_device.py --serial "$SERIAL" --dedicated-phone \
  --install --grant-test-vpn --network-switch
python3 scripts/verify_device.py --serial "$SERIAL" --dedicated-phone \
  --reuse --grant-test-vpn --benchmark --seconds 30 --soak 1800
```

只复测首页时可以在 `--benchmark` 后增加 `--ui-only`，去掉 `--soak`。该模式在完成静置、滑动、全部连接心跳与后台进程检查后清理现场，适合轮换基线和候选包。

脚本在 app/build/verification 下按 UTC 时间分目录，亦可用 `--output` 指定新目录。每次使用不同目录。脚本退出时尝试恢复原来的无线开关、VPN AppOp、息屏超时。不主动卸载测试包。若遇断电、ADB 断连、强制退出，重新连接后核对原始开关、网络可用性、VPN 权限、息屏超时、测试订阅和 TUN 状态。测试日志和设备元数据仅留本地。保留原始日志，按版本为 benchmark.log 副本命名后汇总。

```bash
python3 scripts/benchmark_csv.py before-*.log after-*.log > comparison.csv
```

### 真机专项判读

| 场景 | 操作和记录 | 通过依据 |
| --- | --- | --- |
| 首页 | 固定亮度、刷新率、温度及网络。预热后每版至少三轮，交替顺序。千节点、200 连接，同样的 600 ms 上下滑动 | 查看滚动帧数、P50、P95、卡顿帧占比及两进程 CPU。按设备帧预算判断，静止页面减少绘制本身不代表滚动更顺畅 |
| 空闲后台 | 仅基准可改用无线调试，在稳定 Wi-Fi 上拔掉充电线。保持相同电量区间和温度，单独运行 `--benchmark --seconds 900`，不同时切网。每段后台和静默息屏各 30 分钟 | 记录每段时长、CPU、PSS、后台快照数、系统电量计变化。对照空闲系统基线并重复。后台消息应为 0。优先用外接功耗仪复核 |
| 息屏保活 | `--soak 1800` 或更长，200 条回环连接每 15 秒双向心跳，每分钟检查资源 | PID、TUN、前台服务持续，唤醒后 ID 集合一致，累计流量增加，断开后 TCP/UDP 可重绑。记录 PSS、FD 的变化趋势 |
| 真机切网 | 重复单独运行 `--network-switch`，记录每阶段耗时和 DNS 数量，检查恢复后的默认网络 | 自动验证网络类型、物理 DNS 与系统一致、进程、网卡、服务和回环 HTTP。真机无 10.0.2.2 探针，另做下方端到端验证 |
| 真实上游与弱网 | 使用自有测试订阅和可观测 HTTPS 服务，把专用测试浏览器加入 VPN 白名单。切换 Wi-Fi、蜂窝、断网、恢复，加入需认证 Wi-Fi、IPv6、弱信号和路由器限速丢包。每步请求唯一 URL，检查服务端记录、出口和 DNS，保留断网到恢复首个成功请求的时间 | 断网无假成功，门户认证完成后可恢复，路由符合配置，无崩溃、ANR、意外直连或 TUN 残留。旧 TCP 是否重连按协议单独记录 |

`chargeDeltaUah` 是整个设备电量计的起止差。模拟器、采样端点充电中或计数器不可用时为 `na`。中途接电、计数器异常或取整过粗的轮次作废。换算时用 μAh 差除以 1000 得到 mAh，再按实际时长归一化。CPU 占用和定时任务次数只能说明工作量。息屏有心跳窗口包含测试驱动开销，不能替代静默耗电。

## 签名打包

### 临时密钥演练

```bash
python3 scripts/release.py --rehearsal --version-code 1 --version-name 0.1.0
```

演练模式在临时目录生成 30 天有效期的 RSA 3072 PKCS12，退出时清理密钥。包名为 `com.xiaoxi.myclash.rehearsal`，每次演练证书不同，重复安装需使用空白设备或先移除旧的演练包。演练产物只供验证。

### 配置 Release 签名

Android Studio、Gradle 和 `scripts/release.py --production` 共用以下配置。已有发行版请沿用原签名证书。密钥库和包含密码的配置文件都放在项目外，关闭 shell 跟踪和 CI 密钥回显。

本机首次配置时，从仓库根目录运行以下命令，再用编辑器填写[模板](../signing.properties.example)中的五项。文件采用 UTF-8，每行 `名称=值`，第一个等号后的字符按原文读取。不要加引号、写 `export` 或引用 shell 变量。

```bash
mkdir -p "$HOME/.config/myclash-android"
config="$HOME/.config/myclash-android/signing.properties"
test -e "$config" || install -m 600 signing.properties.example "$config"
```

要切换配置文件，可用 `MYCLASH_SIGNING_FILE` 指定项目外的绝对路径。CI 可通过密钥管理器直接注入下表的五个同名环境变量。只要设置了其中任意一项，就只读取环境变量，缺项会报错，避免混用本机密钥。

| 变量 | 取值 |
| --- | --- |
| MYCLASH_STORE_FILE | 项目外 JKS 或 PKCS12 文件的绝对路径 |
| MYCLASH_KEY_ALIAS | 正式私钥别名 |
| MYCLASH_STORE_PASSWORD | 密钥库密码 |
| MYCLASH_KEY_PASSWORD | 对应私钥的密码 |
| MYCLASH_CERT_SHA256 | 独立核对过的签名证书 DER SHA-256，允许冒号分隔。上传密钥与商店分发密钥不同的情况下使用本次本地签名证书 |

用 `keytool -list -v -keystore /absolute/path/to/myclash-release.p12 -alias myclash` 查看指纹。替换路径和别名，按提示输入密码，再与可信的证书记录比对。PKCS12 的两个密码相同时，两项仍需填写。

### Android Studio 与 Gradle

配置后重新同步工程，选择 `release` 构建变体，或在仓库根目录运行以下命令。

```bash
./gradlew :app:checkReleaseSigning :app:signingReport
./gradlew :app:assembleRelease :app:bundleRelease
```

签名产物位于 `app/build/outputs/apk/release/app-release.apk` 和 `app/build/outputs/bundle/release/app-release.aab`。未配置时，Gradle 提示 Release 未签名，Debug 继续使用默认调试签名。已指定配置但缺项、证书指纹不符或使用调试、演练证书时，Release 构建会中止。

### 生成正式交付包

正式包的应用 ID 为 `com.xiaoxi.myclash`。Android 会将它与旧包名的版本分别安装。旧版的订阅、设置和 VPN 授权不会自动迁移。交付时使用发布脚本，确保所有产物都经过检查。

```bash
# 由发布系统提供大于上一版的版本号和目标版本名
python3 scripts/release.py --production --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"
```

正式模式缺少凭据时会在构建前中止。发布脚本通过 `-PmyclashExternalSigning=true` 让 Gradle 跳过本地签名配置，并从 Gradle 子进程环境中移除 `MYCLASH_*`。脚本在构建后单独签名，签名工具通过环境变量读取密码。

脚本执行单元测试、Release lint、R8 构建、APK 签名和验签、AAB 签名和严格验签，检查 APK 包名、版本、ABI、调试标记、ZIP 对齐以及两种包内原生库 ELF 加载段的 16 KiB 对齐。只把通过检查的结果放到新的 `app/build/distributions/模式/版本` 目录。APK 和 AAB 分别保存 mapping 文件。

进入脚本最后输出的目录执行 `shasum -a 256 -c SHA256SUMS`。将 release.json、两份 mapping、哈希清单和对应源码版本归档。mapping 仅内部保留。正式发布前再次核对渠道证书、版本递增、覆盖安装与数据保留、签名版 VPN 连接、真机验收、隐私与权限说明和商店检查结果。脚本不会上传或发布。


### 签名包启动检查

在 ARM64 空白模拟器上进入本次演练的已验证目录，确认演练包名未被占用。显式指定模拟器，按安装与启动结果确认包名和首屏。后台服务需在应用仍在前台时检查。

```bash
SERIAL=emulator-5554
adb -s "$SERIAL" install ./*-arm64-v8a.apk
adb -s "$SERIAL" shell am start -W -n com.xiaoxi.myclash.rehearsal/com.xiaoxi.myclash.MainActivity
adb -s "$SERIAL" shell pidof com.xiaoxi.myclash.rehearsal:background
adb -s "$SERIAL" shell uiautomator dump /data/local/tmp/myclash-rehearsal.xml
adb -s "$SERIAL" shell cat /data/local/tmp/myclash-rehearsal.xml | grep -o '导入第一份订阅'
adb -s "$SERIAL" shell rm /data/local/tmp/myclash-rehearsal.xml
```

确认启动结果为 Status: ok、后台 PID 存在且页面显示导入入口。该检查只覆盖启动与进程绑定，签名版的真实订阅和 VPN 数据面需要另行验证。
