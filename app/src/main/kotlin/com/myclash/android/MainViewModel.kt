package com.myclash.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.service.ServiceClient
import com.myclash.android.service.SnapshotFields
import com.myclash.android.ui.navigation.DeepLinkGuard
import com.myclash.android.ui.navigation.MainTab
import com.myclash.android.ui.navigation.NavControllerState
import com.myclash.android.ui.navigation.PendingDeepLinkImport
import com.myclash.android.ui.navigation.SettingsSubPage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val serviceClient = ServiceClient(application)

    val snapshot: StateFlow<UiSnapshot> = serviceClient.snapshot

    private val _navState = MutableStateFlow(NavControllerState())
    val navState: StateFlow<NavControllerState> = _navState.asStateFlow()

    private val _pendingDeepLink = MutableStateFlow<PendingDeepLinkImport?>(null)
    val pendingDeepLink: StateFlow<PendingDeepLinkImport?> = _pendingDeepLink.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private var picker = false

    init {
        updateSubscription()
        serviceClient.connect()
    }

    fun setVisible(visible: Boolean) = serviceClient.setObserving(visible)

    fun dispatch(action: UserAction) {
        viewModelScope.launch {
            val result = serviceClient.dispatch(action)
            result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { err ->
                _toastEvents.tryEmit(err)
            }
        }
    }

    fun showNodePicker(visible: Boolean) {
        picker = visible
        updateSubscription()
    }

    private fun updateSubscription() {
        val nav = _navState.value
        val page = when (nav.activeSubPage) {
            SettingsSubPage.ACTIVE_CONNECTIONS -> SnapshotFields.CONNECTIONS
            SettingsSubPage.RUNTIME_LOGS -> SnapshotFields.LOGS
            SettingsSubPage.TRAFFIC_ANALYTICS -> SnapshotFields.TRAFFIC
            SettingsSubPage.PER_APP_PROXY -> SnapshotFields.APPS
            SettingsSubPage.CORE_DIAGNOSTICS -> SnapshotFields.DIAGNOSTICS
            null -> when (nav.currentTab) {
                MainTab.DASHBOARD -> SnapshotFields.HOME
                MainTab.PROXIES -> SnapshotFields.NODES
                else -> SnapshotFields.BASIC
            }
            else -> SnapshotFields.BASIC
        }
        serviceClient.setFields(if (picker) page or SnapshotFields.PICKER else page)
    }

    fun selectTab(tab: MainTab) {
        _navState.update { it.selectTab(tab) }
        updateSubscription()
    }

    fun openSubPage(page: SettingsSubPage) {
        _navState.update { it.openSubPage(page) }
        updateSubscription()
    }

    fun popSubPage() {
        _navState.update { it.popSubPage() }
        updateSubscription()
    }

    fun handleIncomingDeepLink(rawUri: String?) {
        if (rawUri.isNullOrBlank()) return
        val parsed = DeepLinkGuard.parseInstallConfigUri(rawUri)
        if (parsed != null) {
            _pendingDeepLink.value = parsed
        } else {
            _toastEvents.tryEmit("已拦截不安全的订阅深链接（仅支持无明文凭据的 HTTPS 链接）")
        }
    }

    fun stagePendingDeepLink(pending: PendingDeepLinkImport) {
        _pendingDeepLink.value = pending
    }

    fun confirmPendingDeepLink(customName: String) {
        val pending = _pendingDeepLink.value ?: return
        _pendingDeepLink.value = null
        dispatch(UserAction.ImportRemoteProfile(name = customName, url = pending.httpsUrl))
        _toastEvents.tryEmit("正在校验并导入订阅：${customName.ifBlank { pending.suggestedName }}")
    }

    fun dismissPendingDeepLink() {
        _pendingDeepLink.value = null
    }

    fun showToast(message: String) {
        if (message.isNotBlank()) {
            _toastEvents.tryEmit(message)
        }
    }

    override fun onCleared() {
        serviceClient.disconnect()
        super.onCleared()
    }
}
