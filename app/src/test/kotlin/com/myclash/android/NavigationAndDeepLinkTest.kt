package com.myclash.android

import com.myclash.android.common.model.ProxyScope
import com.myclash.android.ui.navigation.DeepLinkGuard
import com.myclash.android.ui.navigation.MainTab
import com.myclash.android.ui.navigation.NavControllerState
import com.myclash.android.ui.navigation.ProxyScopeSwitchGuard
import com.myclash.android.ui.navigation.SettingsMenuCatalog
import com.myclash.android.ui.navigation.SettingsSubPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationAndDeepLinkTest {

    @Test
    fun `NavControllerState restores Dashboard when subpage entered from Dashboard shortcut vs Settings tab`() {
        var nav = NavControllerState(currentTab = MainTab.DASHBOARD)
        nav = nav.openSubPage(SettingsSubPage.TRAFFIC_ANALYTICS)
        assertEquals(SettingsSubPage.TRAFFIC_ANALYTICS, nav.activeSubPage)
        assertEquals(MainTab.DASHBOARD, nav.originTab)

        nav = nav.popSubPage()
        assertNull(nav.activeSubPage)
        assertEquals(MainTab.DASHBOARD, nav.currentTab)

        nav = nav.selectTab(MainTab.SETTINGS).openSubPage(SettingsSubPage.APPEARANCE)
        assertEquals(SettingsSubPage.APPEARANCE, nav.activeSubPage)
        nav = nav.popSubPage()
        assertNull(nav.activeSubPage)
        assertEquals(MainTab.SETTINGS, nav.currentTab)
    }

    @Test
    fun `SettingsMenuCatalog filters grouped settings items by Chinese and technical keywords`() {
        val trafficMatches = SettingsMenuCatalog.filterEntries("柱状图")
        assertTrue(trafficMatches.any { it.page == SettingsSubPage.TRAFFIC_ANALYTICS })

        val portMatches = SettingsMenuCatalog.filterEntries("Termux")
        assertEquals(listOf(SettingsSubPage.PORTS_TERMINAL), portMatches.map { it.page })

        val appMatches = SettingsMenuCatalog.filterEntries("分应用")
        assertEquals(listOf(SettingsSubPage.PER_APP_PROXY), appMatches.map { it.page })
    }

    @Test
    fun `DeepLinkGuard accepts HTTPS clash and clashmeta URIs and blocks cleartext or credential URLs`() {
        val valid = DeepLinkGuard.parseInstallConfigUri(
            "clash://install-config?url=https%3A%2F%2Fsub.example.com%2Fapi%2Fv1%2Fsub%3Ftoken%3Dxyz&name=MySub"
        )
        assertNotNull(valid)
        assertEquals("MySub", valid?.suggestedName)
        assertEquals("sub.example.com", valid?.hostDomain)
        assertEquals("https://sub.example.com/api/v1/sub?token=xyz", valid?.httpsUrl)

        val validMeta = DeepLinkGuard.parseInstallConfigUri(
            "clashmeta://install-config?url=https%3A%2F%2Fedge.example.org%2Fclash.yaml"
        )
        assertNotNull(validMeta)
        assertEquals("edge.example.org", validMeta?.suggestedName)

        // Reject cleartext HTTP
        assertNull(
            DeepLinkGuard.parseInstallConfigUri(
                "clash://install-config?url=http%3A%2F%2Fevil.example.com%2Fclash.yaml"
            )
        )
        // Reject embedded user:password@ credentials
        assertNull(
            DeepLinkGuard.parseInstallConfigUri(
                "clash://install-config?url=https%3A%2F%2Fadmin%3A123456%40sub.example.com%2Fclash.yaml"
            )
        )
    }

    @Test
    fun `ProxyScopeSwitchGuard requires VPN permission check when switching into active VPN scope`() {
        assertTrue(
            ProxyScopeSwitchGuard.requiresVpnConsent(
                targetScope = ProxyScope.VPN,
                currentlyConnected = true,
                hasVpnPermission = false,
            )
        )
        assertFalse(
            ProxyScopeSwitchGuard.requiresVpnConsent(
                targetScope = ProxyScope.VPN,
                currentlyConnected = false,
                hasVpnPermission = false,
            )
        )
        assertFalse(
            ProxyScopeSwitchGuard.requiresVpnConsent(
                targetScope = ProxyScope.LOCAL_PORT,
                currentlyConnected = true,
                hasVpnPermission = false,
            )
        )
    }
}
