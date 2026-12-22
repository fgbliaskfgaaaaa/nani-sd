package com.example.sdcardmanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import java.io.File

/** وضعیت مشترک بین سرویس و رابط کاربری. */
object Transfer {
    var busy by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    var status by mutableStateOf("پوشه مبدأ و مقصد را انتخاب کنید.")
}

/** سرویس پیش‌زمینه: عملیات با بستن صفحه هم ادامه پیدا می‌کند. */
class TransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            job?.cancel() ?: stopSelf()
            return START_NOT_STICKY
        }
        val source = intent?.getStringExtra(SOURCE)
        val target = intent?.getStringExtra(TARGET)
        if (source == null || target == null || job?.isActive == true) return START_NOT_STICKY
        val move = intent.getBooleanExtra(MOVE, false)

        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "کپی و انتقال", NotificationManager.IMPORTANCE_LOW)
        )
        val first = notification("در حال بررسی فایل‌ها...", 0)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ONGOING, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ONGOING, first)
        }
        job = scope.launch { transfer(File(source), File(target), move) }
        return START_NOT_STICKY
    }

    private suspend fun transfer(source: File, target: File, move: Boolean) {
        val action = if (move) "انتقال" else "کپی"
        val changed = mutableListOf<String>()
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sdcard:transfer")
        val context = currentCoroutineContext()
        try {
            wakeLock.acquire(6 * 60 * 60 * 1000L)
            Locations.problem(source, target, move)?.let { error(it) }
            var last = -1
            val onChanged = { file: File -> changed += file.path; Unit }
            val result = CopyEngine(
                checkCancelled = { context.ensureActive() },
                onProgress = { done, total ->
                    val percent = if (total > 0) (done * 100 / total).toInt().coerceAtMost(100) else 0
                    if (percent != last) {
                        last = percent
                        Transfer.progress = percent / 100f
                        Transfer.status = "در حال $action... $percent٪"
                        notifications.notify(ONGOING, notification(Transfer.status, percent))
                    }
                }
            ).run(FileNode(source, onChanged), FileNode(target, onChanged), move, reuseIdentical = true)
            Transfer.status = buildString {
                append("$action انجام شد. فایل‌های کپی‌شده: ${result.copied}")
                if (result.skipped > 0) append("، از قبل موجود: ${result.skipped}")
                if (result.keptInSource > 0) append("\n${result.keptInSource} فایل در مبدأ باقی ماند.")
            }
        } catch (e: CancellationException) {
            Transfer.status = "عملیات لغو شد."
        } catch (e: Exception) {
            Transfer.status = "خطا: ${e.localizedMessage ?: "عملیات ناموفق بود"}"
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
            // تا گالری فایل‌های جدید و حذف‌شده را ببیند
            if (changed.isNotEmpty()) {
                MediaScannerConnection.scanFile(applicationContext, changed.toTypedArray(), null, null)
            }
            Transfer.busy = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            notifications.notify(FINISHED, notification(Transfer.status, null))
            stopSelf()
        }
    }

    private fun notification(text: String, percent: Int?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("مدیریت کارت حافظه")
            .setContentText(text)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
        if (percent != null) {
            val cancel = PendingIntent.getService(
                this, 1, Intent(this, TransferService::class.java).setAction(CANCEL),
                PendingIntent.FLAG_IMMUTABLE
            )
            builder.setOngoing(true)
                .setProgress(100, percent, false)
                .addAction(Notification.Action.Builder(null, "لغو", cancel).build())
        } else {
            builder.setAutoCancel(true)
        }
        return builder.build()
    }

    // اندروید ۱۵ مدت سرویس dataSync را محدود می‌کند
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "transfer"
        private const val ONGOING = 1
        private const val FINISHED = 2
        private const val CANCEL = "cancel"
        private const val SOURCE = "source"
        private const val TARGET = "target"
        private const val MOVE = "move"

        fun start(context: Context, source: String, target: String, move: Boolean) {
            if (Transfer.busy) return
            Transfer.busy = true
            Transfer.progress = 0f
            Transfer.status = "در حال بررسی فایل‌ها..."
            context.startForegroundService(
                Intent(context, TransferService::class.java)
                    .putExtra(SOURCE, source).putExtra(TARGET, target).putExtra(MOVE, move)
            )
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, TransferService::class.java).setAction(CANCEL))
        }
    }
}
