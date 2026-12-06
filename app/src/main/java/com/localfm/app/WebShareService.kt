package com.localfm.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File

class WebShareService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Runnable duy nhất cho Auto-off — huỷ trước khi lên lịch lại, huỷ khi dừng dịch vụ. */
    private val autoOffRunnable = Runnable {
        try {
            startService(Intent(this, WebShareService::class.java).setAction(ACTION_STOP))
        } catch (_: Exception) {
            // Service có thể đã dừng; bỏ qua.
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cancelAutoOff()
            stopServer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val rootPath = intent?.getStringExtra(EXTRA_ROOT) ?: return START_NOT_STICKY
        val port = intent.getIntExtra(EXTRA_PORT, FmSettings.port(this))
        ensureChannel()

        // Bắt buộc gọi startForeground trong thời gian cho phép sau startForegroundService.
        val notif = notification("Đang chia sẻ cổng $port")
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(
                this,
                NOTIF,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF, notif)
        }

        // Dừng phiên cũ (và huỷ Auto-off cũ) trước khi khởi động phiên mới.
        cancelAutoOff()
        stopServer()

        return try {
            val server = LocalWebServer(port, File(rootPath)).apply {
                sharePassword = FmSettings.webPassword(this@WebShareService)
                hideSizes = FmSettings.hideSizes(this@WebShareService)
                receiveOnly = FmSettings.receiveOnly(this@WebShareService)
                onEvent = { msg -> notifyEvent(msg) }
                alias = ShareName.stored(this@WebShareService)
            }
            server.start()
            ServerBridge.server = server
            ServerBridge.port = port
            LanDiscovery.startAnnounce(port)

            val mins = FmSettings.autoOffMin(this)
            if (mins > 0) {
                // Chỉ một callback duy nhất; callback cũ đã bị huỷ ở trên.
                mainHandler.postDelayed(autoOffRunnable, mins * 60_000L)
            }
            START_STICKY
        } catch (_: Exception) {
            cancelAutoOff()
            stopServer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            START_NOT_STICKY
        }
    }

    /**
     * Android 15+ (API 35): hệ thống có thể gọi onTimeout khi loại dataSync hết thời gian
     * cho phép (thường ~6 giờ). Phải dừng foreground service đúng cách, giải phóng tài nguyên.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        notifyEvent("Web Share đã tắt: hệ thống hết thời gian cho phép dịch vụ nền (dataSync).")
        cancelAutoOff()
        stopServer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        cancelAutoOff()
        stopServer()
        super.onDestroy()
    }

    private fun cancelAutoOff() {
        mainHandler.removeCallbacks(autoOffRunnable)
    }

    private fun stopServer() {
        LanDiscovery.stopAnnounce()
        try {
            ServerBridge.server?.stop()
        } catch (_: Exception) {
        }
        ServerBridge.server = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH, "Web Share", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private val eventChannel = "webshare_events"
    private var eventSeq = 200

    /** Thông báo khi máy khác tải lên hoặc tải xuống. Không có quyền thông báo thì chỉ ghi nhật ký. */
    private fun notifyEvent(text: String) {
        ShareLog.add(this, text)
        try {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    NotificationChannel(eventChannel, "Sự kiện Web Share", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val n = NotificationCompat.Builder(this, eventChannel)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Web Share")
                .setContentText(text)
                .setAutoCancel(true)
                .build()
            nm.notify(eventSeq++, n)
        } catch (_: Exception) {
        }
    }

    private fun notification(text: String) = NotificationCompat.Builder(this, CH)
        .setSmallIcon(android.R.drawable.ic_menu_share)
        .setContentTitle("Web Share đang bật")
        .setContentText(text)
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 1, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            android.R.drawable.ic_menu_close_clear_cancel, "Tắt",
            PendingIntent.getService(
                this, 2, Intent(this, WebShareService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .build()

    companion object {
        const val ACTION_STOP = "localfm.STOP_SHARE"
        const val EXTRA_ROOT = "root"
        const val EXTRA_PORT = "port"
        private const val CH = "web_share"
        private const val NOTIF = 4201

        fun start(ctx: Context, root: File, port: Int) {
            val i = Intent(ctx, WebShareService::class.java)
                .putExtra(EXTRA_ROOT, root.absolutePath)
                .putExtra(EXTRA_PORT, port)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, WebShareService::class.java).setAction(ACTION_STOP))
        }
    }
}

object ServerBridge {
    @Volatile var server: LocalWebServer? = null
    @Volatile var port: Int = 8080
}
