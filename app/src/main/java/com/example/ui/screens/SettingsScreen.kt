package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardVoice
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.MemoryItem
import com.example.data.SunmixOptions
import com.example.ui.components.GlowingEmblem
import com.example.ui.components.MiniOrbPreview
import com.example.ui.components.OptionPickerSheet
import com.example.ui.theme.OrbPreset
import com.example.ui.theme.OrbPresets
import com.example.ui.theme.SunmixThemeMode
import com.example.ui.theme.SunmixThemeTokens
import com.example.viewmodel.SunmixUiState

private enum class PickerKind {
    PROVIDER,
    VOICE,
    EMOTION,
}

private enum class InfoDialogKind {
    PRIVACY,
    ABOUT,
}

@Composable
fun SettingsScreen(
    uiState: SunmixUiState,
    memories: List<MemoryItem>,
    userEmail: String?,
    onThemeModeChange: (SunmixThemeMode) -> Unit,
    onSelectOrb: (OrbPreset) -> Unit,
    onSelectProvider: (String) -> Unit,
    onConnectProvider: (String, String, String) -> Unit,
    getSavedApiKey: (String) -> String,
    onSelectVoice: (String) -> Unit,
    onSelectEmotion: (String) -> Unit,
    onAddMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onToggleScreenShare: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    val context = LocalContext.current

    var activePicker by remember { mutableStateOf<PickerKind?>(null) }
    var activeInfoDialog by remember { mutableStateOf<InfoDialogKind?>(null) }
    var showPermissionsSheet by remember { mutableStateOf(false) }
    var apiKeyDraft by remember { mutableStateOf("") }
    var baseUrlDraft by remember { mutableStateOf(uiState.customBaseUrl) }
    var memoryDraft by remember { mutableStateOf("") }

    LaunchedEffect(uiState.selectedProvider) {
        apiKeyDraft = getSavedApiKey(uiState.selectedProvider)
        if (uiState.selectedProvider == "Custom Base URL") {
            baseUrlDraft = uiState.customBaseUrl
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(modifier = Modifier.height(2.dp))

        // 1. Top Hero Card: 46dp glowing emblem + "SUNMIX AI" + "Created by Vishal Sahani"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            palette.surface,
                            orb.orbB.copy(alpha = if (palette.isDark) 0.22f else 0.10f),
                        )
                    )
                )
                .border(1.dp, palette.borderStrong, RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlowingEmblem(size = 46.dp, orb = orb)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "SUNMIX AI",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp,
                    ),
                    color = palette.textPrimary,
                )
                Text(
                    text = "Created by Vishal Sahani",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                if (!userEmail.isNullOrBlank()) {
                    Text(
                        text = userEmail,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp),
                        color = orb.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 2. Appearance Card: Segmented switch for "Black Theme" and "White Theme"
        SettingsSectionCard(title = "APPEARANCE") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.surface2)
                    .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SunmixThemeMode.entries.forEach { mode ->
                    val selected = uiState.themeMode == mode
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("theme_toggle_${mode.name.lowercase()}")
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                if (selected) orb.accent else Color.Transparent
                            )
                            .clickable { onThemeModeChange(mode) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else palette.textSecondary
                        Icon(
                            imageVector = if (mode == SunmixThemeMode.BLACK) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                            contentDescription = mode.label,
                            tint = contentColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 3. Live Orb Studio Card: 4-column grid of ALL 28 animated live Orb presets
        SettingsSectionCard(
            title = "LIVE ORB STUDIO",
            trailingLabel = uiState.activeOrb.name,
        ) {
            val orbRows = remember { OrbPresets.all.chunked(4) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                orbRows.forEach { rowOrbs ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowOrbs.forEach { preset ->
                            val isSelected = preset.id == uiState.activeOrb.id
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("orb_preset_${preset.id}")
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isSelected) preset.accent.copy(alpha = 0.14f) else palette.surface2
                                    )
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) preset.accent else palette.border,
                                        shape = RoundedCornerShape(14.dp),
                                    )
                                    .clickable { onSelectOrb(preset) }
                                    .padding(vertical = 8.dp, horizontal = 3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                MiniOrbPreview(preset = preset, size = 38.dp)
                                Spacer(modifier = Modifier.height(5.dp))
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 8.5.sp,
                                        lineHeight = 10.sp,
                                        letterSpacing = 0.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (isSelected) preset.accent else palette.textSecondary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. AI Settings Card (custom bottom-sheet pickers, NOT native dropdowns)
        SettingsSectionCard(title = "AI SETTINGS") {
            PickerRow(
                label = "Connection",
                value = uiState.selectedProvider,
                onClick = { activePicker = PickerKind.PROVIDER },
                testTag = "picker_connection",
            )

            Spacer(modifier = Modifier.height(10.dp))

            if (uiState.selectedProvider == "Custom Base URL") {
                OutlinedTextField(
                    value = baseUrlDraft,
                    onValueChange = { baseUrlDraft = it },
                    placeholder = { Text("https://your-endpoint.com/v1", color = palette.textMuted) },
                    label = { Text("Custom Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = orb.accent,
                        unfocusedBorderColor = palette.borderStrong,
                        focusedLabelColor = orb.accent,
                        unfocusedLabelColor = palette.textSecondary,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        cursorColor = orb.accent,
                    ),
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it },
                    placeholder = { Text("Optional API key (kept on device)", color = palette.textMuted, fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("provider_api_key_input"),
                    shape = RoundedCornerShape(14.dp),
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
                Button(
                    onClick = { onConnectProvider(uiState.selectedProvider, apiKeyDraft, baseUrlDraft) },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = orb.accent,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("connect_provider_button"),
                ) {
                    Text("Connect", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = palette.border)
            Spacer(modifier = Modifier.height(12.dp))

            PickerRow(
                label = "Select Voice",
                value = uiState.selectedVoice,
                onClick = { activePicker = PickerKind.VOICE },
                testTag = "picker_voice",
            )

            Spacer(modifier = Modifier.height(10.dp))

            PickerRow(
                label = "Conversation Style",
                value = SunmixOptions.normalizeConversationStyle(uiState.selectedEmotion),
                onClick = { activePicker = PickerKind.EMOTION },
                testTag = "picker_emotion",
            )

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = palette.border)
            Spacer(modifier = Modifier.height(12.dp))

            // Memories section
            Text(
                text = "Memories",
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = memoryDraft,
                    onValueChange = { memoryDraft = it },
                    placeholder = { Text("Add a memory...", color = palette.textMuted) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("memory_input"),
                    shape = RoundedCornerShape(14.dp),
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
                Button(
                    onClick = {
                        if (memoryDraft.isNotBlank()) {
                            onAddMemory(memoryDraft)
                            memoryDraft = ""
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = orb.accent,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("add_memory_button"),
                ) {
                    Text("Add", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val displayMemories = if (memories.isEmpty()) {
                listOf(
                    MemoryItem(
                        id = "seed_creator",
                        content = SunmixOptions.DEFAULT_MEMORY_SEED,
                        pinned = true,
                    )
                )
            } else {
                memories
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                displayMemories.forEach { memory ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surface2)
                            .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "• ${memory.content}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                        )
                        if (memory.id != "seed_creator" && memory.id.isNotBlank()) {
                            IconButton(
                                onClick = { onDeleteMemory(memory.id) },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Delete memory",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. System & Privacy Card
        SettingsSectionCard(title = "SYSTEM & PRIVACY") {
            SystemActionRow(
                icon = Icons.Rounded.KeyboardVoice,
                label = "Voice Keyboard",
                trailing = "Setup",
                onClick = {
                    val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
                    runCatching { context.startActivity(intent) }
                },
            )
            HorizontalDivider(color = palette.border)
            SystemActionRow(
                icon = Icons.Rounded.Security,
                label = "Permissions",
                trailing = "Manage",
                onClick = { showPermissionsSheet = true },
            )
            HorizontalDivider(color = palette.border)
            SystemActionRow(
                icon = Icons.Rounded.Lock,
                label = "Privacy",
                trailing = "Info",
                onClick = { activeInfoDialog = InfoDialogKind.PRIVACY },
            )
            HorizontalDivider(color = palette.border)
            SystemActionRow(
                icon = Icons.Rounded.Info,
                label = "About",
                trailing = "v1.3",
                onClick = { activeInfoDialog = InfoDialogKind.ABOUT },
            )
            HorizontalDivider(color = palette.border)
            SystemActionRow(
                icon = Icons.AutoMirrored.Rounded.Logout,
                label = "Sign Out",
                trailing = "Account",
                onClick = onSignOut,
            )
        }

        // Centered Footer
        Text(
            text = "© 2026 SUNMIX AI • Created by Vishal Sahani. All Rights Reserved.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        )
    }

    // Custom Bottom Sheet Pickers
    when (activePicker) {
        PickerKind.PROVIDER -> OptionPickerSheet(
            title = "AI Connection",
            subtitle = "Choose your preferred assistant provider",
            options = SunmixOptions.providers,
            selectedOption = uiState.selectedProvider,
            onSelect = onSelectProvider,
            onDismiss = { activePicker = null },
        )
        PickerKind.VOICE -> OptionPickerSheet(
            title = "Select Voice",
            subtitle = "Choose the voice personality profile",
            options = SunmixOptions.voices,
            selectedOption = uiState.selectedVoice,
            onSelect = onSelectVoice,
            onDismiss = { activePicker = null },
        )
        PickerKind.EMOTION -> OptionPickerSheet(
            title = "Conversation Style",
            subtitle = "Choose how SUNMIX AI communicates with you",
            options = SunmixOptions.emotions,
            selectedOption = SunmixOptions.normalizeConversationStyle(uiState.selectedEmotion),
            onSelect = onSelectEmotion,
            onDismiss = { activePicker = null },
        )
        null -> Unit
    }

    if (showPermissionsSheet) {
        PermissionsManagerSheet(
            isScreenSharingActive = uiState.isScreenSharing,
            onToggleScreenShare = onToggleScreenShare,
            onDismiss = { showPermissionsSheet = false },
        )
    }

    when (activeInfoDialog) {
        InfoDialogKind.PRIVACY -> AlertDialog(
            onDismissRequest = { activeInfoDialog = null },
            containerColor = palette.surface,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textSecondary,
            title = { Text("Privacy & Security") },
            text = {
                Text(
                    "Your themes, memories, and chats are isolated per Google account in Firebase Cloud Firestore. AI prompts, voice audio synthesis, and optional live screen-sharing frames are processed through Google Firebase AI Logic only when you actively use those features. Live screen frames stay strictly in memory and are never saved to storage by default. Optional third-party API keys are encrypted on-device with Android Keystore AES-256-GCM."
                )
            },
            confirmButton = {
                TextButton(onClick = { activeInfoDialog = null }) {
                    Text("Got it", color = orb.accent)
                }
            },
        )
        InfoDialogKind.ABOUT -> AlertDialog(
            onDismissRequest = { activeInfoDialog = null },
            containerColor = palette.surface,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textSecondary,
            title = { Text("SUNMIX AI") },
            text = {
                Text(
                    "BEYOND INTELLIGENCE\nCreated by Vishal Sahani.\n\nFeaturing 28 live animated orb presets, dual Black/White themes, continuous background voice conversation, smart Android controls, live visual screen guidance, image studio, and cloud-synced memories.\n\n© 2026 SUNMIX AI • Created by Vishal Sahani. All Rights Reserved."
                )
            },
            confirmButton = {
                TextButton(onClick = { activeInfoDialog = null }) {
                    Text("Close", color = orb.accent)
                }
            },
        )
        null -> Unit
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    trailingLabel: String? = null,
    content: @Composable () -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.surface)
            .border(1.dp, palette.border, RoundedCornerShape(22.dp))
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = palette.textSecondary,
            )
            if (!trailingLabel.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(orb.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = trailingLabel,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.3.sp),
                        color = orb.accent,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun PickerRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    testTag: String,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface2)
            .border(1.dp, palette.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.4.sp),
                color = palette.textMuted,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = "Choose $label",
            tint = orb.accent,
        )
    }
}

@Composable
private fun SystemActionRow(
    icon: ImageVector,
    label: String,
    trailing: String,
    onClick: () -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = orb.accent,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
