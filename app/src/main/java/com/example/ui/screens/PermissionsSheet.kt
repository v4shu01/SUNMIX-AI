package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.service.SunmixNotificationReplyService
import com.example.ui.theme.SunmixThemeTokens

/**
 * In-app Permission Manager modal sheet launched from Settings -> Permissions.
 * Shows only permissions genuinely used by SUNMIX AI with live status refresh on resume,
 * native runtime dialogs for standard permissions, and targeted Android system screens
 * for special permissions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsManagerSheet(
    isScreenSharingActive: Boolean,
    onToggleScreenShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var refreshTick by remember { mutableIntStateOf(0) }

    // Refresh permission statuses immediately whenever returning from system settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val singlePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshTick++
    }

    val prefs = remember(context) {
        context.getSharedPreferences("sunmix_perm_prefs", Context.MODE_PRIVATE)
    }

    val requestRuntimePermission: (String) -> Unit = { permission ->
        val key = "requested_$permission"
        val wasRequested = prefs.getBoolean(key, false)
        val activity = context.findActivity()
        val shouldShowRationale = activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        if (wasRequested && !shouldShowRationale) {
            Toast.makeText(
                context,
                "Please allow this permission in App Permissions.",
                Toast.LENGTH_SHORT,
            ).show()
            openAppPermissionScreen(context)
        } else {
            prefs.edit().putBoolean(key, true).apply()
            singlePermissionLauncher.launch(permission)
        }
    }

    val micGranted = remember(refreshTick) {
        hasRuntimePermission(context, Manifest.permission.RECORD_AUDIO)
    }
    val contactsGranted = remember(refreshTick) {
        hasRuntimePermission(context, Manifest.permission.READ_CONTACTS)
    }
    val notificationsGranted = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasRuntimePermission(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
    }
    val notificationReplyGranted = remember(refreshTick) {
        SunmixNotificationReplyService.isAccessEnabled(context)
    }
    val overlayGranted = remember(refreshTick) {
        Settings.canDrawOverlays(context)
    }
    val writeSettingsGranted = remember(refreshTick) {
        Settings.System.canWrite(context)
    }
    val batteryUnrestricted = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Permissions",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = palette.textPrimary,
            )
            Text(
                text = "Manage only the permissions SUNMIX AI actually needs. Unnecessary camera or broad storage permissions are never requested.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            Spacer(modifier = Modifier.height(4.dp))

            PermissionEntryRow(
                icon = Icons.Rounded.Mic,
                title = "Microphone",
                description = "Live voice conversation & wake-word detection",
                statusLabel = if (micGranted) "Granted" else "Allow",
                isActive = micGranted,
                testTag = "perm_row_mic",
                onClick = {
                    if (!micGranted) {
                        requestRuntimePermission(Manifest.permission.RECORD_AUDIO)
                    } else {
                        openAppPermissionScreen(context)
                    }
                },
            )

            PermissionEntryRow(
                icon = Icons.Rounded.Contacts,
                title = "Contacts",
                description = "Find recipients for calls & WhatsApp/SMS preparation",
                statusLabel = if (contactsGranted) "Granted" else "Allow",
                isActive = contactsGranted,
                testTag = "perm_row_contacts",
                onClick = {
                    if (!contactsGranted) {
                        requestRuntimePermission(Manifest.permission.READ_CONTACTS)
                    } else {
                        openAppPermissionScreen(context)
                    }
                },
            )

            PermissionEntryRow(
                icon = Icons.Rounded.Notifications,
                title = "Notifications",
                description = "Ongoing background voice Pause/Stop controls",
                statusLabel = if (notificationsGranted) "Granted" else "Allow",
                isActive = notificationsGranted,
                testTag = "perm_row_notifications",
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsGranted) {
                        requestRuntimePermission(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        runCatching { context.startActivity(intent) }
                            .onFailure { openAppPermissionScreen(context) }
                    }
                },
            )

            PermissionEntryRow(
                icon = Icons.Rounded.Notifications,
                title = "WhatsApp Reply Access",
                description = "Optional: reply to active WhatsApp notifications after voice confirmation",
                statusLabel = if (notificationReplyGranted) "Allowed" else "Configure",
                isActive = notificationReplyGranted,
                testTag = "perm_row_notification_reply",
                onClick = {
                    val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    runCatching { context.startActivity(intent) }
                        .onFailure { openAppPermissionScreen(context) }
                },
            )

            PermissionEntryRow(
                icon = Icons.Rounded.CastConnected,
                title = "Screen Sharing",
                description = "Live AI visual assistance (consent requested per session)",
                statusLabel = if (isScreenSharingActive) "Active • Stop" else "Start",
                isActive = isScreenSharingActive,
                testTag = "perm_row_screen_share",
                onClick = {
                    onDismiss()
                    onToggleScreenShare()
                },
            )

            PermissionEntryRow(
                icon = Icons.Rounded.Layers,
                title = "Display Over Other Apps",
                description = "Optional overlay support during multitasking",
                statusLabel = if (overlayGranted) "Allowed" else "Configure",
                isActive = overlayGranted,
                testTag = "perm_row_overlay",
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    )
                    runCatching { context.startActivity(intent) }
                        .onFailure { openAppPermissionScreen(context) }
                },
            )

            PermissionEntryRow(
                icon = Icons.Rounded.Tune,
                title = "System Brightness Control",
                description = "Adjust screen brightness when requested by voice",
                statusLabel = if (writeSettingsGranted) "Allowed" else "Configure",
                isActive = writeSettingsGranted,
                testTag = "perm_row_write_settings",
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    )
                    runCatching { context.startActivity(intent) }
                        .onFailure { openAppPermissionScreen(context) }
                },
            )

            PermissionEntryRow(
                icon = Icons.Rounded.BatteryChargingFull,
                title = "Background Battery Settings",
                description = "Prevent Android from pausing active voice sessions",
                statusLabel = if (batteryUnrestricted) "Unrestricted" else "Manage",
                isActive = batteryUnrestricted,
                testTag = "perm_row_battery",
                onClick = {
                    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    runCatching { context.startActivity(intent) }
                        .onFailure { openAppPermissionScreen(context) }
                },
            )
        }
    }
}

@Composable
private fun PermissionEntryRow(
    icon: ImageVector,
    title: String,
    description: String,
    statusLabel: String,
    isActive: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val palette = SunmixThemeTokens.palette
    val orb = SunmixThemeTokens.orb
    val activeGreen = Color(0xFF16A34A)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag(testTag)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface2)
            .border(1.dp, palette.border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background((if (isActive) activeGreen else orb.accent).copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (isActive) activeGreen else orb.accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                color = palette.textSecondary,
                maxLines = 2,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            shape = CircleShape,
            color = (if (isActive) activeGreen else orb.accent).copy(alpha = 0.14f),
        ) {
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp,
                ),
                color = if (isActive) activeGreen else orb.accent,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

private fun hasRuntimePermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun openAppPermissionScreen(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    runCatching { context.startActivity(intent) }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
