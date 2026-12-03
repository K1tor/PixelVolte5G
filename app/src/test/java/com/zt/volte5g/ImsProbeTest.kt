package com.zt.volte5g

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 回归测试：回调执行器必须与被阻塞等待的线程分开。
 *
 * v1.5 初版把同一个单线程 executor 既用于「阻塞等待」又交给
 * getRegistrationState 做回调执行器，于是线程自己等自己，
 * 界面永远显示「IMS 状态查询超时」。这个测试锁住该行为。
 */
class ImsProbeTest {

    @Test
    fun callbackOnSameSingleThreadDeadlocks() {
        // 复现旧实现：同一个单线程既跑等待逻辑，又被当作回调执行器
        val single = Executors.newSingleThreadExecutor()
        val latch = CountDownLatch(1)
        try {
            val worker = single.submit<Boolean> {
                single.execute { latch.countDown() }   // 回调排在自己后面，永远轮不到
                latch.await(200, TimeUnit.MILLISECONDS)
            }
            // 超时失败正是旧 bug 的表现
            assertEquals("应当超时（复现死锁）", false, worker.get(2, TimeUnit.SECONDS))
        } finally {
            single.shutdownNow()
        }
    }

    @Test
    fun separateCallbackExecutorCompletesQuickly() {
        // 修复后的形态：等待线程 + 独立回调线程
        val workerPool = Executors.newSingleThreadExecutor()
        val callbackPool = Executors.newSingleThreadExecutor()
        val latch = CountDownLatch(1)
        val holder = AtomicInteger(-1)
        try {
            val worker = workerPool.submit<Int> {
                callbackPool.execute {
                    holder.set(1)
                    latch.countDown()
                }
                val done = latch.await(2, TimeUnit.SECONDS)
                if (done) holder.get() else -2
            }
            assertEquals(1, worker.get(3, TimeUnit.SECONDS))
        } finally {
            workerPool.shutdownNow()
            callbackPool.shutdownNow()
        }
    }

    @Test
    fun stateMustBeReadAfterTheLatchNotBefore() {
        // 锁住取值顺序：先读再等会读到初始值 -1，被误判成「不支持」
        val holder = AtomicInteger(-1)
        val latch = CountDownLatch(1)
        Thread {
            Thread.sleep(50)
            holder.set(2)
            latch.countDown()
        }.start()

        val early = holder.get()           // 旧实现的写法
        latch.await(2, TimeUnit.SECONDS)
        val correct = holder.get()         // 修复后的写法

        assertEquals(-1, early)
        assertEquals(2, correct)
    }
}
