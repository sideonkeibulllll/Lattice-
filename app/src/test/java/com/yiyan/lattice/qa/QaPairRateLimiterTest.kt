package com.yiyan.lattice.qa

import com.yiyan.lattice.sync.PairRateLimiter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA 回归：配对码穷举限速器（H2 修复）。
 * 10 分钟滑动窗口内失败满 5 次 → 拒绝；窗口滑过 / 手动清空 → 恢复。
 */
class QaPairRateLimiterTest {

    /** 用可控时钟驱动滑动窗口 */
    private var clock = 0L
    private val limiter = PairRateLimiter(windowMs = 600_000L, maxFailures = 5) { clock }

    @Test
    fun fewerThanLimit_notBlocked() {
        repeat(4) { limiter.recordFailure() }
        assertFalse("4 次失败不应拒绝", limiter.blocked())
    }

    @Test
    fun reachingLimit_blocked() {
        repeat(5) { limiter.recordFailure() }
        assertTrue("5 次失败应拒绝", limiter.blocked())
    }

    @Test
    fun windowSlide_recovers() {
        repeat(5) { limiter.recordFailure() }
        assertTrue(limiter.blocked())
        clock += 600_001L // 全部失败滑出窗口
        assertFalse("窗口滑过后应恢复", limiter.blocked())
    }

    @Test
    fun partialSlide_stillCountsNewFailures() {
        repeat(3) { limiter.recordFailure() }
        clock += 600_001L
        repeat(2) { limiter.recordFailure() } // 旧失败已滑出，窗口内 2 次
        assertFalse(limiter.blocked())
        limiter.recordFailure()
        clock += 1
        repeat(2) { limiter.recordFailure() }
        assertTrue(limiter.blocked())
    }

    @Test
    fun reset_clearsImmediately() {
        repeat(5) { limiter.recordFailure() }
        assertTrue(limiter.blocked())
        limiter.reset()
        assertFalse("成功配对后应立即解除", limiter.blocked())
    }

    @Test
    fun blocked_doesNotConsumeWindow() {
        repeat(5) { limiter.recordFailure() }
        repeat(3) { assertTrue(limiter.blocked()) }
        clock += 300_000L // 窗口内被拒绝期间不产生新失败
        assertTrue(limiter.blocked())
    }
}
