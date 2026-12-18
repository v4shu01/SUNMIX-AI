package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SunmixTab
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.SunmixThemeTokens

@Composable
fun SunmixTopBar(
    providerChipLabel: String,
    onLogoClick: () -> Unit,
    onStatusClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onLogoClick)
                .padding(end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlowingEmblem(size = 34.dp, orb = orb)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "SUNMIX AI",
                    style = TextStyle(
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 21.sp,
                        lineHeight = 22.sp,
                        letterSpacing = 0.6.sp,
                        brush = Brush.linearGradient(
                            colors = if (palette.isDark) {
                                listOf(Color.White, orb.orbA, orb.orbB)
                            } else {
                                listOf(palette.textPrimary, orb.orbB, orb.orbA)
                            }
                        ),
                    ),
                )
                Text(
                    text = "BEYOND INTELLIGENCE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 8.5.sp,
                        letterSpacing = 1.6.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = palette.textMuted,
                )
            }
        }

        // Right status chip: glowing accent dot + live provider label ("Ready" or provider name)
        Surface(
            modifier = Modifier
                .testTag("provider_status_chip")
                .clip(CircleShape)
                .clickable(onClick = onStatusClick),
            color = palette.surface2,
            shape = CircleShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, palette.borderStrong),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .shadow(8.dp, CircleShape, ambientColor = orb.orbGlow, spotColor = orb.orbGlow)
                        .clip(CircleShape)
                        .background(orb.accent)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = providerChipLabel,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SunmixBottomDock(
    activeTab: SunmixTab,
    isListening: Boolean,
    onSelectTab: (SunmixTab) -> Unit,
    onCenterOrbClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.dockBackground)
            .border(width = 0.75.dp, color = palette.border)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .height(72.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockTabItem(
                label = "Home",
                selected = activeTab == SunmixTab.HOME,
                selectedIcon = Icons.Rounded.Home,
                unselectedIcon = Icons.Outlined.Home,
                accent = orb.accent,
                onClick = { onSelectTab(SunmixTab.HOME) },
                testTag = "dock_tab_home",
            )
            DockTabItem(
                label = "Tools",
                selected = activeTab == SunmixTab.TOOLS,
                selectedIcon = Icons.Rounded.GridView,
                unselectedIcon = Icons.Outlined.GridView,
                accent = orb.accent,
                onClick = { onSelectTab(SunmixTab.TOOLS) },
                testTag = "dock_tab_tools",
            )

            // Placeholder spacer for the elevated center Live Orb
            Spacer(modifier = Modifier.width(64.dp))

            DockTabItem(
                label = "Chat",
                selected = activeTab == SunmixTab.CHAT,
                selectedIcon = Icons.Rounded.ChatBubble,
                unselectedIcon = Icons.Outlined.ChatBubbleOutline,
                accent = orb.accent,
                onClick = { onSelectTab(SunmixTab.CHAT) },
                testTag = "dock_tab_chat",
            )
            DockTabItem(
                label = "Settings",
                selected = activeTab == SunmixTab.SETTINGS,
                selectedIcon = Icons.Rounded.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                accent = orb.accent,
                onClick = { onSelectTab(SunmixTab.SETTINGS) },
                testTag = "dock_tab_settings",
            )
        }

        // Elevated Center Live Orb
        DockCenterOrb(
            isListening = isListening,
            orb = orb,
            onClick = onCenterOrbClick,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-16).dp),
        )
    }
}

@Composable
private fun DockTabItem(
    label: String,
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    testTag: String,
) {
    val palette = SunmixThemeTokens.palette
    val color = if (selected) accent else palette.textMuted

    Column(
        modifier = Modifier
            .testTag(testTag)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (selected) selectedIcon else unselectedIcon,
            contentDescription = label,
            tint = color,
            modifier = Modifier.size(25.dp),
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                letterSpacing = 0.2.sp,
            ),
            color = color,
            maxLines = 1,
        )
    }
}

/**
 * Custom Material 3 Bottom Sheet picker used for AI Connection, Voice, and Behavior & Emotion
 * (replaces native Android dropdowns).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionPickerSheet(
    title: String,
    subtitle: String,
    options: List<String>,
    selectedOption: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = palette.textPrimary,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = palette.border)
            Spacer(modifier = Modifier.height(10.dp))

            options.forEach { option ->
                val isSelected = option == selectedOption
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) orb.accent.copy(alpha = 0.14f) else palette.surface2
                        )
                        .border(
                            width = 1.dp,
                            color = if (isSelected) orb.accent.copy(alpha = 0.65f) else palette.border,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .clickable {
                            onSelect(option)
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = option,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = if (isSelected) orb.accent else palette.textPrimary,
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Selected",
                            tint = orb.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
