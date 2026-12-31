package com.yiyan.lattice.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.yiyan.lattice.MainActivity
import com.yiyan.lattice.R
import java.util.Calendar

/** 复习提醒设置：开关 + 每晚时间（默认 22:00） */
object ReviewNotifySettings {
    private const val PREFS = "lattice_notify"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean("enabled", false)
    fun hour(ctx: Context): Int = prefs(ctx).getInt("hour", 22)
    fun minute(ctx: Context): Int = prefs(ctx).getInt("minute", 0)

    fun save(ctx: Context, enabled: Boolean, hour: Int, minute: Int) {
        prefs(ctx).edit()
            .putBoolean("enabled", enabled)
            .putInt("hour", hour.coerceIn(0, 23))
            .putInt("minute", minute.coerceIn(0, 59))
            .apply()
        ReviewNotifier.reschedule(ctx)
    }
}

/** 每晚按艾宾浩斯到期清单推送通知；没有到期节点时不打扰 */
object ReviewNotifier {
    private const val CHANNEL_ID = "review_due"
    private const val REQUEST_CODE = 4201
    const val ACTION_REMINDER = "com.yiyan.lattice.action.REVIEW_REMINDER"

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "每日复习提醒",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "每晚按艾宾浩斯遗忘曲线提醒今天该复习的星"
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    fun reschedule(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = reminderPendingIntent(ctx)
        am.cancel(pi)
        if (!ReviewNotifySettings.enabled(ctx)) return
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, ReviewNotifySettings.hour(ctx))
            set(Calendar.MINUTE, ReviewNotifySettings.minute(ctx))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
    }

    private fun reminderPendingIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, ReviewReminderReceiver::class.java).setAction(ACTION_REMINDER)
        return PendingIntent.getBroadcast(
            ctx,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun showDueNotification(ctx: Context) {
        ensureChannel(ctx)
        val nodes = StarMapStore.activeNodes(ctx)
        val namespace = if (StarMapStore.activeModeOf(ctx) == StarMapStore.MODE_CUSTOM) "custom" else "builtin"
        val store = ProgressStore(ctx, namespace)
        val dueIds = store.dueNodeIds(System.currentTimeMillis())
        if (dueIds.isEmpty()) return
        val byId = nodes.associateBy { it.id }
        val names = dueIds.mapNotNull { byId[it]?.name }
        if (names.isEmpty()) return
        val title = "今天有 ${dueIds.size} 颗星变暗了"
        val short = names.take(4).joinToString("、") + if (names.size > 4) " 等" else ""
        val big = names.take(20).joinToString("\n") + if (names.size > 20) "\n… 共 ${names.size} 颗" else ""
        val open = PendingIntent.getActivity(
            ctx,
            0,
            Intent(ctx, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(short)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.notify(REQUEST_CODE, notif)
        } catch (_: SecurityException) {
            // 没给通知权限时静默忽略
        }
    }
}

class ReviewReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        if (intent?.action == ReviewNotifier.ACTION_REMINDER) {
            ReviewNotifier.showDueNotification(ctx)
        }
        // 响铃后排下一天；开机后也重新排一次
        ReviewNotifier.reschedule(ctx)
    }
}
