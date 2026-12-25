package com.myclash.android.service.runtime

/** A network handle matters even when the old and new networks advertise identical DNS. */
internal data class PhysicalNetwork(
    val handle: Long? = null,
    val dns: List<String> = emptyList(),
    val unmeteredWifi: Boolean = false,
)

internal data class PhysicalLink(
    val handle: Long,
    val dns: List<String>? = null,
    val validated: Boolean = false,
    val captive: Boolean = false,
    val blocked: Boolean = false,
    val wifi: Boolean = false,
    val unmetered: Boolean = false,
)

internal fun selectPhysicalNetwork(
    links: Collection<PhysicalLink>,
    defaultHandle: Long?,
    previousHandle: Long?,
): PhysicalNetwork {
    // Avoid picking a captive portal or a late callback from a standby network.
    val preferred = links.asSequence().filter { it.dns != null && !it.blocked && !it.captive }
        .maxWithOrNull(compareBy<PhysicalLink>(
            { it.validated }, { it.handle == defaultHandle }, { !it.dns.isNullOrEmpty() },
            { it.handle == previousHandle }, { it.wifi }, { it.unmetered },
        )) ?: return PhysicalNetwork()
    return PhysicalNetwork(
        preferred.handle,
        preferred.dns.orEmpty().distinct(),
        preferred.validated && preferred.wifi && preferred.unmetered,
    )
}
