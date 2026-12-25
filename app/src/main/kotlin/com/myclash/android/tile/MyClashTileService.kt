package com.myclash.android.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.myclash.android.MainActivity
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.service.ServiceClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MyClashTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var serviceClient: ServiceClient? = null
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val client = serviceClient ?: ServiceClient(applicationContext, summaryOnly = true).also { serviceClient = it }
        client.setObserving(true)
        client.connect()
        collectJob?.cancel()
        collectJob = tileScope.launch {
            client.snapshot.collectLatest { snap ->
                renderTile(snap)
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        serviceClient?.setObserving(false)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val client = serviceClient ?: ServiceClient(applicationContext, summaryOnly = true).also {
            serviceClient = it
            it.connect()
        }
        val snap = client.snapshot.value
        val needsVpnConsent = snap.connectionState == ConnectionState.DISCONNECTED &&
            snap.settings.proxyScope == ProxyScope.VPN &&
            ServiceClient.prepareVpnPermission(this) != null

        if (snap.profiles.isEmpty() || needsVpnConsent) {
            openMainActivity()
            return
        }

        tileScope.launch {
            client.dispatch(UserAction.ToggleConnection)
        }
    }

    override fun onDestroy() {
        collectJob?.cancel()
        serviceClient?.disconnect()
        serviceClient = null
        tileScope.cancel()
        super.onDestroy()
    }

    private fun renderTile(snapshot: UiSnapshot) {
        val tile = qsTile ?: return
        tile.label = "myclash"
        when (snapshot.connectionState) {
            ConnectionState.CONNECTED -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val node = snapshot.currentNode?.name ?: "已连接"
                    tile.subtitle = "$node · ${snapshot.settings.routingMode.displayLabel}"
                }
            }
            ConnectionState.CONNECTING, ConnectionState.DISCONNECTING -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "切换中…"
                }
            }
            ConnectionState.DISCONNECTED -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (snapshot.profiles.isEmpty()) "点按导入订阅" else "未连接"
                }
            }
        }
        tile.updateTile()
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            openLegacyTile(intent)
        }
    }

    // The PendingIntent overload only exists from API 34. Keep the Intent
    // overload confined to the API 26–33 branch above.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openLegacyTile(intent: Intent) {
        startActivityAndCollapse(intent)
    }
}
