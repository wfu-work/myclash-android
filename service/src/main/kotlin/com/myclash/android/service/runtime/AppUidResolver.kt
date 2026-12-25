package com.myclash.android.service.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import com.myclash.android.common.model.InstalledAppInfo
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

interface UidAppLookup {
    fun resolveUid(uid: Int): Pair<String, String>?
    fun listInstalledApps(includeSystem: Boolean): List<InstalledAppInfo>
}

class AppUidResolver(private val context: Context) : UidAppLookup {
    private val pm: PackageManager = context.packageManager
    private val cm: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)
    private val uidCache = ConcurrentHashMap<Int, Pair<String, String>>()

    private val pkgReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            uidCache.clear()
        }
    }

    private var registered = false

    fun start() {
        if (registered) return
        uidCache.clear()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(pkgReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(pkgReceiver, filter)
            }
        }.onSuccess { registered = true }
    }

    fun stop() {
        if (registered) runCatching { context.unregisterReceiver(pkgReceiver) }
        registered = false
        uidCache.clear()
    }

    override fun resolveUid(uid: Int): Pair<String, String>? {
        if (uid < 0) return null
        if (uid == 0 || uid == 1000) return "android" to "Android 系统"
        uidCache[uid]?.let { return it }

        val packages = runCatching { pm.getPackagesForUid(uid) }.getOrNull()
        val primaryPkg = packages?.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val label = runCatching {
            val appInfo = pm.getApplicationInfo(primaryPkg, 0)
            pm.getApplicationLabel(appInfo).toString().ifBlank { primaryPkg }
        }.getOrDefault(primaryPkg)

        val pair = primaryPkg to label
        uidCache[uid] = pair
        return pair
    }

    override fun listInstalledApps(includeSystem: Boolean): List<InstalledAppInfo> {
        val selfPkg = context.packageName
        val apps = runCatching { pm.getInstalledApplications(PackageManager.GET_META_DATA) }
            .getOrDefault(emptyList())

        return apps.asSequence()
            .filter { it.packageName != selfPkg }
            .map { info ->
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                val label = runCatching { pm.getApplicationLabel(info).toString() }
                    .getOrDefault(info.packageName)
                    .ifBlank { info.packageName }
                InstalledAppInfo(
                    packageName = info.packageName,
                    appLabel = label,
                    uid = info.uid,
                    isSystemApp = isSystem,
                )
            }
            .filter { includeSystem || !it.isSystemApp }
            .sortedBy { it.appLabel.lowercase() }
            .toList()
    }

    fun queryConnectionOwnerUid(protocol: Int, source: String, target: String): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        val manager = cm ?: return -1
        val srcAddr = parseInetSocketAddress(source) ?: return -1
        val dstAddr = parseInetSocketAddress(target) ?: return -1
        return runCatching {
            manager.getConnectionOwnerUid(protocol, srcAddr, dstAddr)
        }.getOrDefault(-1)
    }

    private fun parseInetSocketAddress(ipPort: String): InetSocketAddress? {
        val trimmed = ipPort.trim()
        if (trimmed.isEmpty()) return null
        val colonIdx = trimmed.lastIndexOf(':')
        if (colonIdx <= 0 || colonIdx == trimmed.lastIndex) return null
        val rawHost = trimmed.substring(0, colonIdx).removePrefix("[").removeSuffix("]")
        val port = trimmed.substring(colonIdx + 1).toIntOrNull() ?: return null
        return runCatching { InetSocketAddress(rawHost, port) }.getOrNull()
    }
}
