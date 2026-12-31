package org.canvasui.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.canvasui.app.MainActivity
import org.canvasui.app.R

/**
 * In-process bridge so tapping "Cancel" on the ongoing foreground notification
 * cancels the active ComfyUI generation in WorkspaceViewModel.
 */
object GenerationNotificationBridge {
    private val _cancelEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val cancelEvents: SharedFlow<Unit> = _cancelEvents.asSharedFlow()

    fun emitCancel() {
        _cancelEvents.tryEmit(Unit)
    }
}

/**
 * Keeps CanvasUI alive in the background with an ongoing notification while waiting
 * for ComfyUI to finish generating images or batches.
 */
class GenerationForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        when (intent?.action) {
            ACTION_CANCEL_FROM_NOTIFICATION -> {
                GenerationNotificationBridge.emitCancel()
                stopForegroundCompat()
                stopSelf()
            }
            ACTION_STOP -> {
                stopForegroundCompat()
                stopSelf()
            }
            ACTION_COMPLETE -> {
                val count = intent.getIntExtra(EXTRA_IMAGE_COUNT, 1).coerceAtLeast(1)
                stopForegroundCompat()
                postCompletionNotification(this, count)
                stopSelf()
            }
            ACTION_START_OR_UPDATE -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Generating in CanvasUI"
                val detail = intent.getStringExtra(EXTRA_DETAIL) ?: "Waiting for ComfyUI..."
                val progress = intent.getIntExtra(EXTRA_PROGRESS, 0).coerceIn(0, 100)
                val indeterminate = intent.getBooleanExtra(EXTRA_INDETERMINATE, false)
                val notification = buildProgressNotification(title, detail, progress, indeterminate)
                runCatching {
                    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    } else {
                        0
                    }
                    ServiceCompat.startForeground(this, PROGRESS_NOTIFICATION_ID, notification, fgsType)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stopForegroundCompat() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    private fun buildProgressNotification(
        title: String,
        detail: String,
        progress: Int,
        indeterminate: Boolean
    ) = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(title)
        .setContentText(detail)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setProgress(100, progress, indeterminate)
        .setContentIntent(openAppPendingIntent(this))
        .addAction(0, "Cancel", cancelPendingIntent(this))
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()

    companion object {
        const val CHANNEL_PROGRESS = "canvasui_generation_progress"
        const val CHANNEL_COMPLETE = "canvasui_generation_complete"
        private const val PROGRESS_NOTIFICATION_ID = 4101
        private const val COMPLETE_NOTIFICATION_ID = 4102

        const val ACTION_START_OR_UPDATE = "org.canvasui.app.action.GEN_START_OR_UPDATE"
        const val ACTION_STOP = "org.canvasui.app.action.GEN_STOP"
        const val ACTION_COMPLETE = "org.canvasui.app.action.GEN_COMPLETE"
        const val ACTION_CANCEL_FROM_NOTIFICATION = "org.canvasui.app.action.GEN_CANCEL"

        private const val EXTRA_TITLE = "title"
        private const val EXTRA_DETAIL = "detail"
        private const val EXTRA_PROGRESS = "progress"
        private const val EXTRA_INDETERMINATE = "indeterminate"
        private const val EXTRA_IMAGE_COUNT = "image_count"

        private fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                "Generation Progress",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps CanvasUI active while ComfyUI generates images"
                setShowBadge(false)
            }
            val completeChannel = NotificationChannel(
                CHANNEL_COMPLETE,
                "Generation Complete",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when background image generation finishes"
            }
            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(completeChannel)
        }

        private fun openAppPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun cancelPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, GenerationForegroundService::class.java).apply {
                action = ACTION_CANCEL_FROM_NOTIFICATION
            }
            return PendingIntent.getService(
                context,
                1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun postCompletionNotification(context: Context, imageCount: Int) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                val text = if (imageCount == 1) {
                    "1 generated image is ready in CanvasUI"
                } else {
                    "$imageCount generated images are ready in CanvasUI"
                }
                val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("Generation Complete")
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(openAppPendingIntent(context))
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()
                nm.notify(COMPLETE_NOTIFICATION_ID, notification)
            }
        }

        fun startOrUpdate(
            context: Context,
            title: String,
            detail: String,
            progressPercent: Int,
            indeterminate: Boolean = false
        ) {
            runCatching {
                val intent = Intent(context, GenerationForegroundService::class.java).apply {
                    action = ACTION_START_OR_UPDATE
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_DETAIL, detail)
                    putExtra(EXTRA_PROGRESS, progressPercent)
                    putExtra(EXTRA_INDETERMINATE, indeterminate)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, GenerationForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }

        fun stopAndNotifyComplete(context: Context, imageCount: Int) {
            runCatching {
                val intent = Intent(context, GenerationForegroundService::class.java).apply {
                    action = ACTION_COMPLETE
                    putExtra(EXTRA_IMAGE_COUNT, imageCount)
                }
                context.startService(intent)
            }
        }

        fun clearCompletionNotification(context: Context) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                nm.cancel(COMPLETE_NOTIFICATION_ID)
            }
        }
    }
}
