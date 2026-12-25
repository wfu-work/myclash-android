package com.myclash.android.service.vpn

import com.myclash.android.common.model.AccessControlMode

data class CidrRoute(
    val address: String,
    val prefixLength: Int,
) {
    private val baseU32: Long = VpnRoutePlanner.ipv4ToU32(address)
    private val maskU32: Long = if (prefixLength == 0) {
        0L
    } else {
        (0xFFFF_FFFFL shl (32 - prefixLength)) and 0xFFFF_FFFFL
    }

    fun containsIpv4(dottedIp: String): Boolean {
        val ip = VpnRoutePlanner.ipv4ToU32(dottedIp)
        return (ip and maskU32) == (baseU32 and maskU32)
    }
}

data class AppAccessPlan(
    val allowedPackages: Set<String>,
    val disallowedPackages: Set<String>,
)

object VpnRoutePlanner {
    const val TUN_IPV4_ADDRESS = "172.19.0.1"
    const val TUN_IPV4_PREFIX = 30
    const val TUN_VIRTUAL_DNS_IPV4 = "172.19.0.2"
    const val TUN_IPV6_ADDRESS = "fdfe:dcba:9876::1"
    const val TUN_IPV6_PREFIX = 126
    const val TUN_VIRTUAL_DNS_IPV6 = "fdfe:dcba:9876::2"
    const val DEFAULT_MTU = 9000
    const val NO_ALLOWED_APPS = "白名单中没有可用应用，请先勾选至少一个已安装的应用"

    private val EXCLUDED_LAN_BLOCKS: List<Pair<Long, Long>> by lazy {
        listOf(
            cidrRange("0.0.0.0", 8),
            cidrRange("10.0.0.0", 8),
            cidrRange("127.0.0.0", 8),
            cidrRange("169.254.0.0", 16),
            cidrRange("172.16.0.0", 12),
            cidrRange("192.168.0.0", 16),
            cidrRange("224.0.0.0", 3),
        ).sortedBy { it.first }
    }

    fun planIpv4Routes(
        bypassLan: Boolean,
        virtualDnsIp: String = TUN_VIRTUAL_DNS_IPV4,
    ): List<CidrRoute> {
        if (!bypassLan) {
            return listOf(CidrRoute("0.0.0.0", 0))
        }
        var intervals = listOf(0L to 0xFFFF_FFFFL)
        for ((exStart, exEnd) in EXCLUDED_LAN_BLOCKS) {
            val next = ArrayList<Pair<Long, Long>>()
            for ((s, e) in intervals) {
                if (exEnd < s || exStart > e) {
                    next.add(s to e)
                } else {
                    if (exStart > s) next.add(s to (exStart - 1L))
                    if (exEnd < e) next.add((exEnd + 1L) to e)
                }
            }
            intervals = next
        }

        val routes = ArrayList<CidrRoute>()
        for ((s, e) in intervals) {
            intervalToCidrs(s, e, routes)
        }
        if (virtualDnsIp.isNotBlank()) {
            routes.add(CidrRoute(virtualDnsIp, 32))
        }
        return routes
    }

    fun planAppAccess(
        mode: AccessControlMode,
        selectedPackages: Set<String>,
        selfPackage: String,
    ): AppAccessPlan {
        val cleaned = selectedPackages.filter { it.isNotBlank() && it != selfPackage }.toSet()
        return when (mode) {
            AccessControlMode.ALL -> AppAccessPlan(
                allowedPackages = emptySet(),
                disallowedPackages = setOf(selfPackage),
            )
            AccessControlMode.BLACKLIST -> AppAccessPlan(
                allowedPackages = emptySet(),
                disallowedPackages = cleaned + selfPackage,
            )
            AccessControlMode.WHITELIST -> {
                require(cleaned.isNotEmpty()) { NO_ALLOWED_APPS }
                AppAccessPlan(allowedPackages = cleaned, disallowedPackages = emptySet())
            }
        }
    }

    fun resolveInstalledAccessPlan(
        plan: AppAccessPlan,
        installedChecker: (String) -> Boolean,
        selfPackage: String,
    ): AppAccessPlan {
        if (plan.allowedPackages.isEmpty()) {
            return plan.copy(disallowedPackages = plan.disallowedPackages + selfPackage)
        }
        val installedAllowed = plan.allowedPackages.filter { it != selfPackage && installedChecker(it) }.toSet()
        require(installedAllowed.isNotEmpty()) { NO_ALLOWED_APPS }
        return AppAccessPlan(allowedPackages = installedAllowed, disallowedPackages = emptySet())
    }

    // Package availability can change between validation and Builder.addAllowedApplication.
    fun applyAppAccess(
        plan: AppAccessPlan,
        addAllowed: (String) -> Boolean,
        addDisallowed: (String) -> Unit,
    ) {
        if (plan.allowedPackages.isNotEmpty()) {
            require(plan.allowedPackages.count(addAllowed) > 0) { NO_ALLOWED_APPS }
        } else {
            plan.disallowedPackages.forEach(addDisallowed)
        }
    }

    private fun intervalToCidrs(start: Long, end: Long, out: MutableList<CidrRoute>) {
        var cur = start
        while (cur <= end) {
            var maxBlockBits = if (cur == 0L) 32 else java.lang.Long.numberOfTrailingZeros(cur).coerceAtMost(32)
            while (maxBlockBits > 0) {
                val span = (1L shl maxBlockBits) - 1L
                if (cur + span <= end) break
                maxBlockBits--
            }
            val prefixLen = 32 - maxBlockBits
            out.add(CidrRoute(u32ToIpv4(cur), prefixLen))
            val step = 1L shl maxBlockBits
            cur += step
        }
    }

    private fun cidrRange(ip: String, prefixLen: Int): Pair<Long, Long> {
        val base = ipv4ToU32(ip)
        val hostBits = 32 - prefixLen
        val span = if (hostBits == 32) 0xFFFF_FFFFL else (1L shl hostBits) - 1L
        val mask = 0xFFFF_FFFFL xor span
        val start = base and mask
        return start to (start + span)
    }

    internal fun ipv4ToU32(dotted: String): Long {
        val parts = dotted.trim().split('.')
        require(parts.size == 4) { "Invalid IPv4: $dotted" }
        var acc = 0L
        for (p in parts) {
            val octet = p.toInt()
            require(octet in 0..255) { "Invalid IPv4 octet in $dotted" }
            acc = (acc shl 8) or octet.toLong()
        }
        return acc and 0xFFFF_FFFFL
    }

    internal fun u32ToIpv4(v: Long): String {
        val a = (v ushr 24) and 0xFFL
        val b = (v ushr 16) and 0xFFL
        val c = (v ushr 8) and 0xFFL
        val d = v and 0xFFL
        return "$a.$b.$c.$d"
    }
}
