package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.PillShape
import com.example.ui.viewmodel.NavTab

@Composable
fun FloatingPillBottomBar(
    currentTab: NavTab,
    onTabSelected: (NavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val tabs = remember { NavTab.values().toList() }
    val currentTabState = rememberUpdatedState(currentTab)
    val onSelectState = rememberUpdatedState(onTabSelected)

    fun select(tab: NavTab) {
        if (currentTabState.value != tab) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSelectState.value(tab)
        }
    }

    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 14.dp, start = 20.dp, end = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        // A single shadow (the Surface's own). The extra Modifier.shadow() that used to sit on top
        // doubled the blur work on every frame of the tab animations.
        Surface(
            shape = PillShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
            shadowElevation = 10.dp,
            tonalElevation = 6.dp,
            modifier = Modifier.testTag("floating_bottom_bar")
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    // Press, then hold and slide across the bar: the tab under the finger is selected
                    // live. A plain tap is just a press + release on one slot. The bar is split into
                    // equal slots so the hit area stays stable while the selected pill grows.
                    .pointerInput(tabs) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            fun tabAt(x: Float): NavTab {
                                val slot = (x / size.width * tabs.size).toInt().coerceIn(0, tabs.size - 1)
                                return tabs[slot]
                            }
                            select(tabAt(down.position.x))
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) break
                                select(tabAt(change.position.x))
                                change.consume()
                            }
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    PillNavItem(
                        tab = tab,
                        icon = tab.barIcon(),
                        isSelected = currentTab == tab,
                        onClick = { select(tab) }
                    )
                }
            }
        }
    }
}

private fun NavTab.barIcon(): ImageVector = when (this) {
    NavTab.TODAY -> Icons.Rounded.Today
    NavTab.CALENDAR -> Icons.Rounded.CalendarMonth
    NavTab.NOTES -> Icons.Rounded.Description
    NavTab.SETTINGS -> Icons.Rounded.Settings
}

@Composable
private fun PillNavItem(
    tab: NavTab,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(
            durationMillis = 120,
            easing = FastOutSlowInEasing
        ),
        label = "pill_container_color"
    )

    val contentColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(
            durationMillis = 120,
            easing = FastOutSlowInEasing
        ),
        label = "pill_content_color"
    )

    val horizontalPadding by animateDpAsState(
        targetValue = if (isSelected) 18.dp else 12.dp,
        animationSpec = tween(
            durationMillis = 120,
            easing = FastOutSlowInEasing
        ),
        label = "pill_padding"
    )

    Box(
        modifier = Modifier
            .height(48.dp)
            .clip(PillShape)
            .background(containerColor)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                selected = isSelected
                onClick { onClick(); true }
            }
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
        ) {
            Icon(
                imageVector = icon,
                contentDescription = tab.title,
                tint = contentColor,
                modifier = Modifier.size(22.dp)
            )

            if (isSelected) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = tab.title,
                    color = contentColor,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                )
            }
        }
    }
}
