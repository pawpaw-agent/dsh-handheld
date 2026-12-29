package com.dshhandheld.app

import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 每个本地文档一份。权限在 UI 线程实际执行时检查，而不是只在 JS 发起时检查。 */
internal class LocalBridgeCalls(
    private val isCurrent: () -> Boolean,
    private val dispatch: (Runnable) -> Unit,
    private val timeoutMs: Long = 4_000,
) {
    fun post(block: () -> Unit) {
        dispatch(Runnable { if (isCurrent()) block() })
    }

    fun call(fallback: String = "{}", block: () -> String): String {
        val task = FutureTask { if (isCurrent()) block() else fallback }
        dispatch(task)
        return try {
            task.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            // 尚在队列中的保存、删除等操作不能在页面收到超时后才执行。已开始的事务不打断。
            task.cancel(false)
            fallback
        } catch (_: InterruptedException) {
            task.cancel(false)
            Thread.currentThread().interrupt()
            fallback
        }
    }
}
