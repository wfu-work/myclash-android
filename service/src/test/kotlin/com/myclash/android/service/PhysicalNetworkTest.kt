package com.myclash.android.service

import com.myclash.android.service.runtime.PhysicalLink
import com.myclash.android.service.runtime.PhysicalNetwork
import com.myclash.android.service.runtime.selectPhysicalNetwork
import org.junit.Assert.assertEquals
import org.junit.Test

class PhysicalNetworkTest {
    private val dns = listOf("192.0.2.53")
    private val wifi = PhysicalLink(1, dns + dns, validated = true, wifi = true, unmetered = true)
    private val mobile = PhysicalLink(2, dns, validated = true)

    @Test
    fun defaultWinsOverPreviousAndDuplicateServersAreRemoved() {
        assertEquals(PhysicalNetwork(1, dns, true), selectPhysicalNetwork(listOf(wifi, mobile), 1, 2))
        assertEquals(PhysicalNetwork(2, dns), selectPhysicalNetwork(listOf(mobile, wifi), 2, 1))
        assertEquals(PhysicalNetwork(2, dns), selectPhysicalNetwork(listOf(wifi, mobile), null, 2))
    }

    @Test
    fun incompleteBlockedAndCaptiveLinksNeverReplaceUsableNetwork() {
        for (link in listOf(wifi.copy(dns = null), wifi.copy(blocked = true), wifi.copy(captive = true))) {
            assertEquals(PhysicalNetwork(), selectPhysicalNetwork(listOf(link), 1, 1))
            assertEquals(PhysicalNetwork(2, dns), selectPhysicalNetwork(listOf(mobile, link), 1, 1))
        }
    }

    @Test
    fun localOnlyFallbackCanResolveButCannotTriggerUnmeteredUpdate() {
        val local = wifi.copy(validated = false)
        assertEquals(PhysicalNetwork(1, dns), selectPhysicalNetwork(listOf(local), 1, 1))
        assertEquals(PhysicalNetwork(2, dns), selectPhysicalNetwork(listOf(local, mobile), 1, 1))
        assertEquals(PhysicalNetwork(), selectPhysicalNetwork(emptyList(), null, 1))
    }
}
