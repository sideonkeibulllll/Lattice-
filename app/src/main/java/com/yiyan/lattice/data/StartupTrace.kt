package com.yiyan.lattice.data

import android.content.Context
import android.os.SystemClock
import android.util.Log

data class StartupStats(
    val firstFrameMs: Long,
    val dataMs: Long,
    val readyMs: Long,
    val totalMs: Long,
    val at: Long,
)

/**
 * 冷启动耗时打点：Activity onCreate → 首帧 → 数据就绪。
 * 结果写入本地并在「我的」页底部展示，同时输出到 Logcat（tag: LatticeStartup）。
 */
object StartupTrace {
    private const val PREFS = "lattice_startup"
    private const val TAG = "LatticeStartup"
    private var appCtx: Context? = null
    private var startAt = 0L
    private var firstFrameMs = -1L
    private var dataMs = -1L
    private var readyMs = -1L
    private var saved = false

    fun markStart(context: Context) {
        appCtx = context.applicationContext
        startAt = SystemClock.elapsedRealtime()
        firstFrameMs = -1L
        dataMs = -1L
        readyMs = -1L
        saved = false
    }

    fun sinceStart(): Long = if (startAt == 0L) 0L else SystemClock.elapsedRealtime() - startAt

    fun markFirstFrame() {
        if (firstFrameMs < 0L) firstFrameMs = sinceStart()
        trySave()
    }

    fun markDataLoaded(loadDurationMs: Long) {
        dataMs = loadDurationMs
        readyMs = sinceStart()
        trySave()
    }

    private fun trySave() {
        if (saved || firstFrameMs < 0L || dataMs < 0L) return
        saved = true
        val ctx = appCtx ?: return
        val total = maxOf(firstFrameMs, readyMs)
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("firstFrameMs", firstFrameMs)
                .putLong("dataMs", dataMs)
                .putLong("readyMs", readyMs)
                .putLong("totalMs", total)
                .putLong("at", System.currentTimeMillis())
                .apply()
        }
        Log.i(TAG, "coldStart total=${total}ms firstFrame=${firstFrameMs}ms data=${dataMs}ms ready=${readyMs}ms")
    }

    fun last(context: Context): StartupStats? {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val total = p.getLong("totalMs", 0L)
        if (total <= 0L) return null
        return StartupStats(
            firstFrameMs = p.getLong("firstFrameMs", 0L),
            dataMs = p.getLong("dataMs", 0L),
            readyMs = p.getLong("readyMs", 0L),
            totalMs = total,
            at = p.getLong("at", 0L),
        )
    }
}
