package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ToolModule
import com.example.ui.theme.SunmixThemeTokens

@Composable
fun ToolsScreen(
    onToolClick: (ToolModule) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 104.dp),
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // Section Header: AI & DEVICE CONTROLS / 6 MODULES
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "AI & DEVICE CONTROLS",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.5.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = palette.textSecondary,
            )
            Surface(
                color = palette.surface2,
                shape = CircleShape,
                border = androidx.compose.foundation.BorderStroke(1.dp, palette.borderStrong),
            ) {
                Text(
                    text = "6 MODULES",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        letterSpacing = 1.1.sp,
                    ),
                    color = orb.accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val rows = remember { ToolModule.entries.chunked(2) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { rowTools ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowTools.forEach { tool ->
                        ToolModuleCard(
                            tool = tool,
                            onClick = { onToolClick(tool) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Helpful status footer card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(palette.surface)
                .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(orb.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Build,
                    contentDescription = null,
                    tint = orb.accent,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "Instant Hybrid Execution",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                )
                Text(
                    text = "Device tools launch Android intents directly; AI tools stream right into Chat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun ToolModuleCard(
    tool: ToolModule,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    val icon: ImageVector = when (tool) {
        ToolModule.CALL_CONTROL -> Icons.Rounded.Call
        ToolModule.WA_SMS_REPLY -> Icons.Rounded.Forum
        ToolModule.YOUTUBE_PLAY -> Icons.Rounded.PlayCircle
        ToolModule.SCREEN_SHARE_FIX -> Icons.Rounded.ScreenShare
        ToolModule.SUMMARIZER -> Icons.Rounded.Summarize
        ToolModule.CODE_FIXER -> Icons.Rounded.Code
    }

    val badgeColor = when (tool) {
        ToolModule.CALL_CONTROL, ToolModule.SCREEN_SHARE_FIX -> orb.orbA
        ToolModule.WA_SMS_REPLY, ToolModule.SUMMARIZER -> orb.orbB
        ToolModule.YOUTUBE_PLAY, ToolModule.CODE_FIXER -> orb.accent
    }

    Column(
        modifier = modifier
            .height(148.dp)
            .testTag("tool_card_${tool.name.lowercase()}")
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(palette.surface, palette.surface2)
                )
            )
            .border(1.dp, palette.border, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(badgeColor.copy(alpha = 0.16f))
                .border(1.dp, badgeColor.copy(alpha = 0.38f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = tool.title,
                tint = badgeColor,
                modifier = Modifier.size(22.dp),
            )
        }

        Column {
            Text(
                text = tool.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = palette.textPrimary,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = tool.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                maxLines = 2,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolActionSheet(
    tool: ToolModule,
    isScreenSharing: Boolean = false,
    onToggleScreenShare: (() -> Unit)? = null,
    onExecute: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    var input by remember(tool) { mutableStateOf("") }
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
                text = tool.title,
                style = MaterialTheme.typography.titleLarge,
                color = palette.textPrimary,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = tool.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )

            if (tool == ToolModule.SCREEN_SHARE_FIX && onToggleScreenShare != null) {
                Spacer(modifier = Modifier.height(14.dp))
                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        onToggleScreenShare()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (isScreenSharing) MaterialTheme.colorScheme.error else orb.accent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("toggle_live_screen_share_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ScreenShare,
                        contentDescription = null,
                        tint = if (isScreenSharing) MaterialTheme.colorScheme.error else orb.accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isScreenSharing) "Stop Live Screen Share" else "Start Live Screen Share",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (isScreenSharing) MaterialTheme.colorScheme.error else orb.accent,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(tool.actionHint, color = palette.textMuted) },
                minLines = if (tool == ToolModule.CALL_CONTROL || tool == ToolModule.YOUTUBE_PLAY) 1 else 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_sheet_input"),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = orb.accent,
                    unfocusedBorderColor = palette.borderStrong,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    cursorColor = orb.accent,
                    focusedContainerColor = palette.surface2,
                    unfocusedContainerColor = palette.surface2,
                ),
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = { onExecute(input) },
                enabled = input.isNotBlank(),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = orb.accent,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("tool_sheet_run_button"),
            ) {
                Text(
                    text = "Run ${tool.title}",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}
