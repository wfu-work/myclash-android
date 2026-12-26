package com.xiaoxi.myclash.ui.navigation

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xiaoxi.myclash.R
import com.xiaoxi.myclash.ui.components.MesoHairlineDivider
import com.xiaoxi.myclash.ui.theme.MesoTheme

@get:DrawableRes
private val MainTab.iconRes: Int
    get() = when (this) {
        MainTab.DASHBOARD -> R.drawable.ic_tab_overview
        MainTab.PROXIES -> R.drawable.ic_tab_nodes
        MainTab.PROFILES -> R.drawable.ic_tab_profiles
        MainTab.SETTINGS -> R.drawable.ic_tab_settings
    }

@Composable
internal fun MainTabBar(
    currentTab: MainTab,
    profileCount: Int,
    onSelectTab: (MainTab) -> Unit,
) {
    val colors = MesoTheme.colors
    val labelSize = MesoTheme.fonts.micro
    Column(
        modifier = Modifier
            .background(colors.surface)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        MesoHairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(horizontal = 8.dp),
        ) {
            for (tab in MainTab.entries) {
                val selected = currentTab == tab
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .selectable(selected = selected, role = Role.Tab) { onSelectTab(tab) }
                        .heightIn(min = 58.dp)
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    MainTabIcon(tab, selected, badgeCount = if (tab == MainTab.PROFILES) profileCount else 0)
                    Text(
                        text = tab.title,
                        color = if (selected) colors.blueInk else colors.sub,
                        fontSize = labelSize,
                        lineHeight = labelSize * 1.4f,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun MainTabIcon(tab: MainTab, selected: Boolean, badgeCount: Int) {
    val colors = MesoTheme.colors
    val indicatorWidth = 50.dp
    Box(
        modifier = Modifier
            .size(width = indicatorWidth, height = 28.dp)
            .background(if (selected) colors.tint else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(tab.iconRes),
            contentDescription = null,
            tint = if (selected) colors.blueInk else colors.muted,
            modifier = Modifier.size(23.dp),
        )
        if (badgeCount > 0) {
            // Grow the badge away from the icon, even with larger system fonts.
            Badge(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = indicatorWidth / 2 + 9.dp, y = (-2).dp),
                containerColor = if (selected) colors.blueInk else colors.field,
                contentColor = if (selected) colors.surface else colors.sub,
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}
