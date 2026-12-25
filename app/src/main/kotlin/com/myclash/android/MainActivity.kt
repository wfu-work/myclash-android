package com.myclash.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.ThemeMode
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.service.ServiceClient
import com.myclash.android.service.runtime.IpcPayloadCodec
import com.myclash.android.ui.components.MesoBrandLogo
import com.myclash.android.ui.components.MesoHairlineDivider
import com.myclash.android.ui.components.MesoSearchGlyph
import com.myclash.android.ui.components.MesoTagChip
import com.myclash.android.ui.navigation.MainTab
import com.myclash.android.ui.navigation.NavControllerState
import com.myclash.android.ui.navigation.ProxyScopeSwitchGuard
import com.myclash.android.ui.navigation.SettingsSubPage
import com.myclash.android.ui.screens.DashboardScreen
import com.myclash.android.ui.screens.ProfilesScreen
import com.myclash.android.ui.screens.ProxiesScreen
import com.myclash.android.ui.screens.SettingsDetailDispatcher
import com.myclash.android.ui.screens.SettingsMenuScreen
import com.myclash.android.ui.sheets.DeepLinkConfirmDialog
import com.myclash.android.ui.sheets.ImportProfileSheet
import com.myclash.android.ui.sheets.QuickFindCommandSheet
import com.myclash.android.ui.sheets.QuickNodePickerSheet
import com.myclash.android.ui.theme.MesoTheme
import com.myclash.android.ui.theme.MyClashMesoTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var pendingVpnAction: UserAction = UserAction.Connect

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            viewModel.dispatch(pendingVpnAction)
        } else {
            viewModel.showToast("未授予 VPN 权限，也可切换为免授权的「本地端口」模式")
        }
        pendingVpnAction = UserAction.Connect
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* non-blocking optional permission for ongoing speed notification */ }

    private val openYamlDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importLocalYamlFromUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            intent?.dataString?.let { viewModel.handleIncomingDeepLink(it) }
        }

        setContent {
            val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
            val navState by viewModel.navState.collectAsStateWithLifecycle()
            val pendingDeepLink by viewModel.pendingDeepLink.collectAsStateWithLifecycle()

            LaunchedEffect(Unit) {
                viewModel.toastEvents.collect { msg ->
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }

            BackHandler(enabled = navState.activeSubPage != null) {
                viewModel.popSubPage()
            }

            MyClashMesoTheme(
                themeMode = snapshot.settings.themeMode,
                uiDensity = snapshot.settings.density,
                baseFontSp = snapshot.settings.baseFontSp,
            ) {
                MyClashAppShell(
                    snapshot = snapshot,
                    navState = navState,
                    onAction = ::handleActionWithVpnGuard,
                    onRequestConnectToggle = ::handleConnectToggleWithPermissions,
                    onSelectTab = viewModel::selectTab,
                    onPickerVisibility = viewModel::showNodePicker,
                    onOpenSubPage = viewModel::openSubPage,
                    onPopSubPage = viewModel::popSubPage,
                    onPickLocalYaml = {
                        openYamlDocumentLauncher.launch(arrayOf("*/*"))
                    },
                    onStageDeepLink = viewModel::stagePendingDeepLink,
                    onShowToast = viewModel::showToast,
                )

                pendingDeepLink?.let { pending ->
                    DeepLinkConfirmDialog(
                        pending = pending,
                        onConfirm = viewModel::confirmPendingDeepLink,
                        onDismiss = viewModel::dismissPendingDeepLink,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setVisible(true)
    }

    override fun onStop() {
        viewModel.setVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let { viewModel.handleIncomingDeepLink(it) }
    }

    private fun handleActionWithVpnGuard(action: UserAction) {
        if (action is UserAction.SetProxyScope) {
            val snap = viewModel.snapshot.value
            val prepareIntent = ServiceClient.prepareVpnPermission(this)
            val needsConsent = ProxyScopeSwitchGuard.requiresVpnConsent(
                targetScope = action.scope,
                currentlyConnected = snap.connectionState == ConnectionState.CONNECTED,
                hasVpnPermission = prepareIntent == null,
            )
            if (needsConsent && prepareIntent != null) {
                pendingVpnAction = action
                vpnPermissionLauncher.launch(prepareIntent)
                return
            }
        }
        viewModel.dispatch(action)
    }

    private fun handleConnectToggleWithPermissions() {
        val snap = viewModel.snapshot.value
        if (snap.connectionState == ConnectionState.CONNECTED || snap.connectionState == ConnectionState.CONNECTING) {
            viewModel.dispatch(UserAction.Disconnect)
            return
        }
        if (snap.profiles.isEmpty()) {
            viewModel.showToast("请先导入一份 Clash / Mihomo 订阅")
            return
        }
        requestNotificationPermissionIfNeeded()
        if (snap.settings.proxyScope == ProxyScope.VPN) {
            val prepareIntent = ServiceClient.prepareVpnPermission(this)
            if (prepareIntent != null) {
                pendingVpnAction = UserAction.Connect
                vpnPermissionLauncher.launch(prepareIntent)
                return
            }
        }
        viewModel.dispatch(UserAction.Connect)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun importLocalYamlFromUri(uri: Uri) {
        runCatching {
            val maxBytes = 8 * 1024 * 1024
            val fileName = queryDisplayName(uri)?.substringBeforeLast('.') ?: "本地配置"
            val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                IpcPayloadCodec.readBoundedBytes(stream, maxBytes)
            } ?: error("无法读取所选配置文件")
            viewModel.dispatch(
                UserAction.ImportLocalProfile(
                    name = fileName,
                    yamlContent = bytes.decodeToString(),
                )
            )
        }.onFailure { err ->
            viewModel.showToast(err.message ?: "读取本地 YAML 失败")
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}

@Composable
private fun MyClashAppShell(
    snapshot: UiSnapshot,
    navState: NavControllerState,
    onAction: (UserAction) -> Unit,
    onRequestConnectToggle: () -> Unit,
    onSelectTab: (MainTab) -> Unit,
    onPickerVisibility: (Boolean) -> Unit,
    onOpenSubPage: (SettingsSubPage) -> Unit,
    onPopSubPage: () -> Unit,
    onPickLocalYaml: () -> Unit,
    onStageDeepLink: (com.myclash.android.ui.navigation.PendingDeepLinkImport) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts

    var showQuickNodeSheet by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }
    var showQuickFindSheet by remember { mutableStateOf(false) }
    LaunchedEffect(showQuickNodeSheet, showQuickFindSheet) {
        onPickerVisibility(showQuickNodeSheet || showQuickFindSheet)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.sheet),
    ) {
        // Top App Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val subPage = navState.activeSubPage
                if (subPage != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = onPopSubPage)
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(text = "←", color = colors.ink, fontSize = fonts.h1, fontWeight = FontWeight.Medium)
                        Text(text = "返回", color = colors.sub, fontSize = fonts.control, fontWeight = FontWeight.Medium)
                    }
                    Text(
                        text = subPage.title,
                        color = colors.ink,
                        fontSize = fonts.h1,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    if (navState.currentTab == MainTab.DASHBOARD) {
                        MesoBrandLogo(size = 25.dp)
                        Text(
                            text = "myclash",
                            color = colors.ink,
                            fontSize = (fonts.baseSp + 4.5f).let { androidx.compose.ui.unit.TextUnit(it, androidx.compose.ui.unit.TextUnitType.Sp) },
                            fontWeight = FontWeight.Bold,
                        )
                    } else {
                        Text(
                            text = navState.currentTab.title,
                            color = colors.ink,
                            fontSize = fonts.h1,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (snapshot.connectionState == ConnectionState.CONNECTED && snapshot.settings.proxyScope == ProxyScope.VPN) {
                        MesoTagChip(text = "VPN", tintBg = colors.tint, tintFg = colors.blueInk)
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(role = Role.Button) { showQuickFindSheet = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        MesoSearchGlyph(tint = colors.sub, size = 18.dp)
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(role = Role.Button) {
                                val next = if (colors.isDark) ThemeMode.LIGHT else ThemeMode.DARK
                                onAction(UserAction.UpdateSettings(snapshot.settings.copy(themeMode = next)))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (colors.isDark) "☀" else "☾",
                            color = colors.sub,
                            fontSize = fonts.h2,
                        )
                    }
                }
            }
            MesoHairlineDivider()
        }

        // Security / Notice Banner
        val bannerText = snapshot.errorBanner.ifBlank { snapshot.noticeMessage }
        if (bannerText.isNotBlank()) {
            val isError = snapshot.errorBanner.isNotBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isError) colors.redBg else colors.amberBg)
                    .padding(horizontal = 15.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = bannerText,
                    color = if (isError) colors.red else colors.amber,
                    fontSize = fonts.small,
                    modifier = Modifier.weight(1f),
                )
                if (!snapshot.diagnostics.vaultLocked) {
                    Text(
                        text = "知道了",
                        color = if (isError) colors.red else colors.amber,
                        fontSize = fonts.small,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clickable { onAction(UserAction.ClearNotice) },
                    )
                }
            }
        }

        // Main Content Viewport
        Box(modifier = Modifier.weight(1f)) {
            val activeSub = navState.activeSubPage
            if (activeSub != null) {
                SettingsDetailDispatcher(
                    subPage = activeSub,
                    snapshot = snapshot,
                    onAction = onAction,
                    onRequestConnect = onRequestConnectToggle,
                    onOpenImportSheet = { showImportSheet = true },
                    onShowToast = onShowToast,
                )
            } else {
                when (navState.currentTab) {
                    MainTab.DASHBOARD -> DashboardScreen(
                        snapshot = snapshot,
                        onAction = onAction,
                        onRequestConnectToggle = onRequestConnectToggle,
                        onOpenSubPage = onOpenSubPage,
                        onSelectTab = onSelectTab,
                        onOpenQuickNodeSheet = { showQuickNodeSheet = true },
                        onOpenImportSheet = { showImportSheet = true },
                    )
                    MainTab.PROXIES -> ProxiesScreen(
                        snapshot = snapshot,
                        onAction = onAction,
                        onOpenImportSheet = { showImportSheet = true },
                    )
                    MainTab.PROFILES -> ProfilesScreen(
                        snapshot = snapshot,
                        onAction = onAction,
                        onOpenImportSheet = { showImportSheet = true },
                        onSelectTab = onSelectTab,
                    )
                    MainTab.SETTINGS -> SettingsMenuScreen(
                        snapshot = snapshot,
                        onOpenSubPage = onOpenSubPage,
                    )
                }
            }
        }

        // Bottom 4-Tab Navigation Bar (Hidden on Detail Subpages)
        if (navState.activeSubPage == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                MesoHairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (tab in MainTab.entries) {
                        val selected = navState.currentTab == tab
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Tab) { onSelectTab(tab) }
                                .padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .height(24.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) colors.tint else androidx.compose.ui.graphics.Color.Transparent)
                                    .padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .background(if (selected) colors.blueInk else colors.muted, CircleShape)
                                    )
                                    if (tab == MainTab.PROFILES && snapshot.profiles.isNotEmpty()) {
                                        Text(
                                            text = snapshot.profiles.size.toString(),
                                            color = if (selected) colors.blueInk else colors.muted,
                                            fontSize = fonts.micro,
                                            fontWeight = FontWeight.SemiBold,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = tab.title,
                                color = if (selected) colors.blueInk else colors.muted,
                                fontSize = fonts.micro,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQuickNodeSheet) {
        QuickNodePickerSheet(
            snapshot = snapshot,
            onSelectNode = { grp, node -> onAction(UserAction.SelectProxy(grp, node)) },
            onDismiss = { showQuickNodeSheet = false },
        )
    }

    if (showImportSheet) {
        ImportProfileSheet(
            onImportRemote = { name, url -> onAction(UserAction.ImportRemoteProfile(name, url)) },
            onPickLocalYamlFile = onPickLocalYaml,
            onStageDeepLink = onStageDeepLink,
            onShowToast = onShowToast,
            onDismiss = { showImportSheet = false },
        )
    }

    if (showQuickFindSheet) {
        QuickFindCommandSheet(
            snapshot = snapshot,
            onAction = onAction,
            onRequestConnectToggle = onRequestConnectToggle,
            onOpenSubPage = onOpenSubPage,
            onSelectTab = onSelectTab,
            onOpenImport = { showImportSheet = true },
            onDismiss = { showQuickFindSheet = false },
        )
    }
}
