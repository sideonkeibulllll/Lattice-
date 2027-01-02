package com.yiyan.lattice.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yiyan.lattice.MainActivity
import com.yiyan.lattice.R

/**
 * 主机待命前台服务：常驻一条低优先级通知，只负责监听局域网 TCP/UDP socket。
 * 不开 WakeLock、不跑轮询，系统回收后在下次启动应用/开机时恢复。
 */
class HostService : Service() {
    private var server: SyncServer? = null
    private var udp: SyncUdpResponder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SyncPrefs.setStandbyEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        val ok = runCatching { startForegroundCompat() }.isSuccess
        if (!ok) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (server == null) {
            val s = SyncServer(this)
            if (s.start()) server = s
        }
        if (udp == null) {
            udp = SyncUdpResponder(this).also { it.start() }
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        ensureChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "跨设备同步主机",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "主机待命时保持局域网同步服务在线"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, HostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Lattice 同步主机待命中")
            .setContentText("局域网同步已就绪，点击打开同步页面")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "关闭待命", stop)
            .build()
    }

    override fun onDestroy() {
        runCatching { server?.stop() }
        server = null
        runCatching { udp?.stop() }
        udp = null
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.yiyan.lattice.action.STOP_HOST"
        private const val CHANNEL_ID = "sync_host"
        private const val NOTIF_ID = 4202

        @Volatile
        var isRunning: Boolean = false

        fun start(ctx: Context) {
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, HostService::class.java))
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, HostService::class.java)) }
        }
    }
}

/** 开机后若之前开启了主机待命，则自动拉起（失败静默忽略） */
class HostBootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED && SyncPrefs.standbyEnabled(ctx)) {
            HostService.start(ctx)
        }
    }
}
