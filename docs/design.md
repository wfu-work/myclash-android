# myclash-android 功能方案与技术方案

## 01　核心定位与设计边界

`myclash-android` 是桌面端 `myclash` 的原生 Android 手机版客户端。项目以 **[MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)**（CMFA）经过大规模验证的 Android 双进程 VPN 架构与跨语言桥接方案为底层工程参考，同时完整继承桌面端 **[myclash](../myclash/docs/design.md)** 的 Meso 视觉风格、安全配置净化策略与克制可靠的产品体验。

首版服务于日常持有 1–3 份 Clash / Mihomo 订阅的手机用户，以 **「导入订阅 → 授权并开启连接 → 单手选点测速 → 确认流量与归属应用 → 断开或异常退出后干净释放网络」** 为核心验收主线。

### 目标、非目标与反目标

| 维度 | 明确边界 |
| :--- | :--- |
| **核心目标 (Goals)** | 1. 零第三方节点内置，安全导入 HTTPS 订阅、本地 YAML 文件与剪贴板/二维码订阅链接（导入前展示来源确认）。<br>2. 提供稳定的 Android `VpnService`（`sing_tun` 虚拟网卡）与免授权的「本地端口」两种代理范围，支持分应用代理与局域网绕过。<br>3. 在手机端忠实还原 myclash Meso 设计语言（点阵地图航线、平滑流量图、舒适/紧凑密度、深浅外观、字号缩放），并与快捷设置磁贴（QS Tile）、常驻速率通知无缝协同。<br>4. 具备严格的后台功耗与内存治理（息屏降频挂起、UI 与后台内核双进程隔离、系统内存吃紧时主动归还 Go 堆内存）。 |
| **首版非目标 (Non-Goals)** | 1. 不提供账号登录、商业套餐售卖、内置公共节点或云端订阅转换服务。<br>2. 首版不涉及 Root 专属透明代理（`iptables` / `nftables` / `tproxy`），统一基于标准 Android API 运行。<br>3. 首版不做跨设备云同步（WebDAV / iCloud）与复杂脚本覆写编辑器；不兼容裸 `ss://`、`vmess://` 单链接或 WireGuard 原生 `.conf`（仅接受标准 Clash / Mihomo YAML）。 |
| **反目标 (Anti-Goals)** | 1. **禁止虚假状态**：正式客户端绝不内置演示节点、模拟延迟或虚假的「已加密保护」文案；已连接仅代表本机虚拟网卡或混合端口就绪。<br>2. **禁止静默暴露控制面**：绝不允许远程订阅自行开启 `external-controller`、额外监听端口或任意外部路径读写。<br>3. **禁止后台常驻空跑**：未开启连接时不常驻前台服务、不占用后台轮询唤醒锁；断开后必须彻底释放 TUN 文件描述符与端口。 |

### 核心工程决策总览

| 决策项 | 选定方案 | 收益与代价 |
| :--- | :--- | :--- |
| **UI 技术栈** | Kotlin 2.1 + **Jetpack Compose** + Material 3 定制 Meso Token + 原生 `Canvas` 自绘 | 声明式单向快照渲染与桌面端 `MyGo` 架构同构；`Canvas` 可精准复刻点阵地图、飞行轨迹与双序列流量曲线，动态切换密度与字号零撕裂。需自行把控长列表重组粒度。 |
| **内核版本与集成** | 锁定 **[Mihomo v1.19.36](https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.36)**（与桌面端同版本），通过 **CGO (`libmyclash.so`) + C JNI (`libbridge.so`)** 嵌入独立服务进程 | 彻底规避 Android 10+ 数据目录 `noexec` / SELinux 执行限制，原生支持 `VpnService.protect(fd)` 同步防回环钩子与 `CompletableDeferred` 异步挂起回调。需维护 NDK + Go 交叉编译链。 |
| **进程模型** | **主进程（UI） + `:background` 进程（内核与 VPN 服务）** 双进程隔离，通过 **KAIDL (KSP)** + 多进程 Store 通信 | UI 划掉或被系统回收不影响 VPN 隧道；后台常驻无需承担 UI 渲染纹理内存。代价是跨进程状态需设计清晰的不可变快照序列化边界。 |
| **配置与存储安全** | 复用桌面端 `myclash/internal/client` 的**正向白名单 YAML 净化**逻辑 + **Android Keystore 硬件密钥保护的 AES-256-GCM `profiles.bin`** | 与桌面端安全标准完全对齐，订阅原文与凭据落盘加密，杜绝恶意订阅注入高危监听字段。密钥绑定设备硬件 Keystore，不支持明文导出。 |
| **系统兼容基线** | `minSdk = 26` (Android 8.0) ~ `targetSdk = 35` (Android 15)，构建期打入 Go 运行时 Android 兼容性补丁 | Android 8.0+ 原生具备通知渠道、自适应图标、前台服务规范与现代 Keystore 能力，覆盖 >99% 活跃设备，同时免去大量 Android 5–7 历史兼容包袱。 |

---

## 02　参考项目核对与技术路线评估

### 对 `ClashMetaForAndroid` (CMFA) 与桌面端 `myclash` 的借鉴与取舍

本项目在底层网络与系统集成上充分吸收 CMFA 的成熟机制，在产品模型、安全边界与视觉交互上对齐桌面端 `myclash`：

| 子系统 | CMFA 现有实现观察 | 桌面端 `myclash` 实现观察 | `myclash-android` 落地取舍 |
| :--- | :--- | :--- | :--- |
| **进程与生命周期** | `TunService`、`ClashService`、`RemoteService` 均运行于 `:background` 进程；`ClashRuntime` 使用协程 `Mutex` + `select` 管理模块 | 单一 `Service.loop()` 串行处理 `Action` 队列，通过 `atomic.Pointer[Snapshot]` 发布只读快照 | **融合两者**：保留 `:background` 独立进程与模块化 `ClashRuntime`（网络监听、息屏挂起、通知刷新），对 UI 进程暴露统一的只读 `UiSnapshot` 流。 |
| **跨语言 JNI 桥接** | `Bridge.kt` ↔ `main.c` ↔ `cfa/native`；通过 `CompletableDeferred` 直连 Go 异步任务；`down_scale_traffic` 位压缩 `jlong` 零分配查速率 | 桌面端关闭 CGO，通过子进程标准输入与本地 Bearer REST API 控制 Mihomo | **采用 CMFA 的 CGO + C JNI 桥接**（适应 Android `VpnService` `fd` 移交与 `protect` 同步回调），并保留位压缩 `jlong` 高频速率通道。 |
| **TUN 与防回环** | `VpnService.Builder` (`MTU=9000`, `172.19.0.1/30`, 虚拟 DNS `172.19.0.2`) → `detachFd()` → `sing_tun`；`DefaultSocketHook` 回调 `VpnService.protect(fd)` | macOS 默认系统代理，实验性 TUN 采用独立特权中继转发至本地 SOCKS5 | **采用 CMFA 的 `VpnService` + `sing_tun` (`mixed` 栈) 直连方案**，支持私有网段绕过 CIDR 路由拆分、热点路由兼容及可选 Android 10+ `setHttpProxy`。 |
| **进程/应用识别** | Android 10+ 调 `ConnectivityManager.getConnectionOwnerUid`；Android 9 及以下读 `/proc/net/*`，映射 `UID -> PackageName` | 桌面端连接表展示目标主机、协议、命中规则与代理链 | **引入 CMFA 的 UID 包名解析能力**，在手机端「活动连接」中额外展示发起请求的 Android 应用图标与名称，并支持系统级分应用代理。 |
| **配置校验与覆写** | 9 阶段 `process.go` 原地修改 `RawConfig`，开放 JSON Override 槽与 Age 密钥管理，使用 Room 存元数据 | **正向白名单重建配置**（仅提取 `proxies`、`proxy-groups`、`rules` 等安全字段），剔除外部控制与非 HTTPS 集合，`AES-GCM` 单文件原子替换 | **采用桌面端 `myclash` 的正向白名单净化 + `AES-256-GCM` 加密库**，从源头收紧安全面，无需引入重量级 Room 数据库与复杂 Override 编辑器。 |
| **UI 与设置架构** | 传统 Android View + XML DataBinding + `kapt` + 自研 `Design<R>` DSL（无 Compose，难以高效绘制动态矢量地图与自定义密度） | Go + `MyGo` GPU 声明式渲染，具备点阵地图航线、平滑流量图、舒适/紧凑密度与 11–18px 字号调节 | **全新采用 Jetpack Compose 编写 UI 层**，淘汰 `kapt` 与 XML DataBinding；无需 `:hideapi` 模块（Android 9+ 使用公开 `Application.getProcessName()`，API 26–27 读 `/proc/self/cmdline`）。 |
| **Go 运行时补丁** | 构建期对 `$GOROOT` 打入 `disable_pidfd_on_android.patch` 与 32 位 `remove_64bits_syscall_on_32bit_linux.patch` | 桌面端使用标准 Go 1.27.3 直接编译 | **采纳 CMFA 的两个 Android Go Runtime 补丁**，防止高版本 Go 在部分 Android 机型触发 seccomp `SIGSYS` 闪退。 |

### 内核集成三方案对比

| 评估维度 | 方案 A：双进程 + CGO/JNI 进程内链接 Mihomo（**选定**） | 方案 B：`jniLibs` 伪装可执行文件 + 子进程 `exec` + 本地 REST API | 方案 C：`gomobile bind` 自动生成 AAR 绑定 |
| :--- | :--- | :--- | :--- |
| **Android 10+ 合规性** | 标准 NDK 动态库加载（`System.loadLibrary`），100% 符合 Google Play 与 Android 10–15 W^X / SELinux 规范 | 依赖从只读 `nativeLibraryDir` 执行伪装成 `libmihomo.so` 的二进制，部分定制 ROM 对后台子进程管控严格 | 标准 AAR 动态库加载，合规性良好 |
| **VPN `protect(fd)` 与 UID 反查** | 同一 `:background` 进程内通过 C 函数指针直接同步回调 JVM，**微秒级开销、无句柄泄漏** | 每次出站新建连接均需通过 Unix Domain Socket (`SCM_RIGHTS`) 跨进程传 `fd` 请求宿主 `protect`，高并发下延迟高且易脆弱 | 支持回调接口，但跨语言对象代理包装较重 |
| **高频采样与协程集成** | 支持 `jlong` 位压缩零分配轮询与 `CompletableDeferred` 直连唤醒 | 走回环 HTTP JSON 轮询，序列化与 Socket 开销较高 | 反射式 JNI 包装在每秒连接表同步时产生较多临时对象 |
| **与桌面端 Go 逻辑复用** | 可直接在 `core/src/main/golang/myclashcore` 中复用桌面端 `profile.go` / `store.go` / `delay.go` 核心包 | 可复用更多 `cmd` 级代码，但需重写 Android 特有的 UDS `fd` 传递协议 | 受限于 `gomobile` 导出类型子集（不支持任意 Go struct/slice 直接导出） |

### UI 技术栈三方案对比

| 评估维度 | 方案 A：Kotlin + Jetpack Compose + 原生 Canvas（**选定**） | 方案 B：传统 Android View + XML DataBinding（CMFA 路线） | 方案 C：Flutter / WebView 混合方案 |
| :--- | :--- | :--- | :--- |
| **Meso 视觉还原度** | 极高。`Canvas` 可直接复用桌面端 `land.txt` 点阵坐标、二次贝塞尔航线与渐变面积流量图；`CompositionLocal` 一键驱动深浅色、舒适/紧凑密度与字号缩放 | 中低。自定义绘图、动画过渡和全站动态字号/密度切换需要大量命令式样板代码 | 高，但字体渲染、滚动物理阻尼与系统级边衬区（Edge-to-Edge）易有异质感 |
| **包体积与后台内存** | 仅含极薄的 Compose Runtime 库；退后台且 Activity 销毁后，`:background` 进程完全不加载任何 Compose 类，后台内存与纯原生一致 | 安装包略小 1–2 MB，但开发与维护成本显著偏高 | WebView 违背 `myclash` 原生原则且吃内存；Flutter 额外增加 ~15 MB 引擎体积 |

---

## 03　功能方案与移动端交互设计

完整交互原型见同目录 **[HTML 移动端效果图](myclash.html)**（内含浅色/深色、舒适/紧凑密度、字号缩放、首次打开空状态、正常连接态、分应用代理与 Android 下拉快捷磁贴/通知抽屉的完整交互体验）。

### 桌面端到手机端的信息架构映射

桌面端采用 `224pt 侧栏 + 6 个一级页面 + 全页替换设置`。手机端针对竖屏单手拇指操作区重构为 **「底部 4 栏主工作台（概览 / 节点 / 订阅 / 设置）+ 一级分组设置菜单推入二级内容子页 + 底部快捷抽屉（Bottom Sheet）」**：

```mermaid
flowchart LR
    subgraph MobileShell["手机端主工作台 (底部四栏 Scaffold)"]
        TopBar["顶栏: 品牌/页标题 + 快速查找(🔍) + 外观切换"]
        Tab1["1. 概览 (Dashboard)"]
        Tab2["2. 节点 (Proxies)"]
        Tab3["3. 订阅 (Profiles)"]
        Tab4["4. 设置 (分组设置菜单)"]
    end

    Sheets["模态 Bottom Sheet: 快速选点 / 全局搜索 / 导入订阅 / 连接元数据详情"]
    SubPages["独立二级页面: 流量统计详情(折线/柱状图) / 活动连接 / 运行日志 / 外观 / 排版 / 代理路由 / 分应用 / 端口终端 / 订阅更新 / 诊断 / 关于"]
    SystemUI["Android 系统级入口: 下拉快捷磁贴(QS Tile) / 实时速率常驻通知 / clash:// 深链接"]

    TopBar --> Sheets
    Tab1 --> Sheets
    Tab1 -->|"点击流量卡 / 连接与日志入口"| SubPages
    Tab3 --> Sheets
    Tab4 -->|"点击分组菜单项进入"| SubPages
    SystemUI --> MobileShell
```

### 视觉规范（细淡线条与扁平控件）
- **极细淡化线条（Hairline Borders）**：全站卡片外框、顶底栏分界与列表内部分隔线统一采用 **`0.5dp` 低透明度细线**（浅色 `rgba(25,38,64,0.06)`、深色 `rgba(255,255,255,0.06)`），依靠柔和的画布与卡片明度差区分层级，避免粗黑边框割裂画面。
- **全面扁平化按钮（Flat Controls）**：所有按钮（电源圆环键、主次操作按钮、分段控制器、筛选胶囊与开关）彻底去除拟物高光渐变、立体内阴影与浮雕外框；主操作采用纯平品牌蓝填充，次级操作采用无边框浅色填充底（`field` / `tint`），按压仅作轻量透明度与微缩放反馈。

### 核心页面与功能规格

#### 1. 连接概览（首页）
- **无订阅首次启动态**：顶部展示浅蓝渐变点阵世界地图与折纸飞机插画，提供扁平「导入订阅」主按钮（支持粘贴 HTTPS 链接、选取本地 YAML 文件、扫描二维码），下方直接展示「代理范围」说明卡片（默认选中 `VPN 模式`，也可在未连接前先选 `本地端口`），绝不在未导入时修改任何系统网络状态。
- **日常连接态（由上至下五组核心模块）**：
  1. **Hero 状态与节点头卡**：右侧铺设 Natural Earth 1:110m 离线点阵地图与连接目标城市的动态飞行弧线（直连或未连接时隐藏航线，开启「减少动态效果」时静止展示）；左侧为**纯平圆环电源主按钮**、连接状态指示点（`未连接` / `已连接` / `直连模式`）、`HH:MM:SS` 持续时长，以及当前选中节点扁平胶囊按钮（显示国旗、节点名、协议标签与信号延迟，点击拉起当前组快速选点半屏抽屉）。
  2. **路由与接入控制卡**：第一行提供扁平化 `规则 / 全局 / 直连` 三段式路由模式切换；第二行提供 `VPN 模式 / 本地端口` 接入范围切换及当前分应用策略摘要入口（如 `分应用 · 全部应用` 或 `绕过 4 个应用`，点击推入「分应用代理」二级页）。
  3. **实时流量卡片（点击跳转「流量统计详情」新页面）**：并排显示下载与上传实时速率（等宽大号数字，自动换算 `KB/s`、`MB/s`），下方为实时双序列平滑面积预览曲线（支持手指滑动查看瞬时采样浮窗）；**点击卡片头部或「流量详情 >」入口推入独立的「流量统计详情」二级页面**（支持按时间维度 `实时 60秒 / 近 24小时 / 近 7天 / 近 30天` 统计，一键切换 **折线图 / 柱状图**，并查看分应用流量占比排行）。
  4. **监控双快捷入口（`活动连接` & `运行日志` 并排双卡）**：直接在概览页中部提供两张并排扁平入口卡片——左侧 **`活动连接`**（实时显示活跃会话条数与状态，点击跳转到独立的「活动连接」页面）、右侧 **`运行日志`**（显示最近内核/代理事件数与最新状态，点击跳转到独立的「运行日志」页面），使日常巡检与故障排查一步直达。
  5. **常用节点（2×2 网格）与当前订阅配额卡**：展示当前策略组最近标星的 4 个常用节点（单手一点即切）；底部展示当前订阅名称、扁平流量进度条与到期日期。

#### 2. 代理节点
- **策略组切换栏**：顶部横向滚动胶囊展示配置中的策略组（默认定位首个 `select` 手动选择组；切换至 `url-test` / `fallback` 自动组时清晰标注「由内核自动选路」并展示当前命中节点）。
- **筛选、排序与并发测速**：提供 `全部 / 常用` 切换、实时关键字过滤（匹配节点名、地区或协议如 `VLESS`、`Hysteria 2`、`Trojan`）、`按延迟排序` 以及右上角 `分组测速` 主按钮。
- **测速约束**：严格复用桌面端有界并发策略（最多 **6 路并发**，访问 `https://www.gstatic.com/generate_204`，单节点超时 **5 秒**，支持中途取消；界面明确说明延迟仅代表测试端点连通响应，不等同于实际带宽）。
- **双档密度适配**：
  - **舒适密度（默认）**：双列卡片或舒展行高，完整显示国旗、节点名称、协议芯片、收藏星标与三格信号延迟条。
  - **紧凑密度**：缩小内边距与卡片高度，单屏可容纳约 1.4 倍节点条目，方便百节点大订阅快速扫视。

#### 3. 订阅管理
- **多方式安全导入（Bottom Sheet）**：
  - **HTTPS 远程订阅**：强制校验 `https://`、禁止 URL 内嵌明文账号密码、限制最大 4 次 HTTPS 重定向与 **8 MiB** 正文上限、超时 20 秒，自动解析响应头 `Subscription-Userinfo` 提取已用流量与到期时间。
  - **本地 YAML 文件**：调用 Android 系统 SAF 文件选择器（无需申请宽泛的存储读写权限）读取普通 `.yaml` / `.yml` 文件。
  - **二维码 / 深链接导入**：支持相机扫码或识别外部 `clash://install-config?url=...`、`clashmeta://install-config?url=...` 唤起，**必须先弹出域名来源与名称确认框，经用户点击确认后才发起下载与校验**，杜绝网页恶意自动导入。
- **校验与回滚保护**：每次新增或更新订阅均先经过正向白名单净化与 Mihomo 配置预检；正在连接时导入新订阅保留当前活跃会话不中断；更新失败时完整保留上一可用修订与已保存的节点选择/收藏记录。

#### 4. 设置（一级分组菜单 + 二级内容页面）
底部第 4 个 Tab 为 **`设置`**，采用清晰的**一级分组菜单列表 + 点击推入独立二级内容页面**两级导航结构：
- **一级分组菜单页**：
  - 顶部内置**即时设置搜索框**（输入「端口」「分应用」「密度」「字号」「连接」「日志」「GC」等词即时过滤菜单项，点击直达对应内容页）。
  - 菜单按 **偏好设置**、**网络与代理**、**监控与诊断**、**支持与关于** 四组圆角卡片排列，每行展示图标、菜单标题、当前生效状态右侧摘要（如 `浅色 · 舒适`、`VPN 模式 · 规则`、`6 个活跃`、`127.0.0.1:7890`）与右向箭头。
- **二级设置内容页**（点击任意菜单项推入，顶栏切换为 `← 返回` + 当前子页标题，隐藏底栏以释放完整可视空间）：

| 分组 | 菜单入口（右侧状态摘要） | 点击进入的二级设置内容页详情 |
| :--- | :--- | :--- |
| **偏好设置** | **通用与外观**（如 `浅色 · 舒适`） | 外观模式（跟随系统 / 浅色 / 深色微缩卡片预览）、界面密度（`舒适` / `紧凑` 实时生效）、流量图默认时间跨度（`60 秒` / `5 分钟`）、减少动态效果（暂停地图航线动画）。 |
| **偏好设置** | **字体与排版**（如 `14 sp`） | 基础字号步进调节（`12–18 sp`，默认 `14 sp`）与一键还原默认字号、数字等宽对齐说明及实时字阶排版预览卡片。 |
| **网络与代理** | **代理与路由**（如 `VPN 模式 · 规则`） | 代理范围单选详解卡（`VPN 模式` vs `本地端口`）、默认路由模式（`规则` / `全局` / `直连`）、**绕过局域网与私有网段**开关（默认开启）、**允许 IPv6 路由**开关、**附加系统 HTTP 代理**（Android 10+ `VpnService.Builder.setHttpProxy`）。 |
| **网络与代理** | **分应用代理**（如 `全部应用` / `绕过 N 个`） | 三种模式：`代理全部应用`（默认）、`绕过选中应用（黑名单）`、`仅代理选中应用（白名单）`。提供应用名/包名搜索框、「显示系统应用」筛选与已安装应用勾选列表；自身包名自动防环路豁免。 |
| **网络与代理** | **端口与终端**（如 `127.0.0.1:7890`） | 断开状态下修改本地混合端口（默认 `7890`，范围 `1024–65535`），一键复制回环地址或 Termux 终端 `export http_proxy=...` 环境变量命令。 |
| **网络与代理** | **订阅自动更新**（如 `手动更新` / `每天自动`） | `每天自动更新` 开关（仅在未连接或非计费 Wi-Fi 空闲条件下刷新超 24h 的远程订阅，失败退避 1 小时）、当前订阅上次刷新/到期时间及立即更新按钮。 |
| **监控与诊断** | **流量统计**（如 `今日 2.4 GB`） | **多时间维度 + 折线/柱状双图切换**（亦可从概览页实时流量卡点击直达）：支持切换 `实时 (60秒)`、`近 24 小时 (按小时)`、`近 7 天 (按日)`、`近 30 天 (按日)` 四个统计周期，支持一键切换 **折线图** 与 **柱状图**（均支持触摸游标查看单时段精确上下行数据），下方展示该周期下载/上传汇总、峰值速率以及**应用流量消耗排行**（基于本地环形时间桶聚合存储）。 |
| **监控与诊断** | **活动连接**（如 `6 个活跃` / `未连接`） | 亦可从概览页「活动连接」入口卡一步直达。结合 Android UID 归属增强：支持按协议（`全部 / TCP / UDP / 直连`）与关键词筛选，展示每个会话的 **发起应用图标与名称**、目标主机 `:端口`、命中规则与出口节点、上下行流量；点击单行可查看完整连接链路详情（包名、UID、规则与节点链），支持单条与全部断开。 |
| **监控与诊断** | **运行日志**（如 `N 条记录`） | 亦可从概览页「运行日志」入口卡一步直达。支持按事件分类（`全部 / 连接 / 代理 / 内核 / 订阅`）与关键字过滤，展示最近 100 条结构化事件，支持复制当前筛选日志与一键清空，仅驻留内存不落盘明文历史。 |
| **监控与诊断** | **内核与诊断**（如 `Mihomo v1.19.36`） | 查看 `:background` 进程、TUN 网卡与物理网络 DNS 状态，提供手动内存回收按钮（触发 Go GC）以及复制**脱敏诊断摘要**（自动剥离订阅 URL、token 与域名明细）。 |
| **支持与关于** | **关于 myclash**（如 `v0.1.0`） | 品牌标识、客户端版本号、内核版本与构建 ABI 架构、加密存储状态及第三方开源许可声明（GPL-3.0 / MIT Notice）。 |

#### 5. Android 系统级快捷入口
- **下拉快捷设置磁贴 (`MyClashTileService`)**：无需打开主界面，在系统下拉控制中心一键连接/断开；磁贴副标题实时显示「已连接 · 香港 01」或「未连接」（尚未导入订阅时点击直接跳转主界面导入引导）。
- **前台服务通知栏**：连接期间常驻低干扰通知，标题显示当前节点与路由模式，正文每秒更新实时上下行速率（`↓ 8.46 MB/s  ↑ 1.28 MB/s`），提供「切换模式」与「断开」快捷操作按钮；手机息屏后自动暂停每秒通知重绘以节省电量。

---

## 04　技术架构与工程落地设计

### 四模块工程结构

相比 CMFA 的 6 模块（含 XML `:design` 与 `:hideapi`），`myclash-android` 精简为职责清晰、编译高效的 **4 个 Gradle 模块**：

```text
myclash-android/
├── AGENTS.md                        # 移动端设计语境与交互准则
├── docs/
│   ├── design.md                    # 本技术与功能方案文档
│   └── myclash.html                 # 移动端交互原型效果图（离线零依赖）
├── settings.gradle.kts              # 包含 :app, :service, :core, :common
├── build.gradle.kts                 # AGP 8.8 + Kotlin 2.1 + Compose + KSP 统一配置
├── gradle/
│   └── libs.versions.toml           # 依赖版本目录
├── patches/                         # Go Runtime Android 兼容性补丁
│   ├── disable_pidfd_on_android.patch
│   └── remove_64bits_syscall_on_32bit_linux.patch
├── common/                          # 基础跨进程原语、加密工具、兼容封装与常量
│   └── src/main/kotlin/com/myclash/android/common/
├── core/                            # 跨语言内核桥接层 (Kotlin <-> C JNI <-> CGO Mihomo)
│   └── src/main/
│       ├── golang/myclashcore/      # Go 胶水层：配置白名单净化、AES-GCM 存储、Mihomo 驱动
│       ├── cpp/                     # CMake + libbridge.so (JNI 方法与 CompletableDeferred 回调)
│       └── kotlin/com/myclash/android/core/
├── service/                         # :background 独立后台进程 (VPN / 本地端口 / IPC / Tile 数据源)
│   └── src/main/kotlin/com/myclash/android/service/
│       ├── TunService.kt            # VpnService 实现与路由表/分应用构建
│       ├── ProxyOnlyService.kt      # 纯本地混合端口前台服务（免 VPN 授权）
│       ├── RemoteService.kt         # KAIDL Binder 服务端
│       └── runtime/                 # ClashRuntime 协程互斥与模块 (Tun / Network / Suspend / Notify)
└── app/                             # 主进程 UI 宿主 (Jetpack Compose Meso 界面 + TileService)
    └── src/main/kotlin/com/myclash/android/
        ├── MainActivity.kt          # 单 Activity + Compose 导航与 DeepLink 拦截确认
        ├── tile/MyClashTileService.kt
        └── ui/                      # Meso Theme Token、Canvas 点阵地图/流量图及各页面组件
```

### 双进程与跨语言运行时数据流

```mermaid
flowchart TD
    subgraph UIProcess["主进程 (com.myclash.android)"]
        Compose["Jetpack Compose Meso 视图 (概览 / 节点 / 订阅 / 分组设置与二级子页)"]
        VM["MainViewModel (收集只读 StateFlow<UiSnapshot>)"]
        Tile["MyClashTileService (系统快捷磁贴)"]
        Compose -->|"派发 UserAction"| VM
        VM -->|"单向渲染"| Compose
    end

    subgraph BgProcess["独立后台进程 (:background)"]
        Remote["RemoteService (KAIDL Binder IPC)"]
        Runtime["ClashRuntime (全局协程 Mutex + Module 事件循环)"]
        TunSvc["TunService (android.net.VpnService)"]
        LocalSvc["ProxyOnlyService (仅 127.0.0.1 混合端口)"]
        UidCache["AppUidResolver (ConnectivityManager + PackageManager 缓存)"]
        KeyVault["KeystoreHelper (Android Keystore AES 主密钥保护)"]

        Remote --> Runtime
        Runtime --> TunSvc
        Runtime --> LocalSvc
        TunSvc --> UidCache
        Runtime --> KeyVault
    end

    subgraph NativeLayer["Native 内核层 (:core)"]
        JNI["C JNI (libbridge.so: 全局引用管理 & 速率位压缩 jlong)"]
        GoGlue["Go 胶水层 (myclashcore: 白名单 YAML 净化 / AES-GCM 配置库 / 6 路并发测速)"]
        Mihomo["Mihomo v1.19.36 (hub + sing_tun mixed 栈)"]

        JNI <--> GoGlue
        GoGlue <--> Mihomo
    end

    VM <-->|"KAIDL RPC & 快照回调"| Remote
    Tile <-->|"轻量状态绑定"| Remote
    Runtime <--> JNI
    Mihomo -.->|"DefaultSocketHook: protect(fd)"| TunSvc
    Mihomo -.->|"DefaultPackageNameResolver: queryUid"| UidCache
```

### 关键底层机制设计

#### 1. 订阅净化与 Android Keystore 加密存储
- **正向白名单重建（杜绝配置投毒）**：Go 层 `myclashcore/profile` 直接继承桌面端 `myclash/internal/client/profile.go` 规则——解析订阅 YAML 后**从空白字典正向拷贝** `proxies`、`proxy-groups`、`rules`、`sub-rules`、`proxy-providers`、`rule-providers`、`hosts`、`ipv6`、`dns`、`sniffer` 十类安全字段；强制重写 `allow-lan: false`、`bind-address: 127.0.0.1`、`mixed-port`，彻底丢弃原配置中的 `external-controller`、`external-ui`、`listeners`、`tproxy-port`、`redir-port`、`tun` 与 `dns.listen`；所有 `http` 类型的 Provider 强制校验 `https://` 并将其本地缓存路径哈希映射至当前订阅隔离沙箱 `./cache/<sha256>`。
- **硬件级密钥保护**：首次启动时在 Android Keystore（TEE / StrongBox）内生成不可导出的 `AES/GCM/NoPadding` 硬件主密钥，用以加密随机生成的 32 字节配置库数据密钥（DEK）；Go 层使用该 DEK 通过 `cipher.NewGCMWithRandomNonce` 加密整个订阅与偏好结构，采用「写入同目录临时文件 → `fsync` → `os.Rename` 原子替换 `profiles.bin`」策略。一旦验签或解密失败，立即锁定写入并提示用户，防止损坏原有配置。

#### 2. Android VPN (`VpnService` + `sing_tun`) 与网络切换自愈
- **虚拟网卡参数**：
  - `MTU = 9000`（提升大包吞吐，降低用户态/内核态切换次数）
  - IPv4 地址：`172.19.0.1/30`，虚拟 DNS：`172.19.0.2`（可选开启 IPv6：`fdfe:dcba:9876::1/126`，虚拟 DNS `fdfe:dcba:9876::2`）
  - 路由策略：关闭「绕过局域网」时注入 `0.0.0.0/0`（及 `::/0`）；开启「绕过局域网」时注入剔除 RFC1918 / 链路本地地址后的公网 CIDR 集合，并**单独追加 `172.19.0.2/32`（及 IPv6 DNS `/128`）路由**，确保系统 DNS 查询始终被 `sing_tun` 的 `DNSHijack` 捕获。
  - Go 侧调用 `sing_tun.New` 时采用 `mixed` 协议栈（TCP 走 `system` 栈高吞吐、UDP 走 `gvisor` 稳健转发），固定 `AutoRoute: false`、`AutoDetectInterface: false`。
- **防回环与物理网络跟踪**：
  - `dialer.DefaultSocketHook` 挂接 `TunInterface.markSocket(fd)` → `VpnService.protect(fd)`；若 `protect(fd)` 返回 `false`，立即阻断该出站连接避免死循环。
  - `NetworkObserveModule` 通过 `ConnectivityManager.registerDefaultNetworkCallback`（排除 `TRANSPORT_VPN`）实时监听 Wi-Fi / 蜂窝网络切换，动态提取当前物理网络的 `LinkProperties.dnsServers` 通过 `notifyDnsChanged` 喂给 Mihomo 的 `system://` 上游，并在网络切换瞬间主动清理已失效的陈旧连接池。

#### 3. 进程识别（归属应用匹配）与分应用代理
- **系统级分应用过滤**：建立 VPN 时根据用户设置调用 `Builder.addAllowedApplication(pkg)`（白名单模式）或 `Builder.addDisallowedApplication(pkg)`（黑名单模式，且默认排除 `com.myclash.android` 自身作为兜底防环路）。
- **活动连接应用归属**：在 Android 10+ (`Build.VERSION.SDK_INT >= 29`) 上，Go 内核通过 JNI 回调 `ConnectivityManager.getConnectionOwnerUid(protocol, localAddr, remoteAddr)` 获取 UID；在 Android 8.0–9.0 上直接解析 `/proc/net/tcp[6]` 与 `/proc/net/udp[6]`。`:service` 进程维护 `UID -> (PackageName, AppLabel)` 内存缓存（监听 `ACTION_PACKAGE_ADDED / REMOVED` 增量刷新），使「活动连接」列表能直观展示每个连接来自哪个手机 App。

#### 4. 移动端功耗与内存治理（关键质量指标）
- **两级采样与息屏挂起 (`SuspendModule`)**：
  - **前台活跃态**（主界面可见）：每秒拉取位压缩速率 `jlong` 追加至 300 点环形历史队列（支持休眠跨度真实时间戳计算），每 1–2 秒按当前所在 Tab 按需拉取活动连接或策略组快照。
  - **后台亮屏态**（主界面不可见但手机亮屏）：停止拉取庞大活动连接 JSON，仅每秒调用零分配的 `nativeQueryTrafficNow(): Long` 更新通知栏网速文本。
  - **息屏休眠态**（收到 `Intent.ACTION_SCREEN_OFF`）：彻底暂停通知栏速率刷新定时器与后台轮询，调用 `Clash.suspendCore(true)` 冻结非必要定时任务，直至 `ACTION_SCREEN_ON` 恢复，实现息屏接近零额外唤醒耗电。
- **双进程内存回收**：主界面退出后系统可自由回收整个主进程（释放全部 Compose 渲染树、字体缓存与应用图标 Bitmap）；当 `:background` 进程收到 `onTrimMemory()` 或断开连接时，调用 Go `runtime.GC()` + `debug.FreeOSMemory()` 立即收缩 RSS。

#### 5. 构建工具链与本地可重复构建
- **编译环境**：JDK 21、Android SDK (`compileSdk 35`)、NDK `29.0.14206865`、CMake 3.22+、Go 1.26/1.27。
- **Go 源码补丁与构建脚本**：提供 `scripts/setup-go-android.sh` 自动下载并校验指定版本 Go 工具链与 `Mihomo v1.19.36` 源码摘要，应用 `patches/*.patch`（禁用 Android `pidfd` 与 32 位 `time64` 系统调用），编译各 ABI (`arm64-v8a`、`armeabi-v7a`、`x86_64`) 的 `libmyclash.so` 与 `goip/geosite` 最小必备规则资源。

---

## 05　分阶段实施路线与验收标准

项目按 **4 个可独立测试的里程碑（M1–M4）** 推进，每个阶段均具备明确的自动化测试或真机/模拟器验收门槛：

| 阶段 | 核心交付物 | 验收达标条件 |
| :--- | :--- | :--- |
| **M1 · 内核桥接与安全配置库** | `:common` + `:core` 模块；Go 交叉编译脚本与补丁；正向白名单 YAML 净化、AES-256-GCM 配置库读写、C JNI `CompletableDeferred` 与位压缩流量接口 | 1. Go 单元测试覆盖非法订阅拦截、配额头解析、Provider HTTPS 校验、AES-GCM 篡改检测（`go test -race ./...`）。<br>2. Android Instrumentation 测试加载 `libbridge.so` 成功完成配置校验、启动本地回环 HTTP/SOCKS 监听并通过本地回环代理收发测试请求。 |
| **M2 · `:background` 双进程服务与 VPN 数据平面** | `:service` 模块；KAIDL IPC 接口；`TunService` (`VpnService` + `sing_tun`)、`ProxyOnlyService`、`NetworkObserveModule`、`SuspendModule`、分应用代理与 UID 归属解析 | 1. 在 Android 模拟器/真机上分别验证「本地端口」与「VPN 模式」连接、Wi-Fi/蜂窝切换、私有网段绕过、分应用黑白名单生效。<br>2. 强杀主进程 UI 后 VPN 保持不断流；主动断开或服务销毁后虚拟网卡与 `7890` 端口立即释放无残留。 |
| **M3 · Jetpack Compose Meso 工作台与分组设置** | `:app` 模块；严格对照 [HTML 效果图](myclash.html) 实现 Meso 浅/深色主题、Canvas 点阵地图航线、可触摸流量曲线、舒适/紧凑密度、字号调节及四栏工作台（概览/节点/订阅/设置分组菜单 + 10 个二级设置内容页） | 1. Compose UI 测试核对空状态导入引导、节点搜索/收藏/并发测速取消、分组设置搜索与二级内容页返回栈、活动连接应用名过滤、密度与字号实时持久化。<br>2. 360dp 窄屏与折叠屏大屏下无文字截断或布局溢出。 |
| **M4 · 系统集成、省电调优与发布验收** | `MyClashTileService` 快捷磁贴、`clash://` 深链接来源确认弹窗、息屏省电调优、脱敏诊断导出、APK 分 ABI 打包与签名校验 | 1. 验证控制中心磁贴冷启动连接/断开、深链接防静默导入拦截。<br>2. 连续 30 分钟连接压测（1,000 节点配置 + 200 并发连接）无 JNI 引用泄漏，息屏后 CPU 唤醒归零，输出 Android 版 `verification.md` 实测报告。 |
