# myclash-android Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans and superpowers:test-driven-development to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the complete native Android mobile client `myclash-android` (`:common`, `:core`, `:service`, `:app`) implementing the Meso flat UI mockup (`docs/myclash.html`) and dual-process CGO/JNI Mihomo `v1.19.36` architecture (`docs/design.md`).

**Architecture:** Four Gradle modules (`:common` shared `@Serializable` snapshots, bit-packed traffic encoding, time-bucket traffic analytics store, and AES-256-GCM Keystore crypto; `:core` Go `myclashcore` positive-list YAML sanitizer, vault store, Mihomo `v1.19.36` + `sing_tun` engine compiled as `c-archive` and linked via CMake JNI into 16KB-aligned `libmyclash_bridge.so`; `:service` isolated `:background` process hosting `TunService`, `ProxyOnlyService`, `RemoteService` AIDL Binder IPC, UID app attribution, and screen-off `SuspendModule`; `:app` Jetpack Compose Meso UI with `0.5dp` hairline borders, flat controls, Canvas dot-matrix world map, dual line/bar traffic analytics charts, 4-tab navigation, and 11 grouped settings detail subpages).

**Tech Stack:** Kotlin 2.1.21, AGP 8.10.1, Gradle 8.13, Jetpack Compose (BOM 2025.05.00), Coroutines 1.10.2, kotlinx.serialization 1.8.1, Android AIDL, CMake 3.22.1, NDK 29.0.14206865, Go 1.26 (`github.com/metacubex/mihomo v1.19.36`).

**Spec:** `docs/design.md` and `docs/myclash.html`

## Global Constraints

- `minSdk = 26` (Android 8.0), `targetSdk = 35` (Android 15), `compileSdk = 35`, Java/Kotlin target `21`.
- Never embed built-in proxy nodes, commercial subscriptions, or fake connected/speed states in production runtime.
- Subscription YAML sanitization must rebuild from the 10-field positive whitelist (`proxies`, `proxy-groups`, `rules`, `sub-rules`, `proxy-providers`, `rule-providers`, `hosts`, `ipv6`, `dns`, `sniffer`), forcing `allow-lan: false`, `bind-address: 127.0.0.1`, stripping `external-controller` / `tun` / `listeners`, and restricting remote providers to `https://`.
- All UI borders use `0.5.dp` low-alpha hairlines and pure flat controls (zero elevation drop-shadows on cards/buttons).
- Native shared library `libmyclash_bridge.so` must pass `-Wl,-z,max-page-size=16384` for Android 15+ 16KB page compatibility and build with Go `-overlay` disabling `pidfd` on Android without mutating system `GOROOT`.

## Review Focus

- Malicious or malformed remote subscription inputs (`http://` cleartext URL, embedded `user:pass@` URL credentials, `external-controller: 0.0.0.0:9090` injection, path-traversal `../` provider paths, or empty `proxies`) must be rejected or stripped cleanly before Mihomo loads them.
- Tampered or corrupted `profiles.bin` ciphertext must fail decryption cleanly, lock further overwrites to preserve data, and surface an explicit error notice in `UiSnapshot`.
- Traffic bit-packing (`Long` packing upload + download across B/KB/MB/GB scales) must handle zero, sub-KB, multi-MB/s, and multi-GB values without signed integer overflow or negative rates.
- VPN LAN-bypass CIDR route calculation must exclude private RFC1918 subnets (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) while explicitly retaining `172.19.0.2/32` so virtual DNS hijacking continues working.
- Self-package (`com.myclash.android`) must always be excluded from VPN capture in default/blacklist modes and `VpnService.protect(fd)` failure must block outbound dial to prevent routing loops.

---

### Task 1: Multi-Module Scaffolding & `:common` Models, Bit-Packer, Traffic Analytics Store & Crypto

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `.gitignore`
- Create: `common/build.gradle.kts`
- Create: `common/src/main/kotlin/com/myclash/android/common/model/Models.kt`
- Create: `common/src/main/kotlin/com/myclash/android/common/traffic/TrafficBitPacker.kt`
- Create: `common/src/main/kotlin/com/myclash/android/common/traffic/TrafficAnalyticsStore.kt`
- Create: `common/src/main/kotlin/com/myclash/android/common/crypto/VaultCrypto.kt`
- Test: `common/src/test/kotlin/com/myclash/android/common/TrafficAndCryptoTest.kt`

**Interfaces:**
- Produces: `UiSnapshot`, `UserAction`, `SettingsModel`, `ProxyScope`, `RoutingMode`, `ThemeMode`, `AccessControlMode`, `TrafficPeriod`, `TrafficBitPacker.pack(up, down): Long` / `unpack(packed): Pair<Long, Long>`, `TrafficAnalyticsStore`, `VaultCrypto`.

- [ ] **Step 1: Write failing unit tests in `TrafficAndCryptoTest.kt`** covering `TrafficBitPacker` (0 B, 512 B, 8.46 MB/s, 12.5 GB round-trip without sign overflow), `TrafficAnalyticsStore` (recording timestamped samples & per-app deltas across 60s/24h/7d/30d buckets), and `VaultCrypto` (AES-256-GCM seal/open + tamper failure).
- [ ] **Step 2: Run `./gradlew :common:testDebugUnitTest` and watch it fail.**
- [ ] **Step 3: Implement `:common` models, `TrafficBitPacker`, `TrafficAnalyticsStore`, and `VaultCrypto`.**
- [ ] **Step 4: Run `./gradlew :common:testDebugUnitTest` and confirm PASS.**
- [ ] **Step 5: Commit Task 1.**

### Task 2: Go Core Glue (`myclashcore`), Whitelist YAML Sanitizer, Encrypted Vault & Mihomo `v1.19.36` Engine

**Files:**
- Create: `core/src/main/golang/go.mod`
- Create: `core/src/main/golang/profile/sanitize.go`
- Test: `core/src/main/golang/profile/sanitize_test.go`
- Create: `core/src/main/golang/vault/store.go`
- Test: `core/src/main/golang/vault/store_test.go`
- Create: `core/src/main/golang/engine/callbacks.go`, `core/src/main/golang/engine/manager.go`
- Create: `core/src/main/golang/cmd/libmyclash/main.go`

**Interfaces:**
- Produces: Go packages `myclashcore/profile`, `myclashcore/vault`, `myclashcore/engine`, and C-archive entrypoints (`mcInit`, `mcDispatchJson`, `mcGetSnapshotJson`, `mcQueryTrafficPacked`, `mcFreeString`).

- [ ] **Step 1: Write failing Go tests (`sanitize_test.go`, `vault_test.go`)** for HTTP/credential URL rejection, `external-controller`/`tun`/`tproxy` stripping, non-HTTPS provider rejection, `Subscription-Userinfo` parsing, and AES-GCM tamper lock.
- [ ] **Step 2: Run `go test -race ./...` in `core/src/main/golang` and watch it fail.**
- [ ] **Step 3: Implement `profile/sanitize.go`, `vault/store.go`, `engine/*` (Mihomo `v1.19.36` + `sing_tun` + `DefaultSocketHook` + `DefaultPackageNameResolver` + 6-way `generate_204` delay tester), and `cmd/libmyclash/main.go`.**
- [ ] **Step 4: Run `go test -race ./...` in `core/src/main/golang` and confirm PASS.**
- [ ] **Step 5: Commit Task 2.**

### Task 3: Android Go `-overlay` Cross-Build, CMake JNI (`libmyclash_bridge.so`), Geo Assets & `:core` Kotlin Gateway

**Files:**
- Create: `patches/pidfd_linux_android_disabled.go`, `scripts/build-go-android.sh`
- Create: `core/build.gradle.kts`, `core/consumer-rules.pro`
- Create: `core/src/main/cpp/CMakeLists.txt`, `core/src/main/cpp/bridge.c`
- Create: `core/src/main/kotlin/com/myclash/android/core/CoreGateway.kt`, `NativeBridge.kt`, `JniCoreGateway.kt`
- Test: `core/src/test/kotlin/com/myclash/android/core/CoreContractTest.kt`

**Interfaces:**
- Consumes: `:common` models & `TrafficBitPacker`, `libmyclash.a` / `libmyclash.h`.
- Produces: `CoreGateway` interface, `JniCoreGateway`, `TunPlatformCallbacks`, bundled Geo assets (`geoip.metadb`, `geosite.dat`, `ASN.mmdb`), and 16KB-aligned `libmyclash_bridge.so`.

- [ ] **Step 1: Write failing `CoreContractTest.kt`** testing action JSON serialization, snapshot decoding, and fake gateway contract.
- [ ] **Step 2: Run `./gradlew :core:testDebugUnitTest` and watch it fail.**
- [ ] **Step 3: Implement `scripts/build-go-android.sh`, `bridge.c`, `CMakeLists.txt`, `CoreGateway.kt`, `NativeBridge.kt`, `JniCoreGateway.kt`, and stage Geo assets.**
- [ ] **Step 4: Run `./gradlew :core:testDebugUnitTest :core:assembleDebug` to verify Go -> `libmyclash.a` -> CMake -> `libmyclash_bridge.so` compiles and links cleanly.**
- [ ] **Step 5: Commit Task 3.**

### Task 4: `:service` Background Process (`:background`), AIDL IPC, `VpnRoutePlanner`, `TunService` & Runtime Modules

**Files:**
- Create: `service/build.gradle.kts`, `service/src/main/AndroidManifest.xml`
- Create: `service/src/main/aidl/com/myclash/android/service/ipc/ISnapshotObserver.aidl`, `IMyClashService.aidl`
- Create: `service/src/main/kotlin/com/myclash/android/service/vpn/VpnRoutePlanner.kt`
- Create: `service/src/main/kotlin/com/myclash/android/service/runtime/ClashRuntimeController.kt`, `AppUidResolver.kt`, `NetworkMonitor.kt`, `NotificationPresenter.kt`
- Create: `service/src/main/kotlin/com/myclash/android/service/TunService.kt`, `ProxyOnlyService.kt`, `RemoteService.kt`, `ServiceClient.kt`
- Test: `service/src/test/kotlin/com/myclash/android/service/VpnRouteAndControllerTest.kt`

**Interfaces:**
- Consumes: `:common` models/stores, `:core` `CoreGateway`.
- Produces: `ServiceClient` (coroutine `StateFlow<UiSnapshot>` + `dispatch(UserAction)` over Binder IPC), `TunService`, `ProxyOnlyService`, `RemoteService`.

- [ ] **Step 1: Write failing `VpnRouteAndControllerTest.kt`** verifying RFC1918 bypass CIDR splitting + `172.19.0.2/32` virtual DNS retention, self-package exclusion in per-app access control, and `ClashRuntimeController` serialized action transitions + screen-off suspend behavior.
- [ ] **Step 2: Run `./gradlew :service:testDebugUnitTest` and watch it fail.**
- [ ] **Step 3: Implement AIDL interfaces, `VpnRoutePlanner`, `ClashRuntimeController`, `AppUidResolver`, `NetworkMonitor`, `NotificationPresenter`, `TunService`, `ProxyOnlyService`, `RemoteService`, and `ServiceClient`.**
- [ ] **Step 4: Run `./gradlew :service:testDebugUnitTest :service:assembleDebug` and confirm PASS.**
- [ ] **Step 5: Commit Task 4.**

### Task 5: `:app` Meso Flat Design System, Dot-Matrix World Atlas Canvas & Dual Line/Bar Traffic Analytics Charts

**Files:**
- Create: `app/build.gradle.kts`, `app/proguard-rules.pro`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/...`
- Create: `app/src/main/kotlin/com/myclash/android/ui/theme/MesoTheme.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/components/MesoFlatComponents.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/components/WorldAtlasCanvas.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/components/TrafficCharts.kt`
- Test: `app/src/test/kotlin/com/myclash/android/ui/ChartAndAtlasMathTest.kt`

**Interfaces:**
- Consumes: `:common` models.
- Produces: `MesoTheme` (`0.5.dp` hairline tokens, Light/Dark palettes, Comfortable/Compact `MesoDensity`, `12..18 sp` font scaling), flat controls, `WorldAtlasCanvas`, `MiniLiveTrafficChart`, `DetailTrafficAnalyticsChart` (Line + Bar modes with touch scrubbing).

- [ ] **Step 1: Write failing `ChartAndAtlasMathTest.kt`** testing equirectangular node-city projection, Bezier flight midpoint/tangent angle, and chart bucket index scrubbing math.
- [ ] **Step 2: Run `./gradlew :app:testDebugUnitTest` and watch it fail.**
- [ ] **Step 3: Implement `MesoTheme.kt`, `MesoFlatComponents.kt`, `WorldAtlasCanvas.kt`, and `TrafficCharts.kt`.**
- [ ] **Step 4: Run `./gradlew :app:testDebugUnitTest` and confirm PASS.**
- [ ] **Step 5: Commit Task 5.**

### Task 6: `:app` 4-Tab Workspace, Grouped Settings + 11 Detail Subpages, Quick Settings Tile & End-to-End Build Verification

**Files:**
- Create: `app/src/main/kotlin/com/myclash/android/MainViewModel.kt`, `MainActivity.kt`, `MyClashApplication.kt`
- Create: `app/src/main/kotlin/com/myclash/android/tile/MyClashTileService.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/navigation/NavState.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/screens/DashboardScreen.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/screens/ProxiesScreen.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/screens/ProfilesScreen.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/screens/SettingsMenuScreen.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/screens/TrafficAnalyticsScreen.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/screens/MonitoringScreens.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/screens/SettingsDetailScreens.kt`
- Create: `app/src/main/kotlin/com/myclash/android/ui/sheets/ModalSheets.kt`
- Test: `app/src/test/kotlin/com/myclash/android/NavigationAndDeepLinkTest.kt`

**Interfaces:**
- Consumes: `:service` `ServiceClient`, `:app` Meso components/charts.
- Produces: Complete installable `myclash-android` APK (`app-debug.apk`).

- [ ] **Step 1: Write failing `NavigationAndDeepLinkTest.kt`** verifying grouped settings menu keyword filtering, subpage back-stack restoration (returning to `概览` when entered from Dashboard shortcuts vs `设置` when entered from Settings menu), and `clash://install-config?url=...` deep-link HTTPS validation & confirmation gating.
- [ ] **Step 2: Run `./gradlew :app:testDebugUnitTest` and watch it fail.**
- [ ] **Step 3: Implement `NavState`, all 4 main screens, all 11 settings/analytics/monitoring subpages, modal bottom sheets, `MyClashTileService`, `MainViewModel`, and `MainActivity`.**
- [ ] **Step 4: Run full Go + Android test suites and full APK build (`go test -race ./...` && `./gradlew testDebugUnitTest assembleDebug`) and inspect resulting APK.**
- [ ] **Step 5: Commit Task 6 and run independent code review.**
