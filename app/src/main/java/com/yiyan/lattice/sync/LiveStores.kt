package com.yiyan.lattice.sync

import android.os.Handler
import android.os.Looper
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.StarMapStore
import com.yiyan.lattice.data.TaskStore
import com.yiyan.lattice.data.TeachingPlanStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 当前进程里活着的界面 Store 注册表。
 * 同步落地时优先改这些内存里的 Store（Compose 状态会立刻重组）；
 * 没有活实例（例如只有主机服务在后台跑）时才新建临时 Store 直接写存储。
 */
object LiveStores {
    private val progress = ConcurrentHashMap<String, ProgressStore>()

    @Volatile var taskStore: TaskStore? = null
    @Volatile var planStore: TeachingPlanStore? = null
    @Volatile var mapStore: StarMapStore? = null

    /** 同步把数据改完后由 LatticeApp 注册的刷新回调（总是在主线程调用） */
    @Volatile var onDataChanged: (() -> Unit)? = null

    fun registerProgress(ns: String, store: ProgressStore) {
        progress[ns] = store
    }

    fun progress(ns: String): ProgressStore? = progress[ns]

    fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                block()
            } catch (t: Throwable) {
                // 不在主线程上抛未捕获异常，交还给调用方线程处理
                failure = t
            } finally {
                latch.countDown()
            }
        }
        latch.await(8, TimeUnit.SECONDS)
        failure?.let { throw it }
    }

    fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result: T? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                result = block()
            } catch (_: Exception) {
            } finally {
                latch.countDown()
            }
        }
        latch.await(8, TimeUnit.SECONDS)
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    /** 通知界面数据已变化（主线程回调，无回调时静默） */
    fun notifyChanged() {
        val cb = onDataChanged ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cb()
        } else {
            Handler(Looper.getMainLooper()).post { cb() }
        }
    }
}
