package com.example.screen

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.service.SunmixVoiceBridge
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "SunmixScreenShare"
private const val CHANNEL_ID = "sunmix_screen_share_channel"
private const val NOTIFICATION_ID = 4102
private const val MAX_CAPTURE_DIM = 1024

/**
 * Authorized MediaProjection foreground service for live visual assistance.
 *
 * Privacy & security guarantees:
 * - Started ONLY after explicit Android system screen-capture consent.
 * - Captures frames purely in memory (NEVER writes screenshots/recordings to storage by default).
 * - Detects blank/black FLAG_SECURE frames (passwords, banking, OTP screens) and flags them honestly.
 * - Displays an ongoing notification with an instant Stop Sharing button.
 */
class SunmixScreenShareService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastCaptureTimestampMs = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system or user")
            tearDownAndStop()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    SunmixVoiceBridge.updateScreenSharing(false)
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundProjection()
                startProjectionSession(resultCode, resultData)
            }
            ACTION_STOP -> {
                tearDownAndStop()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundProjection() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startProjectionSession(resultCode: Int, resultData: Intent) {
        val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (pm == null) {
            SunmixVoiceBridge.emitError("Screen sharing service isn't available on this device.")
            tearDownAndStop()
            return
        }

        val projection = runCatching { pm.getMediaProjection(resultCode, resultData) }.getOrNull()
        if (projection == null) {
            SunmixVoiceBridge.emitError("Couldn't start screen sharing. Please try again.")
            tearDownAndStop()
            return
        }

        mediaProjection = projection
        projection.registerCallback(projectionCallback, mainHandler)

        val (width, height, density) = computeCaptureDimensions()
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ ir ->
            val now = System.currentTimeMillis()
            // Throttle frame decoding to ~1 fps to minimize battery/memory impact
            if (now - lastCaptureTimestampMs < 950L) {
                runCatching { ir.acquireLatestImage()?.close() }
                return@setOnImageAvailableListener
            }
            val image = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            lastCaptureTimestampMs = now
            try {
                val planes = image.planes
                if (planes.isEmpty()) return@setOnImageAvailableListener
                val buffer = planes[0].buffer
                val pixelStride = planes[0].pixelStride
                val rowStride = planes[0].rowStride
                val rowPadding = rowStride - pixelStride * width
                val fullBitmap = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888,
                )
                fullBitmap.copyPixelsFromBuffer(buffer)
                val cropped = if (rowPadding > 0) {
                    Bitmap.createBitmap(fullBitmap, 0, 0, width, height).also {
                        fullBitmap.recycle()
                    }
                } else {
                    fullBitmap
                }
                val protectedOrBlank = isMostlyBlackProtectedFrame(cropped)
                if (protectedOrBlank) {
                    cropped.recycle()
                    SunmixVoiceBridge.storeScreenFrame(null, isProtected = true)
                } else {
                    SunmixVoiceBridge.storeScreenFrame(cropped, isProtected = false)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Frame capture failed", e)
            } finally {
                image.close()
            }
        }, mainHandler)

        virtualDisplay = projection.createVirtualDisplay(
            "SUNMIX_AI_LIVE_SCREEN",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler,
        )

        SunmixVoiceBridge.updateScreenSharing(active = true, protectedFrame = false)
        Log.i(TAG, "Live screen sharing active (${width}x${height} @ ${density}dpi)")
    }

    private fun computeCaptureDimensions(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            metrics.widthPixels = bounds.width()
            metrics.heightPixels = bounds.height()
            metrics.densityDpi = resources.displayMetrics.densityDpi
        } else {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
        }
        val rawW = metrics.widthPixels.coerceAtLeast(360)
        val rawH = metrics.heightPixels.coerceAtLeast(640)
        val maxSide = max(rawW, rawH)
        val scale = if (maxSide > MAX_CAPTURE_DIM) MAX_CAPTURE_DIM.toFloat() / maxSide else 1f
        val w = (rawW * scale).roundToInt().coerceAtLeast(240)
        val h = (rawH * scale).roundToInt().coerceAtLeast(240)
        return Triple(w, h, metrics.densityDpi.coerceAtLeast(160))
    }

    /**
     * Heuristic check for FLAG_SECURE blacked-out frames (passwords, banking, OTP overlays).
     * Never exposes or pretends to read protected screen contents.
     */
    private fun isMostlyBlackProtectedFrame(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 12).coerceAtLeast(1)
        val stepY = (bitmap.height / 12).coerceAtLeast(1)
        var nonBlackSamples = 0
        var totalSamples = 0
        var y = stepY / 2
        while (y < bitmap.height) {
            var x = stepX / 2
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                totalSamples++
                if (r > 6 || g > 6 || b > 6) nonBlackSamples++
                x += stepX
            }
            y += stepY
        }
        return totalSamples > 0 && nonBlackSamples == 0
    }

    private fun tearDownAndStop() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        mediaProjection?.let { proj ->
            runCatching { proj.unregisterCallback(projectionCallback) }
            runCatching { proj.stop() }
        }
        mediaProjection = null
        SunmixVoiceBridge.updateScreenSharing(active = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SUNMIX AI Screen Sharing",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Active live visual assistance notification."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, SunmixScreenShareService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_splash_orb)
            .setContentTitle("SUNMIX AI Screen Sharing")
            .setContentText("Live visual guidance active • Frames stay in memory")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, "Stop Sharing", stopPending)
            .build()
    }

    override fun onDestroy() {
        tearDownAndStop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.screen.ACTION_START_SHARE"
        const val ACTION_STOP = "com.example.screen.ACTION_STOP_SHARE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        fun start(context: Context, resultCode: Int, resultData: Intent) {
            val intent = Intent(context, SunmixScreenShareService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SunmixScreenShareService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }
    }
}
