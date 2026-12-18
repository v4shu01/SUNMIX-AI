package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.ui.platform.LocalContext
import com.example.util.GeneratedImageStorage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.StudioAction
import com.example.ui.components.OrbitalHeroStage
import com.example.ui.theme.SunmixThemeTokens
import com.example.viewmodel.HomeQuickAction
import com.example.viewmodel.ImageGenUiState
import com.example.viewmodel.SunmixUiState
import com.example.viewmodel.VoicePhase

@Composable
fun HomeScreen(
    uiState: SunmixUiState,
    onToggleListening: () -> Unit,
    onStudioClick: (StudioAction) -> Unit,
    onRunCommand: (String) -> Unit,
    onQuickAction: (HomeQuickAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    var commandText by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 108.dp),
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        // Orbital Hero Stage (anchored upper section)
        OrbitalHeroStage(
            isListening = uiState.isListening,
            isGenerating = uiState.isGenerating,
            isSpeaking = uiState.voicePhase == VoicePhase.SPEAKING,
            activeTone = uiState.selectedEmotion,
            orb = orb,
            onToggleListening = onToggleListening,
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Real-Time Multilingual Live Voice Transcript (directly below status line & above Studio section)
        LiveVoiceTranscriptSlot(
            voicePhase = uiState.voicePhase,
            isListening = uiState.isListening,
            isGenerating = uiState.isGenerating,
            liveTranscript = uiState.liveTranscript,
            voiceConversationActive = uiState.voiceConversationActive,
        )

        // Balanced downward shift for the Studio section + Smart Command Bar
        Spacer(modifier = Modifier.height(22.dp))

        // Section Header: EXPLORE YOUR AI UNIVERSE | White & Gold / Royal Black & Gold
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "EXPLORE YOUR AI UNIVERSE",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                color = palette.surface2,
                shape = CircleShape,
                border = BorderStroke(1.dp, palette.border),
            ) {
                Text(
                    text = uiState.themeMode.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        letterSpacing = 0.4.sp,
                    ),
                    color = orb.accent,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 2x2 Cards Grid
        val rows = remember { StudioAction.entries.chunked(2) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowItems.forEach { action ->
                        StudioGridCard(
                            action = action,
                            onClick = { onStudioClick(action) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Redesigned Smart Command Bar + Quick Action Chips
        SmartCommandBar(
            value = commandText,
            onValueChange = { commandText = it },
            onSubmit = {
                val clean = commandText.trim()
                if (clean.isNotEmpty()) {
                    onRunCommand(clean)
                    commandText = ""
                }
            },
            onQuickAction = onQuickAction,
        )
    }
}

@Composable
private fun LiveVoiceTranscriptSlot(
    voicePhase: VoicePhase,
    isListening: Boolean,
    isGenerating: Boolean,
    liveTranscript: String,
    voiceConversationActive: Boolean,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    val activePhase = when {
        isListening -> VoicePhase.LISTENING
        voicePhase == VoicePhase.SPEAKING -> VoicePhase.SPEAKING
        voicePhase == VoicePhase.THINKING || isGenerating -> VoicePhase.THINKING
        else -> VoicePhase.IDLE
    }

    val isVisible = activePhase != VoicePhase.IDLE || liveTranscript.isNotBlank() || voiceConversationActive
    val badgeLabel = when (activePhase) {
        VoicePhase.LISTENING -> "Listening"
        VoicePhase.THINKING -> "Thinking"
        VoicePhase.SPEAKING -> "Speaking"
        VoicePhase.IDLE -> if (liveTranscript.isNotBlank()) "Heard" else ""
    }

    val infinite = rememberInfiniteTransition(label = "transcript_pulse")
    val dotAlpha by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(680, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dot_alpha",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .testTag("live_voice_transcript_slot"),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = Triple(isVisible, activePhase, liveTranscript),
            transitionSpec = {
                fadeIn(tween(200)) togetherWith fadeOut(tween(160))
            },
            label = "transcript_transition",
        ) { (visible, phase, text) ->
            if (!visible) {
                Spacer(modifier = Modifier.height(34.dp))
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            if (palette.isDark) palette.surface.copy(alpha = 0.88f)
                            else palette.surface.copy(alpha = 0.96f)
                        )
                        .border(
                            width = 1.dp,
                            color = if (phase != VoicePhase.IDLE) orb.accent.copy(alpha = 0.42f) else palette.border,
                            shape = RoundedCornerShape(18.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (badgeLabel.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (phase != VoicePhase.IDLE) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(orb.accent.copy(alpha = dotAlpha)),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = orb.accent,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                            Text(
                                text = badgeLabel.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    letterSpacing = 1.1.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = orb.accent,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                    }

                    val displayText = when {
                        text.isNotBlank() -> text
                        phase == VoicePhase.LISTENING -> "Speak naturally in Hindi, English, or Hinglish..."
                        phase == VoicePhase.THINKING -> "Understanding your request..."
                        phase == VoicePhase.SPEAKING -> "Responding with voice..."
                        else -> ""
                    }

                    if (displayText.isNotBlank()) {
                        Text(
                            text = displayText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                                fontWeight = if (text.isNotBlank()) FontWeight.Medium else FontWeight.Normal,
                            ),
                            color = if (text.isNotBlank()) palette.textPrimary else palette.textSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("live_voice_transcript_text"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartCommandBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onQuickAction: (HomeQuickAction) -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    val goldAccent = if (orb.id == "solar_gold") orb.accent else Color(0xFFD99B16)
    val goldLight = Color(0xFFF5C94C)
    val hasText = value.isNotBlank()

    val sendInteraction = remember { MutableInteractionSource() }
    val sendPressed by sendInteraction.collectIsPressedAsState()
    val sendScale by animateFloatAsState(
        targetValue = if (sendPressed) 0.90f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "send_press_scale",
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Redesigned Pill Search & Command Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (palette.isDark) 6.dp else 10.dp,
                    shape = RoundedCornerShape(24.dp),
                    ambientColor = goldAccent.copy(alpha = if (palette.isDark) 0.14f else 0.18f),
                    spotColor = goldAccent.copy(alpha = if (palette.isDark) 0.14f else 0.16f),
                )
                .clip(RoundedCornerShape(24.dp))
                .background(palette.surface)
                .border(
                    width = 1.dp,
                    color = if (hasText) goldAccent.copy(alpha = 0.65f) else palette.borderStrong,
                    shape = RoundedCornerShape(24.dp),
                )
                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = goldAccent,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = "Ask or command anything...",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                    ),
                    cursorBrush = SolidColor(goldAccent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                        .testTag("home_command_input"),
                )
            }
            Spacer(modifier = Modifier.width(6.dp))

            // Compact Golden Circular Upward-Arrow Button (48dp touch target)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        scaleX = sendScale
                        scaleY = sendScale
                    }
                    .clip(CircleShape)
                    .testTag("home_command_run_button")
                    .semantics { contentDescription = "Send command" }
                    .clickable(
                        interactionSource = sendInteraction,
                        indication = ripple(bounded = true, radius = 24.dp, color = goldAccent),
                        onClick = onSubmit,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val buttonBrush = if (hasText) {
                    Brush.linearGradient(colors = listOf(goldLight, goldAccent))
                } else {
                    Brush.linearGradient(
                        colors = listOf(
                            goldAccent.copy(alpha = if (palette.isDark) 0.40f else 0.30f),
                            goldAccent.copy(alpha = if (palette.isDark) 0.28f else 0.20f),
                        )
                    )
                }
                val arrowTint = when {
                    hasText && goldAccent.luminance() > 0.35f -> Color(0xFF1A1304)
                    hasText -> Color.White
                    else -> if (palette.isDark) Color(0xFFFDF8EB).copy(alpha = 0.85f) else Color(0xFF5A4312)
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(buttonBrush),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = null,
                        tint = arrowTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Compact Real Quick Actions Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickActionChip(
                label = "Call",
                icon = Icons.Rounded.Call,
                accent = goldAccent,
                testTag = "quick_action_call",
                onClick = { onQuickAction(HomeQuickAction.CALL) },
            )
            QuickActionChip(
                label = "WhatsApp",
                icon = Icons.AutoMirrored.Rounded.Chat,
                accent = goldAccent,
                testTag = "quick_action_whatsapp",
                onClick = { onQuickAction(HomeQuickAction.WHATSAPP) },
            )
            QuickActionChip(
                label = "Music",
                icon = Icons.Rounded.MusicNote,
                accent = goldAccent,
                testTag = "quick_action_music",
                onClick = { onQuickAction(HomeQuickAction.MUSIC) },
            )
            QuickActionChip(
                label = "Screen Share",
                icon = Icons.Rounded.CastConnected,
                accent = goldAccent,
                testTag = "quick_action_screen_share",
                onClick = { onQuickAction(HomeQuickAction.SCREEN_SHARE) },
            )
        }
    }
}

@Composable
private fun QuickActionChip(
    label: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = palette.textPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun StudioGridCard(
    action: StudioAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb

    val icon: ImageVector = when (action) {
        StudioAction.GENERATE_IMAGE -> Icons.Rounded.Image
        StudioAction.BUILD_WEBSITE -> Icons.Rounded.Language
        StudioAction.CREATE_VIDEO -> Icons.Rounded.MovieCreation
        StudioAction.SOLVE_QUESTION -> Icons.Rounded.School
    }
    val tintAccent: Color = when (action) {
        StudioAction.GENERATE_IMAGE -> orb.orbA
        StudioAction.BUILD_WEBSITE -> orb.orbB
        StudioAction.CREATE_VIDEO -> orb.accent
        StudioAction.SOLVE_QUESTION -> orb.orbGlow
    }

    Column(
        modifier = modifier
            .testTag("studio_card_${action.name.lowercase()}")
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        palette.surface,
                        palette.surface2,
                    )
                )
            )
            .border(1.dp, palette.border, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tintAccent.copy(alpha = 0.16f))
                    .border(1.dp, tintAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = action.title,
                    tint = tintAccent,
                    modifier = Modifier.size(21.dp),
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = action.title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = palette.textPrimary,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = action.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioActionSheet(
    action: StudioAction,
    imageGenState: ImageGenUiState,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    val context = LocalContext.current
    var prompt by remember(action) { mutableStateOf("") }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = orb.accent,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = action.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                    )
                    Text(
                        text = action.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                placeholder = { Text(action.promptHint, color = palette.textMuted) },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("studio_prompt_input"),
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

            Spacer(modifier = Modifier.height(14.dp))

            if (action == StudioAction.GENERATE_IMAGE) {
                when (imageGenState) {
                    is ImageGenUiState.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(palette.surface2)
                                .border(1.dp, palette.border, RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = orb.accent)
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Synthesizing image...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textSecondary,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                    is ImageGenUiState.Success -> {
                        Image(
                            bitmap = imageGenState.bitmap.asImageBitmap(),
                            contentDescription = imageGenState.prompt,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .border(1.dp, orb.accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp)),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    GeneratedImageStorage.saveToGallery(
                                        context,
                                        imageGenState.bitmap,
                                        imageGenState.prompt,
                                    ).onSuccess { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        Toast.makeText(context, err.localizedMessage ?: "Save failed", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, palette.borderStrong),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("studio_save_image_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Save image",
                                    tint = orb.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save", color = palette.textPrimary)
                            }
                            OutlinedButton(
                                onClick = {
                                    GeneratedImageStorage.shareImage(
                                        context,
                                        imageGenState.bitmap,
                                        imageGenState.prompt,
                                    ).onFailure { err ->
                                        Toast.makeText(context, err.localizedMessage ?: "Share failed", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, palette.borderStrong),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("studio_share_image_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Share image",
                                    tint = orb.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Share", color = palette.textPrimary)
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                    is ImageGenUiState.Error -> {
                        Text(
                            text = imageGenState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                                .padding(12.dp),
                        )
                        if (prompt.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { onSubmit(prompt) },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, palette.borderStrong),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("studio_retry_image_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Retry image generation",
                                    tint = orb.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry", color = palette.textPrimary)
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                    ImageGenUiState.Idle -> Unit
                }
            }

            Button(
                onClick = { onSubmit(prompt) },
                enabled = prompt.isNotBlank() && imageGenState !is ImageGenUiState.Loading,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = orb.accent,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("studio_submit_button"),
            ) {
                Text(
                    text = if (action == StudioAction.GENERATE_IMAGE) "Generate Image" else "Launch in Chat",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}
